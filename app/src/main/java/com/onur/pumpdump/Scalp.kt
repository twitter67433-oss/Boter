package com.onur.pumpdump

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Scalp verdict engine: 5m candles decide direction, 1m candles decide
 * entry timing. A GİR signal is produced only when both align AND the
 * combined score passes [MIN_SCORE]. The score is a confidence score,
 * never a guarantee; when nothing passes the UI says "şu an girme".
 *
 * Score (0-100), transparent components:
 * - 5m trend alignment (EMA7 vs EMA25 + price side): 25
 * - 5m momentum (last 6 closed candles): up to 20
 * - 5m RSI zone (long 45-72, short 28-55; stretched RSI earns less): 15
 * - 5m volume (last 3 vs prior average): 10
 * - 1m entry trigger (EMA7 cross, wick-sweep reclaim, or
 *   momentum + volume spike): 30
 * When a confluence score is known for the coin, the combined score is
 * 60% scalp + 40% confluence and confluence must be >= 55. When it is
 * unknown, the scalp score alone must clear a higher bar (72).
 */
object Scalp {

    const val MIN_SCORE = 65
    private const val MIN_SCORE_NO_CONFLUENCE = 72
    private const val MIN_CONFLUENCE = 55
    private const val MAX_STOP_PCT = 1.2
    private const val MIN_STOP_PCT = 0.15

    private class Eval(
        val symbol: String,
        val isLong: Boolean,
        val score: Int,
        val directionOk: Boolean,
        val triggerOk: Boolean,
        val missingText: String,
        val signal: ScalpSignal?
    )

    fun evaluateAll(
        symbols: List<String>,
        m5Map: Map<String, List<Candle>>,
        m1Map: Map<String, List<Candle>>,
        confluenceScores: Map<String, Int> = emptyMap()
    ): ScalpResult {
        val evals = mutableListOf<Eval>()
        for (symbol in symbols) {
            val m5 = m5Map[symbol].orEmpty()
            val m1 = m1Map[symbol].orEmpty()
            // Evaluate both directions; keep the stronger read per coin.
            val longEval = evaluate(symbol, true, m5, m1, confluenceScores[symbol])
            val shortEval = evaluate(symbol, false, m5, m1, confluenceScores[symbol])
            val best = listOfNotNull(longEval, shortEval)
                .maxByOrNull { it.score }
            if (best != null) evals.add(best)
        }
        val signals = evals.mapNotNull { it.signal }
            .sortedByDescending { it.score }
        val nearMiss = evals.filter { it.signal == null }
            .maxByOrNull { it.score }
            ?.let {
                ScalpNearMiss(it.symbol, it.isLong, it.score, it.missingText)
            }
        return ScalpResult(
            signals = signals,
            nearMiss = nearMiss,
            scannedCount = symbols.size,
            computedAtMs = System.currentTimeMillis(),
            threshold = MIN_SCORE
        )
    }

