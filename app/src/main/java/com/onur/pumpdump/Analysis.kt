package com.onur.pumpdump

import java.util.Calendar
import java.util.TimeZone
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Pure analysis logic. No Android dependencies, unit-testable on JVM. */
object Analysis {

    fun ema(values: List<Double>, period: Int): Double {
        if (values.isEmpty()) return 0.0
        val k = 2.0 / (period + 1)
        var e = values.first()
        for (v in values.drop(1)) e = v * k + e * (1 - k)
        return e
    }

    fun rsi(closes: List<Double>, period: Int = 14): Double {
        if (closes.size <= period) return 50.0
        var gain = 0.0
        var loss = 0.0
        for (i in 1..period) {
            val d = closes[i] - closes[i - 1]
            if (d > 0) gain += d else loss -= d
        }
        gain /= period
        loss /= period
        for (i in period + 1 until closes.size) {
            val d = closes[i] - closes[i - 1]
            gain = (gain * (period - 1) + max(d, 0.0)) / period
            loss = (loss * (period - 1) + max(-d, 0.0)) / period
        }
        if (loss == 0.0) return 100.0
        val rs = gain / loss
        return 100.0 - 100.0 / (1.0 + rs)
    }

    /**
     * Pump: rise of at least [thresholdPct] from a swing low to a peak within
     * 14 days. Overlapping moves merge into one event (scan resumes after peak).
     * Dump: first close at or below peak * 0.70.
     */
    fun detectPumps(candles: List<Candle>, thresholdPct: Double = 50.0): List<PumpEvent> {
        val events = mutableListOf<PumpEvent>()
        val n = candles.size
        var i = 0
        while (i < n - 2) {
            val troughEnd = min(i + 14, n)
            var trough = i
            for (j in i until troughEnd) if (candles[j].low < candles[trough].low) trough = j
            val peakEnd = min(trough + 15, n)
            var peak = trough
            for (j in trough until peakEnd) if (candles[j].high > candles[peak].high) peak = j
            val lowPrice = candles[trough].low
            val highPrice = candles[peak].high
            val gain = if (lowPrice > 0) (highPrice / lowPrice - 1.0) * 100.0 else 0.0
            if (peak > trough && gain >= thresholdPct) {
                var dumpDays: Int? = null
                var worst = 0.0
                val scanEnd = min(peak + 61, n)
                for (j in peak + 1 until scanEnd) {
                    val drop = (candles[j].close / highPrice - 1.0) * 100.0
                    if (drop < worst) worst = drop
                    if (dumpDays == null && candles[j].close <= highPrice * 0.70) {
                        dumpDays = j - peak
                    }
                }
                events.add(
                    PumpEvent(
                        startTime = candles[trough].openTime,
                        peakTime = candles[peak].openTime,
                        startPrice = lowPrice,
                        peakPrice = highPrice,
                        gainPct = gain,
                        daysToPeak = peak - trough,
                        dumpDays = dumpDays,
                        maxDropPct = worst
                    )
                )
                i = peak + 1
            } else {
                i += 7
            }
        }
        return events
    }

    /** Liquidity sweeps on daily candles: wick beyond prior 20d low/high, close back inside. */
    fun sweepStats(candles: List<Candle>): Pair<Int, Long?> {
        var count = 0
        var last: Long? = null
        for (i in 20 until candles.size) {
            var priorLow = Double.MAX_VALUE
            var priorHigh = 0.0
            for (j in i - 20 until i) {
                priorLow = min(priorLow, candles[j].low)
                priorHigh = max(priorHigh, candles[j].high)
            }
            val c = candles[i]
            val sweptDown = c.low < priorLow && c.close > priorLow
            val sweptUp = c.high > priorHigh && c.close < priorHigh
            if (sweptDown || sweptUp) {
                count++
                last = c.openTime
            }
        }
        return count to last
    }

    fun coinStats(symbol: String, ticker: Ticker?, daily: List<Candle>): CoinStats {
        val pumps = detectPumps(daily)
        val avgGain = if (pumps.isEmpty()) 0.0 else pumps.map { it.gainPct }.average()
        val dumps = pumps.mapNotNull { it.dumpDays }
        val avgDump = if (dumps.isEmpty()) null else dumps.average()
        val cycle = if (pumps.size < 2) null else {
            val gaps = pumps.zipWithNext { a, b ->
                (b.startTime - a.startTime) / 86_400_000.0
            }
            gaps.average()
        }
        val (sweeps, lastSweep) = sweepStats(daily)
        return CoinStats(symbol, ticker, daily, pumps, avgGain, avgDump, cycle, sweeps, lastSweep)
    }

