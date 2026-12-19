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

    fun coinStats(symbol: String, ticker: Ticker?, daily: List<Candle>, pumpThresholdPct: Double = 50.0): CoinStats {
        val pumps = detectPumps(daily, pumpThresholdPct)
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
        return CoinStats(symbol, ticker, daily, pumps, avgGain, avgDump, cycle, sweeps, lastSweep, daily.size)
    }

    fun crashed(symbol: String, daily: List<Candle>): CrashedCoin? {
        if (daily.size < 14) return null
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
            daysSincePeak = daily.size - 1 - highIdx,
            historyDays = daily.size
        )
    }

    private fun berlinHour(epochMs: Long): Int {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("Europe/Berlin"))
        cal.timeInMillis = epochMs
        return cal.get(Calendar.HOUR_OF_DAY)
    }

    /** Early slow rise: 8h change +8..40%, steady green hours, volume up. */
    fun earlyCandidate(symbol: String, hourly: List<Candle>, minChange8hPct: Double = 8.0): EarlyCandidate? {
        if (hourly.size < 32) return null
        val last = hourly.last()
        val ref = hourly[hourly.size - 9]
        if (ref.close <= 0) return null
        val change8h = (last.close / ref.close - 1.0) * 100.0
        if (change8h < minChange8hPct || change8h > 40.0) return null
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

    /**
     * Estimated stop/liquidation zones from swing highs/lows, round numbers
     * and EMA/VWAP magnets. This is an estimate from public price structure,
     * NOT a real liquidation map (Binance does not publish one).
     */
    fun liquidationZones(
        daily: List<Candle>,
        hourly: List<Candle>,
        price: Double,
        fundingPct: Double?,
        oiChange24hPct: Double?
    ): List<LiqZone> {
        if (price <= 0 || daily.size < 10) return emptyList()
        val zones = mutableListOf<LiqZone>()
        fun add(zonePrice: Double, reason: String, strength: Int) {
            if (zonePrice <= 0) return
            val dist = (zonePrice / price - 1.0) * 100.0
            if (abs(dist) < 0.3 || abs(dist) > 60.0) return
            if (zones.any { abs(it.price / zonePrice - 1.0) < 0.01 }) return
            zones.add(LiqZone(zonePrice, zonePrice > price, dist, reason, strength))
        }
        // Swing highs/lows, last 30 days.
        val recent = daily.takeLast(30)
        for (i in 2 until recent.size - 2) {
            val c = recent[i]
            if (c.high >= recent[i - 1].high && c.high >= recent[i + 1].high &&
                c.high >= recent[i - 2].high && c.high >= recent[i + 2].high
            ) add(c.high, "salınım tepesi (stop birikimi)", 2)
            if (c.low <= recent[i - 1].low && c.low <= recent[i + 1].low &&
                c.low <= recent[i - 2].low && c.low <= recent[i + 2].low
            ) add(c.low, "salınım dibi (stop birikimi)", 2)
        }
        add(recent.maxOf { it.high }, "30g zirve", 3)
        add(recent.minOf { it.low }, "30g dip", 3)
        // EMA magnets from hourly.
        if (hourly.size >= 30) {
            val closes = hourly.map { it.close }
            add(ema(closes, 25), "EMA25 (1s)", 1)
            add(ema(closes, 99), "EMA99 (1s)", 1)
            // VWAP over available hourly window.
            var pv = 0.0
            var vol = 0.0
            for (c in hourly) {
                val typical = (c.high + c.low + c.close) / 3.0
                pv += typical * c.volume
                vol += c.volume
            }
            if (vol > 0) add(pv / vol, "VWAP (1s penceresi)", 1)
        }
        // Round numbers near price (1/2/5 x 10^n steps).
        var step = 1.0
        while (step * 10 < price) step *= 10
        while (step > price) step /= 10
        for (mult in listOf(0.1, 0.2, 0.5, 1.0, 2.0, 5.0)) {
            val unit = step * mult
            if (unit <= 0) continue
            val below = kotlin.math.floor(price / unit) * unit
            add(below, "yuvarlak sayı", 1)
            add(below + unit, "yuvarlak sayı", 1)
        }
        // Crowded side strengthens zones in the squeeze direction.
        val crowdedLong = (fundingPct ?: 0.0) > 0.03 && (oiChange24hPct ?: 0.0) > 20.0
        val crowdedShort = (fundingPct ?: 0.0) < -0.03 && (oiChange24hPct ?: 0.0) > 20.0
        val adjusted = zones.map { z ->
            when {
                crowdedLong && !z.above -> z.copy(
                    strength = min(3, z.strength + 1),
                    reason = z.reason + " + long kalabalık (funding/OI)"
                )
                crowdedShort && z.above -> z.copy(
                    strength = min(3, z.strength + 1),
                    reason = z.reason + " + short kalabalık (funding/OI)"
                )
                else -> z
            }
        }
        val above = adjusted.filter { it.above }.sortedBy { it.distancePct }.take(3)
        val below = adjusted.filter { !it.above }.sortedByDescending { it.distancePct }.take(3)
        return (above + below).sortedByDescending { it.price }
    }

    /** Whale trades from aggTrades: last hour, above a volume-scaled threshold. */
    fun whaleTrades(
        trades: List<WhaleTrade>,
        quoteVolume24h: Double,
        nowMs: Long = System.currentTimeMillis()
    ): List<WhaleTrade> {
        val threshold = max(25_000.0, quoteVolume24h * 0.0005)
        return trades.filter { it.timeMs >= nowMs - 3_600_000L && it.quoteValue >= threshold }
            .sortedByDescending { it.timeMs }
    }

    /**
     * On-device follow-through backtest on daily history (approximation of
     * the web version; hourly setups are approximated with daily candles).
     * Hit definitions are stated in the UI. Sample sizes always shown.
     */
    fun backtestAll(stats: List<CoinStats>): List<BacktestResult> {
        var earlyN = 0; var earlyHit = 0
        var shortN = 0; var shortHit = 0
        var dipN = 0; var dipHit = 0
        var wickN = 0; var wickHit = 0
        for (coin in stats) {
            val d = coin.daily
            if (d.size < 60) continue
            var highSoFar = 0.0
            for (i in 20 until d.size - 14) {
                highSoFar = max(highSoFar, d[i - 1].high)
                val c = d[i]
                if (c.open <= 0 || c.close <= 0) continue
                val dayGain = (c.close / c.open - 1.0) * 100.0
                // Early rise approx: +8..40% day, hit = +15% more within 3d
                // before -8% from entry close.
                if (dayGain in 8.0..40.0) {
                    earlyN++
                    var hit = false
                    for (j in i + 1..min(i + 3, d.size - 1)) {
                        if (d[j].low <= c.close * 0.92) break
                        if (d[j].high >= c.close * 1.15) { hit = true; break }
                    }
                    if (hit) earlyHit++
                }
                // Short approx: +35% day and daily RSI >= 80,
                // hit = -20% close within 7d.
                if (dayGain >= 35.0) {
                    val r = rsi(d.subList(0, i + 1).map { it.close })
                    if (r >= 80.0) {
                        shortN++
                        var hit = false
                        for (j in i + 1..min(i + 7, d.size - 1)) {
                            if (d[j].close <= c.close * 0.80) { hit = true; break }
                        }
                        if (hit) shortHit++
                    }
                }
                // Dip long approx: -60% from prior high, tight 14d base,
                // hit = +15% within 14d before -10%.
                if (highSoFar > 0 && c.close <= highSoFar * 0.40 && i >= 14) {
                    val base = d.subList(i - 14, i)
                    val rangePct = (base.maxOf { it.high } / base.minOf { it.low } - 1.0) * 100.0
                    if (rangePct <= 25.0) {
                        dipN++
                        var hit = false
                        for (j in i + 1..min(i + 14, d.size - 1)) {
                            if (d[j].low <= c.close * 0.90) break
                            if (d[j].high >= c.close * 1.15) { hit = true; break }
                        }
                        if (hit) dipHit++
                    }
                }
                // Wick approx (daily): high >=15% above prior 8d range top,
                // close back inside; hit = -20% close within 7d.
                if (i >= 8) {
                    val base = d.subList(i - 8, i)
                    val rangeHigh = base.maxOf { it.high }
                    val rangeLow = base.minOf { it.low }
                    val width = if (rangeLow > 0) (rangeHigh / rangeLow - 1.0) * 100.0 else 99.0
                    val candleRange = c.high - c.low
                    val upperWick = c.high - max(c.open, c.close)
                    if (width <= 20.0 && candleRange > 0 &&
                        c.high >= rangeHigh * 1.15 && c.close <= rangeHigh * 1.03 &&
                        upperWick / candleRange >= 0.6
                    ) {
                        wickN++
                        var hit = false
                        for (j in i + 1..min(i + 7, d.size - 1)) {
                            if (d[j].close <= c.close * 0.80) { hit = true; break }
                        }
                        if (hit) wickHit++
                    }
                }
            }
        }
        return listOf(
            BacktestResult("Erken yükseliş → 3g içinde +%15", earlyN, earlyHit),
            BacktestResult("Şişmiş pump short → 7g içinde -%20", shortN, shortHit),
            BacktestResult("Dip long → 14g içinde +%15", dipN, dipHit),
            BacktestResult("İğne avı short → 7g içinde -%20", wickN, wickHit)
        )
    }

    /**
     * Bollinger bandwidth squeeze: current 4h bandwidth percentile vs its
     * own recent history. Low percentile = tight squeeze.
     */
    fun squeezeCandidate(symbol: String, candles4h: List<Candle>): SqueezeCandidate? {
        val period = 20
        if (candles4h.size < period + 40) return null
        val closes = candles4h.map { it.close }
        val bandwidths = mutableListOf<Double>()
        for (end in period..closes.size) {
            val window = closes.subList(end - period, end)
            val mean = window.average()
            if (mean <= 0) continue
            val variance = window.map { (it - mean) * (it - mean) }.average()
            val sd = kotlin.math.sqrt(variance)
            bandwidths.add((4.0 * sd) / mean * 100.0)
        }
        if (bandwidths.size < 40) return null
        val current = bandwidths.last()
        val percentile = bandwidths.count { it <= current } * 100.0 / bandwidths.size
        if (percentile > 15.0) return null
        val e25 = ema(closes, 25)
        val e99 = ema(closes, 99)
        val trend = when {
            closes.last() > e25 && e25 > e99 -> "yukarı"
            closes.last() < e25 && e25 < e99 -> "aşağı"
            else -> "yatay"
        }
        val volRecent = candles4h.takeLast(6).sumOf { it.quoteVolume }
        val volPrior = candles4h.dropLast(6).takeLast(24).sumOf { it.quoteVolume } / 4.0
        val volRatio = if (volPrior > 0) volRecent / volPrior else 0.0
        return SqueezeCandidate(symbol, closes.last(), percentile, trend, volRatio)
    }

    /** Largest bid/ask walls within ±5% of price from a depth snapshot. */
    fun depthWalls(
        symbol: String,
        price: Double,
        bids: List<Pair<Double, Double>>,
        asks: List<Pair<Double, Double>>
    ): DepthWalls? {
        if (price <= 0) return null
        val bidWall = bids.filter { it.first >= price * 0.95 && it.first <= price }
            .maxByOrNull { it.first * it.second }
        val askWall = asks.filter { it.first <= price * 1.05 && it.first >= price }
            .maxByOrNull { it.first * it.second }
        if (bidWall == null && askWall == null) return null
        return DepthWalls(
            symbol = symbol,
            bidWallPrice = bidWall?.first,
            bidWallUsd = bidWall?.let { it.first * it.second } ?: 0.0,
            bidDistancePct = bidWall?.let { (it.first / price - 1.0) * 100.0 },
            askWallPrice = askWall?.first,
            askWallUsd = askWall?.let { it.first * it.second } ?: 0.0,
            askDistancePct = askWall?.let { (it.first / price - 1.0) * 100.0 }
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