    private fun evaluate(
        symbol: String,
        isLong: Boolean,
        m5All: List<Candle>,
        m1All: List<Candle>,
        confluenceScore: Int?
    ): Eval? {
        if (m5All.size < 40 || m1All.size < 30) return null
        // Analysis on closed candles; entry price is the latest print.
        val m5 = m5All.dropLast(1)
        val m1 = m1All.dropLast(1)
        val price = m1All.last().close
        if (price <= 0) return null
        val sign = if (isLong) 1.0 else -1.0

        // ---- 5m direction ----
        val closes5 = m5.map { it.close }
        val ema7 = Analysis.ema(closes5, 7)
        val ema25 = Analysis.ema(closes5, 25)
        val last5 = closes5.last()
        val trendAligned = if (isLong) {
            ema7 > ema25 && last5 > ema7
        } else {
            ema7 < ema25 && last5 < ema7
        }
        val trendPartial = if (isLong) ema7 > ema25 else ema7 < ema25
        var score = 0.0
        score += when {
            trendAligned -> 25.0
            trendPartial -> 12.0
            else -> 0.0
        }

        val ref5 = closes5[closes5.size - 7]
        val momentum5 = if (ref5 > 0) (last5 / ref5 - 1.0) * 100.0 * sign else 0.0
        score += when {
            momentum5 >= 1.0 -> 20.0
            momentum5 >= 0.5 -> 15.0
            momentum5 >= 0.2 -> 10.0
            momentum5 > 0.0 -> 5.0
            else -> 0.0
        }

        val rsi5 = Analysis.rsi(closes5)
        val rsiOk = if (isLong) rsi5 in 45.0..72.0 else rsi5 in 28.0..55.0
        val rsiStretched = if (isLong) rsi5 > 78.0 else rsi5 < 22.0
        score += when {
            rsiOk -> 15.0
            rsiStretched -> 0.0
            else -> 7.0
        }

        val volRecent5 = m5.takeLast(3).sumOf { it.quoteVolume }
        val volPrior5 = m5.dropLast(3).takeLast(12).sumOf { it.quoteVolume } / 4.0
        val volRatio5 = if (volPrior5 > 0) volRecent5 / volPrior5 else 0.0
        score += when {
            volRatio5 >= 1.5 -> 10.0
            volRatio5 >= 1.0 -> 7.0
            volRatio5 >= 0.7 -> 4.0
            else -> 0.0
        }

        val directionOk = trendAligned && momentum5 > 0.0 && !rsiStretched

        // ---- 1m entry trigger ----
        val closes1 = m1.map { it.close }
        val ema7Now = Analysis.ema(closes1, 7)
        val ema7Prev = Analysis.ema(closes1.dropLast(3), 7)
        val crossUp = closes1[closes1.size - 4] <= ema7Prev &&
            closes1.last() > ema7Now
        val crossDown = closes1[closes1.size - 4] >= ema7Prev &&
            closes1.last() < ema7Now
        val cross = if (isLong) crossUp else crossDown

        // Wick-sweep reclaim: last 3 closed 1m candles swept the prior
        // 15-candle low (long) / high (short) and closed back inside.
        val prior = m1.dropLast(3).takeLast(15)
        val recent = m1.takeLast(3)
        val sweep = if (prior.isEmpty()) false else if (isLong) {
            val priorLow = prior.minOf { it.low }
            recent.any { it.low < priorLow } && closes1.last() > priorLow
        } else {
            val priorHigh = prior.maxOf { it.high }
            recent.any { it.high > priorHigh } && closes1.last() < priorHigh
        }

        val ref1 = closes1[closes1.size - 4]
        val momentum1 = if (ref1 > 0) {
            (closes1.last() / ref1 - 1.0) * 100.0 * sign
        } else 0.0
        val volLast1 = m1.last().quoteVolume
        val volAvg1 = m1.dropLast(1).takeLast(20)
            .map { it.quoteVolume }.average()
        val volSpike1 = volAvg1 > 0 && volLast1 / volAvg1 >= 1.5
        val momentumTrigger = momentum1 >= 0.15 && volSpike1

        val triggerOk = cross || sweep || momentumTrigger
        score += when {
            sweep -> 30.0
            cross && volSpike1 -> 30.0
            cross -> 24.0
            momentumTrigger -> 22.0
            else -> 0.0
        }

        val scalpScore = score.roundToInt().coerceIn(0, 100)
        val combined = if (confluenceScore != null) {
            (scalpScore * 0.6 + confluenceScore * 0.4).roundToInt()
        } else scalpScore
        val bar = if (confluenceScore != null) MIN_SCORE
        else MIN_SCORE_NO_CONFLUENCE
        val confluenceOk = confluenceScore == null ||
            confluenceScore >= MIN_CONFLUENCE

        // ---- stop / target from 1m structure ----
        val swing = m1.takeLast(6)
        val rawStop = if (isLong) {
            min(swing.minOf { it.low }, ema25) * 0.999
        } else {
            max(swing.maxOf { it.high }, ema25) * 1.001
        }
        val stopDistPct = abs(price / rawStop - 1.0) * 100.0
        val stopOk = stopDistPct in MIN_STOP_PCT..MAX_STOP_PCT

        val passes = directionOk && triggerOk && confluenceOk &&
            combined >= bar && stopOk

        val missing = when {
            rsiStretched -> if (isLong) {
                "5dk RSI şişmiş, tepeden alma"
            } else {
                "5dk RSI dipte, dipten shortlama"
            }
            !trendAligned -> "5dk yön net değil"
            momentum5 <= 0.0 -> "5dk momentum ters"
            !triggerOk -> "1dk tetik yok"
            !confluenceOk -> "büyük resim skoru düşük"
            !stopOk -> "stop çok uzak, risk büyük"
            combined < bar -> "skor yetersiz ($combined/$bar)"
            else -> "şartlar tam değil"
        }

        val signal = if (!passes) null else {
            val stopDist = abs(price - rawStop)
            val target = price + sign * stopDist * 1.5
            val position = min(5000.0, 10.0 / (stopDistPct / 100.0))
            val reason = when {
                sweep && isLong -> "5dk yön yukarı, 1dk dip süpürüp geri aldı"
                sweep -> "5dk yön aşağı, 1dk tepe süpürüp geri verdi"
                volSpike1 && isLong -> "5dk yön yukarı, 1dk hacimle kırdı"
                volSpike1 -> "5dk yön aşağı, 1dk hacimle kırdı"
                isLong -> "5dk yön yukarı, 1dk giriş tetiği geldi"
                else -> "5dk yön aşağı, 1dk giriş tetiği geldi"
            }
            ScalpSignal(
                symbol = symbol,
                isLong = isLong,
                score = combined,
                entryPrice = price,
                stopPrice = rawStop,
                targetPrice = target,
                positionFor10UsdRisk = position,
                reason = reason
            )
        }
        return Eval(
            symbol = symbol,
            isLong = isLong,
            score = combined,
            directionOk = directionOk,
            triggerOk = triggerOk,
            missingText = missing,
            signal = signal
        )
    }
}