    fun crashed(symbol: String, daily: List<Candle>): CrashedCoin? {
        if (daily.size < 30) return null
        var highIdx = 0
        for (i in daily.indices) if (daily[i].high > daily[highIdx].high) highIdx = i
        val high = daily[highIdx].high
        val current = daily.last().close
        if (high <= 0) return null
        val drop = (current / high - 1.0) * 100.0
        if (drop > -80.0) return null
        var minLow = Double.MAX_VALUE
        for (i in 0..highIdx) minLow = min(minLow, daily[i].low)
        val multiple = if (minLow > 0 && minLow != Double.MAX_VALUE) high / minLow else 0.0
        return CrashedCoin(
            symbol = symbol,
            highPrice = high,
            highTime = daily[highIdx].openTime,
            currentPrice = current,
            dropPct = drop,
            runUpMultiple = multiple,
            daysSincePeak = daily.size - 1 - highIdx
        )
    }

    private fun berlinHour(epochMs: Long): Int {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Europe/Berlin"))
        cal.timeInMillis = epochMs
        return cal.get(Calendar.HOUR_OF_DAY)
    }

    /** Early slow rise: 8h change +8..40%, steady green hours, volume up. */
    fun earlyCandidate(symbol: String, hourly: List<Candle>): EarlyCandidate? {
        if (hourly.size < 32) return null
        val last = hourly.last()
        val ref = hourly[hourly.size - 9]
        if (ref.close <= 0) return null
        val change8h = (last.close / ref.close - 1.0) * 100.0
        if (change8h < 8.0 || change8h > 40.0) return null
        val window = hourly.takeLast(8)
        val green = window.count { it.close > it.open }.toDouble() / window.size
        if (green < 0.6) return null
        // No single hour may contribute most of the move (spike filter).
        var maxHourGain = 0.0
        for (c in window) {
            if (c.open > 0) maxHourGain = max(maxHourGain, (c.close / c.open - 1.0) * 100.0)
        }
        if (maxHourGain > change8h * 0.6) return null
        val vol8 = window.sumOf { it.quoteVolume }
        val volPrev = hourly.dropLast(8).takeLast(24).sumOf { it.quoteVolume } / 3.0
        val volRatio = if (volPrev > 0) vol8 / volPrev else 0.0
        // Rise start = lowest low in last 12 hours.
        val startWindow = hourly.takeLast(12)
        val startCandle = startWindow.minByOrNull { it.low } ?: last
        val hour = berlinHour(startCandle.openTime)
        val night = hour >= 22 || hour < 6
        var score = 0
        if (change8h in 12.0..30.0) score += 2 else score += 1
        if (green >= 0.75) score += 2 else score += 1
        if (volRatio >= 1.5) score += 2 else if (volRatio >= 1.0) score += 1
        if (night) score += 1
        // Invalidation: midpoint of the rise.
        val mid = (startCandle.low + last.close) / 2.0
        return EarlyCandidate(
            symbol = symbol,
            price = last.close,
            change8hPct = change8h,
            greenRatio = green,
            volumeRatio = volRatio,
            riseStartTime = startCandle.openTime,
            nightStart = night,
            target15Price = last.close * 1.15,
            invalidationPrice = mid,
            score = score
        )
    }

    /** Overextended short watch: 24h +35%+, hourly RSI >= 85. */
    fun shortCandidate(
        symbol: String,
        ticker: Ticker,
        hourly: List<Candle>,
        fundingPct: Double?,
        oiChange24hPct: Double?
    ): ShortCandidate? {
        if (ticker.change24hPct < 35.0 || hourly.size < 30) return null
        val closes = hourly.map { it.close }
        val r = rsi(closes)
        if (r < 85.0) return null
        val e7 = ema(closes, 7)
        val e25 = ema(closes, 25)
        val price = closes.last()
        val dist = if (e25 > 0) (price / e25 - 1.0) * 100.0 else 0.0
        // Exhaustion trigger: last closed 1h candle below EMA7 after being above.
        val prevEma7 = ema(closes.dropLast(1), 7)
        val trigger = closes.last() < e7 && closes[closes.size - 2] >= prevEma7
        var score = 0
        if (r >= 90.0) score += 2 else score += 1
        if (dist >= 10.0) score += 2 else if (dist >= 5.0) score += 1
        if ((fundingPct ?: 0.0) > 0.03) score += 1
        if ((oiChange24hPct ?: 0.0) > 30.0) score += 1
        if (trigger) score += 2
        return ShortCandidate(
            symbol, price, ticker.change24hPct, r, e7, e25, dist,
            fundingPct, oiChange24hPct, trigger, score
        )
    }

    /** Dip long watch: deep drop from high, tight 14d base, recent low sweep. */
    fun dipCandidate(symbol: String, daily: List<Candle>): DipCandidate? {
        if (daily.size < 40) return null
        val high = daily.maxOf { it.high }
        val price = daily.last().close
        if (high <= 0) return null
        val drop = (price / high - 1.0) * 100.0
        if (drop > -60.0) return null
        val last14 = daily.takeLast(14)
        val rangeHigh = last14.maxOf { it.high }
        val rangeLow = last14.minOf { it.low }
        if (rangeLow <= 0) return null
        val rangePct = (rangeHigh / rangeLow - 1.0) * 100.0
        if (rangePct > 25.0) return null
        // Recent sweep: in last 7 days a low broke prior 20d low but closed back above.
        var swept = false
        for (i in max(20, daily.size - 7) until daily.size) {
            var priorLow = Double.MAX_VALUE
            for (j in i - 20 until i) priorLow = min(priorLow, daily[j].low)
            if (daily[i].low < priorLow && daily[i].close > priorLow) swept = true
        }
        var score = 0
        if (rangePct < 15.0) score += 2 else score += 1
        if (swept) score += 2
        if (drop < -85.0) score += 1
        return DipCandidate(symbol, price, drop, rangePct, swept, score)
    }

    /**
     * Wick hunt on 15m: sideways base (>= 8h, width < 12%), then a candle whose
     * high extends >= 15% above range top but closes back inside the range,
     * upper wick >= 60% of candle range. Counts repeats.
     */
    fun wickCandidate(symbol: String, candles15m: List<Candle>): WickCandidate? {
        val baseLen = 32 // 8 hours of 15m
        if (candles15m.size < baseLen + 2) return null
        var repeats = 0
        var lastWickIdx = -100
        var lastRangePrice = 0.0
        var lastWickHigh = 0.0
        var lastWickTime = 0L
        for (i in baseLen until candles15m.size) {
            val base = candles15m.subList(i - baseLen, i)
            val rangeHigh = base.maxOf { it.high }
            val rangeLow = base.minOf { it.low }
            if (rangeLow <= 0) continue
            val width = (rangeHigh / rangeLow - 1.0) * 100.0
            if (width > 12.0) continue
            val c = candles15m[i]
            val candleRange = c.high - c.low
            if (candleRange <= 0) continue
            val upperWick = c.high - max(c.open, c.close)
            val wickAboveRange = (c.high / rangeHigh - 1.0) * 100.0
            val closesBack = c.close <= rangeHigh * 1.03
            if (wickAboveRange >= 15.0 && closesBack && upperWick / candleRange >= 0.6) {
                if (i - lastWickIdx > 8) repeats++
                lastWickIdx = i
                lastRangePrice = c.close
                lastWickHigh = c.high
                lastWickTime = c.openTime
            }
        }
        if (repeats == 0 || lastRangePrice <= 0) return null
        val stopDistancePct = abs(lastWickHigh / lastRangePrice - 1.0) * 100.0
        val position = if (stopDistancePct > 0) 10.0 / (stopDistancePct / 100.0) else 0.0
        return WickCandidate(
            symbol = symbol,
            rangePrice = lastRangePrice,
            wickHigh = lastWickHigh,
            wickPct = (lastWickHigh / lastRangePrice - 1.0) * 100.0,
            repeatCount = repeats,
            lastWickTime = lastWickTime,
            positionFor10UsdRisk = position
        )
    }

    fun tfSummary(label: String, candles: List<Candle>): TfSummary {
        val closes = candles.map { it.close }
        val e7 = ema(closes, 7)
        val e25 = ema(closes, 25)
        val e99 = ema(closes, 99)
        val trend = when {
            e7 > e25 && e25 > e99 -> "Yukarı"
            e7 < e25 && e25 < e99 -> "Aşağı"
            else -> "Karışık"
        }
        return TfSummary(label, trend, rsi(closes), e7, e25, e99)
    }
}
