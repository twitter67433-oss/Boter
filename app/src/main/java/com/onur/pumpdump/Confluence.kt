package com.onur.pumpdump

import java.util.Locale
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Confluence scoring engine: combines every analysis the app already
 * computes (cycle position, base structure, early-rise pattern, daily
 * RSI/EMA25, short-candidate RSI/EMA/trigger, funding, long/short ratio,
 * OI change, volume spike, Bollinger squeeze, wick repeats, whale balance,
 * real liquidation aggregates, order-book walls, 30d support/resistance,
 * backtest follow-through, market mood) into one transparent score per
 * coin and direction.
 *
 * Honesty rules:
 * - The score is a confidence score (güven skoru), NEVER a guarantee.
 * - Missing data => component passed=null, valueText "veri yok", 0 points,
 *   and the score is normalized over the AVAILABLE maxPoints only:
 *   score = earned / availableMax * 100.
 * - A coin is rankable only if availableMax >= 55% of the direction's
 *   total maxPoints, so a coin cannot score high on two lucky signals.
 * - Only score >= [MIN_SCORE] picks are returned (top 5 per direction).
 *   bestDipScore/bestShortScore expose the best raw score below the
 *   threshold so the UI can say "şu an güçlü aday yok, bekle".
 *
 * Weights (maxPoints, documented per component in the builders below):
 * DIP_LONG total 119: drop-from-high 10, base tightness 8, sweep 7,
 * daily RSI 7, early-rise 6, cycle timing 6, daily EMA25 distance 6,
 * funding 6, whale balance 6, liquidation flush 6, days-since-peak 5,
 * L/S ratio 5, 30d support distance 5, backtest 5, crashed status 4,
 * OI 4, volume spike 4, squeeze 4, wick (reverse) 4, walls 4,
 * not-a-pump 4, mood 3.
 * TEPE_SHORT total 124: 24h run-up 10, short candidate 8, exhaustion
 * trigger 8, wick repeats 7, funding 7, RSI 1h 6, EMA25 distance 1h 6,
 * daily RSI 6, cycle/near-high 6, L/S ratio 6, whale balance 6,
 * liquidation start 6, daily EMA25 distance 5, OI 5, volume climax 5,
 * 30d resistance distance 5, backtest 5, walls 4, early-rise (reverse) 4,
 * squeeze 3, mood 3, not-in-dip-base 3.
 *
 * Absence from a scanner list is only treated as a known negative when
 * the coin was actually scanned for that list (detailedSymbols, or a
 * prefilter it provably fails, e.g. 24h change < +35% for shorts).
 * Funding/L/S absence from the extremes lists is treated as known-neutral
 * (the lists are the top/bottom of ALL coins), with partial points and
 * the assumption stated in valueText.
 */
object Confluence {

    const val MIN_SCORE = 65

    private const val MAX_CANDIDATES = 160
    private const val MIN_AVAILABLE_RATIO = 0.55
    private const val DAY_MS = 86_400_000.0

    fun compute(
        stats: List<CoinStats>,
        crashed: List<CrashedCoin>,
        scanner: Repository.Scanner,
        backtests: List<BacktestResult> = emptyList(),
        liqAggregates: Map<String, LiquidationFeed.Aggregate> = emptyMap()
    ): TopPicks {
        val nowMs = System.currentTimeMillis()
        val statsBy = stats.associateBy { it.symbol }
        val crashedBy = crashed.associateBy { it.symbol }
        val earlyBy = scanner.early.associateBy { it.symbol }
        val shortBy = scanner.shorts.associateBy { it.symbol }
        val dipBy = scanner.dips.associateBy { it.symbol }
        val wickBy = scanner.wicks.associateBy { it.symbol }
        val fundingBy = scanner.fundingExtremes.associateBy { it.symbol }
        val spikeBy = scanner.volumeSpikes.associateBy { it.symbol }
        val squeezeBy = scanner.squeezes.associateBy { it.symbol }
        val wallsBy = scanner.depthWalls.associateBy { it.symbol }
        val lsBy = scanner.lsExtremes.associateBy { it.symbol }
        val whalesBy = scanner.whales.groupBy { it.symbol }
        val detailedIndex = scanner.detailedSymbols.withIndex()
            .associate { it.value to it.index }

        // Candidate pool: scanner-list symbols first (strongest setups
        // first), then crashed / deep-drop / big-mover stats by
        // |24h change|. Capped so scoring stays fast on device.
        val pool = LinkedHashSet<String>()
        scanner.shorts.forEach { pool.add(it.symbol) }
        scanner.dips.forEach { pool.add(it.symbol) }
        scanner.early.forEach { pool.add(it.symbol) }
        scanner.wicks.forEach { pool.add(it.symbol) }
        scanner.volumeSpikes.forEach { pool.add(it.symbol) }
        scanner.fundingExtremes.forEach { pool.add(it.symbol) }
        scanner.lsExtremes.forEach { pool.add(it.symbol) }
        scanner.squeezes.forEach { pool.add(it.symbol) }
        scanner.depthWalls.forEach { pool.add(it.symbol) }
        scanner.whales.forEach { pool.add(it.symbol) }
        // Remaining pool (crashed + deep-drop/big-mover stats) by
        // |24h change|, so the cap keeps the most active coins.
        val rest = LinkedHashSet<String>()
        crashed.forEach { rest.add(it.symbol) }
        stats.filter { coin ->
            val drop = dropFromHigh(coin)
            val change = coin.ticker?.change24hPct
            (drop != null && drop <= -60.0) || (change != null && change >= 20.0)
        }.forEach { rest.add(it.symbol) }
        rest.sortedByDescending {
            abs(statsBy[it]?.ticker?.change24hPct ?: 0.0)
        }.forEach { pool.add(it) }

        val dipScored = mutableListOf<Scored>()
        val shortScored = mutableListOf<Scored>()
        for (symbol in pool.take(MAX_CANDIDATES)) {
            val ctx = buildCtx(
                symbol = symbol,
                stats = statsBy[symbol],
                crashed = crashedBy[symbol],
                early = earlyBy[symbol],
                short = shortBy[symbol],
                scannerDip = dipBy[symbol],
                wick = wickBy[symbol],
                fundingExtreme = fundingBy[symbol],
                spike = spikeBy[symbol],
                squeeze = squeezeBy[symbol],
                walls = wallsBy[symbol],
                ls = lsBy[symbol],
                whales = whalesBy[symbol].orEmpty(),
                detailedIndex = detailedIndex[symbol],
                nowMs = nowMs
            ) ?: continue
            val liq = liqAggregates[symbol]
            scoreOf(dipComponents(ctx, scanner, backtests, liq))?.let { (score, comps) ->
                dipScored.add(Scored(ctx, score, comps))
            }
            scoreOf(shortComponents(ctx, scanner, backtests, liq))?.let { (score, comps) ->
                shortScored.add(Scored(ctx, score, comps))
            }
        }

        val dipRanked = dipScored.sortedWith(
            compareByDescending<Scored> { it.score }.thenBy { it.ctx.symbol }
        )
        val shortRanked = shortScored.sortedWith(
            compareByDescending<Scored> { it.score }.thenBy { it.ctx.symbol }
        )
        return TopPicks(
            dipLongs = dipRanked.filter { it.score >= MIN_SCORE }.take(5)
                .map { buildPick(it, PickDirection.DIP_LONG) },
            tepeShorts = shortRanked.filter { it.score >= MIN_SCORE }.take(5)
                .map { buildPick(it, PickDirection.TEPE_SHORT) },
            threshold = MIN_SCORE,
            scannedCount = max(stats.size, scanner.scannedCount),
            computedAtMs = nowMs,
            bestDipScore = dipRanked.firstOrNull()?.score ?: 0,
            bestShortScore = shortRanked.firstOrNull()?.score ?: 0
        )
    }

    private class Scored(
        val ctx: Ctx,
        val score: Int,
        val components: List<ScoreComponent>
    )

    /** Normalized score, or null when too little data is available. */
    private fun scoreOf(components: List<ScoreComponent>): Pair<Int, List<ScoreComponent>>? {
        val totalMax = components.sumOf { it.maxPoints }
        val availableMax = components.filter { it.passed != null }.sumOf { it.maxPoints }
        if (totalMax <= 0.0 || availableMax < totalMax * MIN_AVAILABLE_RATIO) return null
        val earned = components.sumOf { it.points }
        val score = (earned / availableMax * 100.0).roundToInt().coerceIn(0, 100)
        return score to components
    }

    // ---------- per-coin context ----------

    private class Ctx(
        val symbol: String,
        val stats: CoinStats?,
        val crashed: CrashedCoin?,
        val early: EarlyCandidate?,
        val short: ShortCandidate?,
        val dip: DipCandidate?,
        val wick: WickCandidate?,
        val spike: VolumeSpike?,
        val squeeze: SqueezeCandidate?,
        val walls: DepthWalls?,
        val price: Double,
        val change24hPct: Double,
        val changeKnown: Boolean,
        val daily: List<Candle>,
        val dropFromHighPct: Double?,
        val daysSincePeak: Int?,
        val range14dPct: Double?,
        val baseLow14: Double?,
        val baseHigh14: Double?,
        val low30: Double?,
        val high30: Double?,
        val rsiDaily: Double?,
        val ema25DailyDistPct: Double?,
        val sweepRecent7: Boolean?,
        val fundingPct: Double?,
        val lsRatio: Double?,
        val oiChangePct: Double?,
        val whaleBuyQuote: Double,
        val whaleSellQuote: Double,
        val whaleCount: Int,
        val detailed: Boolean,
        val detailedIndex: Int?,
        val daysSinceLastPumpPeak: Double?,
        val nowMs: Long
    )

    private fun dropFromHigh(coin: CoinStats): Double? {
        if (coin.daily.isEmpty()) return null
        val high = coin.daily.maxOf { it.high }
        val price = coin.ticker?.lastPrice?.takeIf { it > 0 }
            ?: coin.daily.last().close
        if (high <= 0 || price <= 0) return null
        return (price / high - 1.0) * 100.0
    }

    private fun buildCtx(
        symbol: String,
        stats: CoinStats?,
        crashed: CrashedCoin?,
        early: EarlyCandidate?,
        short: ShortCandidate?,
        scannerDip: DipCandidate?,
        wick: WickCandidate?,
        fundingExtreme: FundingExtreme?,
        spike: VolumeSpike?,
        squeeze: SqueezeCandidate?,
        walls: DepthWalls?,
        ls: LsExtreme?,
        whales: List<WhaleTrade>,
        detailedIndex: Int?,
        nowMs: Long
    ): Ctx? {
        val daily = stats?.daily ?: emptyList()
        // Dip candidate from scanner, or derived from daily when the
        // scanner had no stats (background alert path).
        val dip = scannerDip ?: if (daily.size >= 40) {
            Analysis.dipCandidate(symbol, daily)
        } else null

        val price = listOfNotNull(
            stats?.ticker?.lastPrice,
            short?.price,
            early?.price,
            dip?.price,
            spike?.price,
            squeeze?.price,
            wick?.rangePrice,
            crashed?.currentPrice,
            daily.lastOrNull()?.close
        ).firstOrNull { it > 0 } ?: return null

        val change = stats?.ticker?.change24hPct
            ?: short?.change24hPct
            ?: fundingExtreme?.change24hPct
            ?: ls?.change24hPct

        val high1y = daily.maxOfOrNull { it.high }
        val drop = if (high1y != null && high1y > 0) {
            (price / high1y - 1.0) * 100.0
        } else {
            dip?.dropFromHighPct ?: crashed?.dropPct
        }
        val daysSincePeak = crashed?.daysSincePeak ?: if (daily.isNotEmpty()) {
            var highIdx = 0
            for (i in daily.indices) if (daily[i].high > daily[highIdx].high) highIdx = i
            daily.size - 1 - highIdx
        } else null

        val last14 = if (daily.size >= 14) daily.takeLast(14) else emptyList()
        val baseLow14 = last14.minOfOrNull { it.low }?.takeIf { it > 0 }
        val baseHigh14 = last14.maxOfOrNull { it.high }?.takeIf { it > 0 }
        val range14 = if (baseLow14 != null && baseHigh14 != null) {
            (baseHigh14 / baseLow14 - 1.0) * 100.0
        } else {
            dip?.range14dPct
        }
        val last30 = if (daily.size >= 14) daily.takeLast(30) else emptyList()
        val low30 = last30.minOfOrNull { it.low }?.takeIf { it > 0 }
        val high30 = last30.maxOfOrNull { it.high }?.takeIf { it > 0 }

        val closes = daily.map { it.close }
        val rsiDaily = if (closes.size >= 20) Analysis.rsi(closes) else null
        val ema25Daily = if (closes.size >= 25) Analysis.ema(closes, 25) else null
        val emaDist = if (ema25Daily != null && ema25Daily > 0) {
            (price / ema25Daily - 1.0) * 100.0
        } else null

        val sweepRecent7 = if (daily.size >= 27) {
            var swept = false
            for (i in max(20, daily.size - 7) until daily.size) {
                var priorLow = Double.MAX_VALUE
                for (j in i - 20 until i) priorLow = min(priorLow, daily[j].low)
                if (daily[i].low < priorLow && daily[i].close > priorLow) swept = true
            }
            swept
        } else {
            dip?.sweptLowRecently
        }

        val lastPump = stats?.pumps?.maxByOrNull { it.peakTime }
        val daysSinceLastPumpPeak = lastPump?.let { pump ->
            val refMs = daily.lastOrNull()?.openTime ?: nowMs
            ((refMs - pump.peakTime) / DAY_MS).coerceAtLeast(0.0)
        }

        return Ctx(
            symbol = symbol,
            stats = stats,
            crashed = crashed,
            early = early,
            short = short,
            dip = dip,
            wick = wick,
            spike = spike,
            squeeze = squeeze,
            walls = walls,
            price = price,
            change24hPct = change ?: 0.0,
            changeKnown = change != null,
            daily = daily,
            dropFromHighPct = drop,
            daysSincePeak = daysSincePeak,
            range14dPct = range14,
            baseLow14 = baseLow14,
            baseHigh14 = baseHigh14,
            low30 = low30,
            high30 = high30,
            rsiDaily = rsiDaily,
            ema25DailyDistPct = emaDist,
            sweepRecent7 = sweepRecent7,
            fundingPct = short?.fundingPct ?: fundingExtreme?.fundingPct,
            lsRatio = ls?.ratio,
            oiChangePct = short?.oiChange24hPct,
            whaleBuyQuote = whales.filter { it.buy }.sumOf { it.quoteValue },
            whaleSellQuote = whales.filter { !it.buy }.sumOf { it.quoteValue },
            whaleCount = whales.size,
            detailed = detailedIndex != null,
            detailedIndex = detailedIndex,
            daysSinceLastPumpPeak = daysSinceLastPumpPeak,
            nowMs = nowMs
        )
    }

    // ---------- component helpers ----------

    /** points=null => veri yok (passed=null, excluded from denominator). */
    private fun comp(
        label: String,
        maxPoints: Double,
        points: Double?,
        passed: Boolean?,
        valueText: String
    ): ScoreComponent = if (points == null) {
        ScoreComponent(label, null, "veri yok", 0.0, maxPoints)
    } else {
        ScoreComponent(
            label, passed, valueText,
            points.coerceIn(0.0, maxPoints), maxPoints
        )
    }

    private fun pct(v: Double): String =
        (if (v > 0) "+" else "") + String.format(Locale.US, "%.1f", v) + "%"

    private fun num(v: Double, decimals: Int = 0): String =
        String.format(Locale.US, "%.${decimals}f", v)

    private fun money(v: Double): String = when {
        v >= 1_000_000 -> String.format(Locale.US, "$%.2fM", v / 1_000_000)
        v >= 1_000 -> String.format(Locale.US, "$%.0fk", v / 1_000)
        else -> String.format(Locale.US, "$%.0f", v)
    }

    /**
     * Backtest follow-through points (max 5). Hit rate is scaled against
     * 50% and discounted for small samples; n is always shown.
     */
    private fun backtestPoints(result: BacktestResult?): Pair<Double, String>? {
        if (result == null || result.samples == 0) return null
        val sampleFactor = when {
            result.samples >= 100 -> 1.0
            result.samples >= 30 -> 0.8
            result.samples >= 10 -> 0.6
            else -> 0.35
        }
        val points = 5.0 * min(1.0, result.hitRatePct / 50.0) * sampleFactor
        val text = "isabet %${num(result.hitRatePct)} (n=${result.samples})"
        return points to text
    }

    private fun backtestComponent(
        backtests: List<BacktestResult>,
        primaryKeyword: String,
        secondaryKeyword: String?,
        secondaryActive: Boolean
    ): ScoreComponent {
        val label = "Backtest takibi"
        val primary = backtests.firstOrNull {
            it.setup.contains(primaryKeyword, ignoreCase = true)
        }
        val secondary = if (secondaryActive && secondaryKeyword != null) {
            backtests.firstOrNull {
                it.setup.contains(secondaryKeyword, ignoreCase = true)
            }
        } else null
        val p = backtestPoints(primary)
        val s = backtestPoints(secondary)
        return when {
            p != null && s != null -> comp(
                label, 5.0, (p.first + s.first) / 2.0,
                (p.first + s.first) / 2.0 >= 2.5,
                "${p.second} + ${s.second}"
            )
            p != null -> comp(label, 5.0, p.first, p.first >= 2.5, p.second)
            s != null -> comp(label, 5.0, s.first, s.first >= 2.5, s.second)
            else -> comp(label, 5.0, null, null, "")
        }
    }

    // ---------- DIP_LONG scoring (total max 119) ----------

    private fun dipComponents(
        ctx: Ctx,
        scanner: Repository.Scanner,
        backtests: List<BacktestResult>,
        liq: LiquidationFeed.Aggregate?
    ): List<ScoreComponent> {
        val out = mutableListOf<ScoreComponent>()

        // 1) Drop from 1y high (10): deeper = more washed out.
        val drop = ctx.dropFromHighPct
        out.add(
            if (drop == null) comp("Zirveden düşüş", 10.0, null, null, "")
            else comp(
                "Zirveden düşüş", 10.0,
                when {
                    drop <= -85 -> 10.0
                    drop <= -75 -> 8.0
                    drop <= -65 -> 6.0
                    drop <= -55 -> 4.0
                    drop <= -40 -> 2.0
                    else -> 0.0
                },
                drop <= -60.0,
                "1y zirveden ${pct(drop)}"
            )
        )

        // 2) Crashed-list status (4): -80%+ from high.
        val crashedKnown = ctx.crashed != null || ctx.daily.isNotEmpty() || ctx.dip != null
        out.add(
            if (!crashedKnown) comp("Çöküş listesi", 4.0, null, null, "")
            else comp(
                "Çöküş listesi", 4.0,
                if (ctx.crashed != null) 4.0 else 0.0,
                ctx.crashed != null,
                if (ctx.crashed != null) {
                    "çöküş listesinde (${pct(ctx.crashed.dropPct)})"
                } else "çöküş listesinde değil"
            )
        )

        // 3) Days since peak (5): dump needs time to mature.
        val dsp = ctx.daysSincePeak
        out.add(
            if (dsp == null) comp("Zirveden geçen süre", 5.0, null, null, "")
            else comp(
                "Zirveden geçen süre", 5.0,
                when {
                    dsp >= 90 -> 5.0
                    dsp >= 60 -> 4.0
                    dsp >= 30 -> 3.0
                    dsp >= 14 -> 1.5
                    else -> 0.0
                },
                dsp >= 30,
                "zirveden $dsp gün"
            )
        )

        // 4) Pump-cycle timing (6): where are we vs the coin's own cycle?
        val stats = ctx.stats
        val daysSincePump = ctx.daysSinceLastPumpPeak
        out.add(
            when {
                stats == null || ctx.daily.isEmpty() ->
                    comp("Pump döngüsü", 6.0, null, null, "")
                stats.pumps.isEmpty() ->
                    comp("Pump döngüsü", 6.0, 0.0, false, "pump geçmişi yok")
                daysSincePump == null ->
                    comp("Pump döngüsü", 6.0, null, null, "")
                else -> {
                    val cycle = stats.cycleDays
                    val points = if (cycle != null && cycle > 0) {
                        val ratio = daysSincePump / cycle
                        when {
                            ratio in 0.8..1.5 -> 6.0
                            ratio in 0.6..0.8 || ratio in 1.5..2.0 -> 4.0
                            ratio >= 0.4 -> 2.0
                            else -> 0.0
                        }
                    } else {
                        when {
                            daysSincePump >= 60 -> 4.0
                            daysSincePump >= 30 -> 3.0
                            daysSincePump >= 14 -> 1.0
                            else -> 0.0
                        }
                    }
                    val dumpText = stats.avgDumpDays?.let {
                        ", ort. dump ${num(it)}g"
                    } ?: ""
                    val cycleText = cycle?.let { ", döngü ~${num(it)}g" } ?: ""
                    comp(
                        "Pump döngüsü", 6.0, points, points >= 4.0,
                        "son pump tepesi ${num(daysSincePump)}g önce$cycleText$dumpText"
                    )
                }
            }
        )

        // 5) 14d base tightness (8).
        val range14 = ctx.range14dPct
        out.add(
            if (range14 == null) comp("14g baz darlığı", 8.0, null, null, "")
            else comp(
                "14g baz darlığı", 8.0,
                when {
                    range14 <= 12 -> 8.0
                    range14 <= 18 -> 6.0
                    range14 <= 25 -> 4.0
                    range14 <= 35 -> 2.0
                    else -> 0.0
                },
                range14 <= 25.0,
                "14g aralık %${num(range14)}"
            )
        )

        // 6) Dip sweep / liquidity grab below base low (7).
        val lastSweepAgeDays = stats?.lastSweepTime?.let {
            (ctx.nowMs - it) / DAY_MS
        }
        out.add(
            when {
                ctx.sweepRecent7 == true -> comp(
                    "Dip süpürme", 7.0, 7.0, true, "son 7g dip süpürme var"
                )
                ctx.sweepRecent7 == null && stats == null ->
                    comp("Dip süpürme", 7.0, null, null, "")
                lastSweepAgeDays != null && lastSweepAgeDays <= 30 -> comp(
                    "Dip süpürme", 7.0, 4.0, true,
                    "son süpürme ${num(lastSweepAgeDays)}g önce"
                )
                stats != null && stats.sweepCount > 0 -> comp(
                    "Dip süpürme", 7.0, 1.0, false,
                    "geçmişte ${stats.sweepCount} süpürme, yakında yok"
                )
                else -> comp("Dip süpürme", 7.0, 0.0, false, "süpürme yok")
            }
        )

        // 7) Early slow-rise pattern (6): confirmation the base is lifting.
        val early = ctx.early
        out.add(
            when {
                early != null -> comp(
                    "Erken yükseliş deseni", 6.0,
                    6.0 * early.score.coerceIn(0, 7) / 7.0, true,
                    "8s ${pct(early.change8hPct)}, desen skoru ${early.score}/7"
                )
                ctx.detailed -> comp(
                    "Erken yükseliş deseni", 6.0, 0.0, false,
                    "erken yükseliş deseni yok"
                )
                else -> comp("Erken yükseliş deseni", 6.0, null, null, "")
            }
        )

        // 8) Daily RSI (7): oversold-to-neutral is dip territory.
        val rsiD = ctx.rsiDaily
        out.add(
            if (rsiD == null) comp("Günlük RSI", 7.0, null, null, "")
            else comp(
                "Günlük RSI", 7.0,
                when {
                    rsiD <= 30 -> 7.0
                    rsiD <= 40 -> 5.5
                    rsiD <= 50 -> 4.0
                    rsiD <= 60 -> 2.0
                    else -> 0.0
                },
                rsiD <= 55.0,
                "günlük RSI ${num(rsiD)}"
            )
        )

        // 9) Daily EMA25 distance (6): below but not in freefall.
        val emaDist = ctx.ema25DailyDistPct
        out.add(
            if (emaDist == null) comp("EMA25 mesafesi (günlük)", 6.0, null, null, "")
            else {
                val points = when {
                    emaDist in -12.0..2.0 -> 6.0
                    emaDist in -20.0..-12.0 || emaDist in 2.0..8.0 -> 4.0
                    emaDist in -30.0..-20.0 -> 2.0
                    else -> 1.0
                }
                comp(
                    "EMA25 mesafesi (günlük)", 6.0, points, points >= 4.0,
                    "EMA25'e mesafe ${pct(emaDist)}"
                )
            }
        )

        // 10) Funding (6): negative funding = crowded shorts = fuel.
        val funding = ctx.fundingPct
        out.add(
            when {
                funding != null -> comp(
                    "Funding", 6.0,
                    when {
                        funding <= -0.05 -> 6.0
                        funding <= -0.02 -> 5.0
                        funding <= 0.0 -> 3.0
                        funding <= 0.03 -> 1.5
                        else -> 0.0
                    },
                    funding <= 0.0,
                    "funding %${num(funding, 3)}"
                )
                scanner.fundingExtremes.isNotEmpty() -> comp(
                    "Funding", 6.0, 2.0, false,
                    "funding uçlarda değil (nötr varsayıldı)"
                )
                else -> comp("Funding", 6.0, null, null, "")
            }
        )

        // 11) Long/short account ratio (5): few longs = room to squeeze up.
        val ls = ctx.lsRatio
        out.add(
            when {
                ls != null -> comp(
                    "Long/short oranı", 5.0,
                    when {
                        ls <= 0.7 -> 5.0
                        ls <= 0.9 -> 4.0
                        ls <= 1.1 -> 2.5
                        ls <= 1.5 -> 1.0
                        else -> 0.0
                    },
                    ls <= 0.9,
                    "L/S oranı ${num(ls, 2)}"
                )
                scanner.lsExtremes.isNotEmpty() -> comp(
                    "Long/short oranı", 5.0, 1.5, false,
                    "L/S uçlarda değil (nötr varsayıldı)"
                )
                else -> comp("Long/short oranı", 5.0, null, null, "")
            }
        )

        // 12) OI change (4): OI flushed = weak hands already out.
        val oi = ctx.oiChangePct
        out.add(
            if (oi == null) comp("OI değişimi", 4.0, null, null, "")
            else comp(
                "OI değişimi", 4.0,
                when {
                    oi <= -10 -> 4.0
                    oi <= 0 -> 3.0
                    oi <= 15 -> 2.0
                    else -> 0.5
                },
                oi <= 0.0,
                "OI 24s ${pct(oi)}"
            )
        )

        // 13) Volume spike (4): buying volume confirms, selling warns.
        val spike = ctx.spike
        out.add(
            when {
                spike != null -> {
                    val points = when {
                        spike.change1hPct > 0 && spike.ratio >= 5 -> 4.0
                        spike.change1hPct > 0 -> 3.0
                        else -> 1.0
                    }
                    comp(
                        "Hacim patlaması", 4.0, points, points >= 3.0,
                        "hacim x${num(spike.ratio, 1)}, 1s ${pct(spike.change1hPct)}"
                    )
                }
                ctx.detailed -> comp(
                    "Hacim patlaması", 4.0, 1.0, false, "hacim patlaması yok"
                )
                else -> comp("Hacim patlaması", 4.0, null, null, "")
            }
        )

        // 14) Bollinger squeeze (4): coiled base, direction from trend.
        out.add(squeezeComponent(ctx, forDip = true))

        // 15) Upper-wick repeats (4): rejection overhead = reverse signal.
        val wick = ctx.wick
        out.add(
            if (wick != null) comp(
                "İğne tekrarları", 4.0, 0.0, false,
                "üst iğne tekrarı var (ters sinyal), ${wick.repeatCount} tekrar"
            ) else comp("İğne tekrarları", 4.0, null, null, "")
        )

        // 16) Whale balance last 1h (6).
        out.add(whaleComponent(ctx, forDip = true))

        // 17) Real liquidation flow (6): long flush = capitulation done.
        out.add(liqComponent(liq, forDip = true))

        // 18) Order-book walls (4): bid wall below = support.
        out.add(wallsComponent(ctx, forDip = true))

        // 19) Distance above 30d low (5): near support = defined risk.
        val low30 = ctx.low30
        out.add(
            if (low30 == null || low30 <= 0) {
                comp("30g destek mesafesi", 5.0, null, null, "")
            } else {
                val distAbove = (ctx.price / low30 - 1.0) * 100.0
                comp(
                    "30g destek mesafesi", 5.0,
                    when {
                        distAbove <= 3 -> 5.0
                        distAbove <= 7 -> 4.0
                        distAbove <= 12 -> 2.5
                        distAbove <= 20 -> 1.0
                        else -> 0.0
                    },
                    distAbove <= 7.0,
                    "30g dibin %${num(distAbove)} üstünde"
                )
            }
        )

        // 20) Backtest follow-through (5): dip setup, blended with early
        // setup when the early-rise pattern is also active.
        out.add(backtestComponent(backtests, "dip", "erken", ctx.early != null))

        // 21) Market mood (3): fear favors dip hunting.
        out.add(moodComponent(scanner, forDip = true))

        // 22) Not an overextended pump (4): chasing is the opposite trade.
        out.add(
            when {
                ctx.short != null -> comp(
                    "Şişmiş pump değil", 4.0, 0.0, false,
                    "şişmiş pump / short adayı (ters)"
                )
                ctx.changeKnown && ctx.change24hPct < 35.0 -> comp(
                    "Şişmiş pump değil", 4.0, 3.0, true,
                    "şişmiş pump değil (24s ${pct(ctx.change24hPct)})"
                )
                ctx.detailed -> comp(
                    "Şişmiş pump değil", 4.0, 3.0, true, "short adayı değil"
                )
                else -> comp("Şişmiş pump değil", 4.0, null, null, "")
            }
        )

        return out
    }

    // ---------- TEPE_SHORT scoring (total max 124) ----------

    private fun shortComponents(
        ctx: Ctx,
        scanner: Repository.Scanner,
        backtests: List<BacktestResult>,
        liq: LiquidationFeed.Aggregate?
    ): List<ScoreComponent> {
        val out = mutableListOf<ScoreComponent>()
        val short = ctx.short

        // 1) 24h run-up (10): the overextension itself.
        out.add(
            if (!ctx.changeKnown) comp("24s şişme", 10.0, null, null, "")
            else comp(
                "24s şişme", 10.0,
                when {
                    ctx.change24hPct >= 80 -> 10.0
                    ctx.change24hPct >= 50 -> 8.5
                    ctx.change24hPct >= 35 -> 7.0
                    ctx.change24hPct >= 20 -> 4.5
                    ctx.change24hPct >= 10 -> 2.0
                    else -> 0.0
                },
                ctx.change24hPct >= 35.0,
                "24s ${pct(ctx.change24hPct)}"
            )
        )

        // 2) Short candidate present (8): +35%/24h and RSI1h >= 85.
        out.add(
            when {
                short != null -> comp(
                    "Short adayı", 8.0,
                    short.score.coerceIn(0, 8).toDouble(), true,
                    "short adayı, skor ${short.score}/8"
                )
                ctx.changeKnown && ctx.change24hPct < 35.0 -> comp(
                    "Short adayı", 8.0, 0.0, false,
                    "24s +%35 altında, aday değil"
                )
                ctx.detailed -> comp(
                    "Short adayı", 8.0, 0.0, false,
                    "short adayı değil (RSI koşulu yok)"
                )
                else -> comp("Short adayı", 8.0, null, null, "")
            }
        )

        // 3) Hourly RSI (6).
        out.add(
            if (short == null) comp("RSI (1s)", 6.0, null, null, "")
            else comp(
                "RSI (1s)", 6.0,
                when {
                    short.rsi1h >= 92 -> 6.0
                    short.rsi1h >= 88 -> 5.0
                    short.rsi1h >= 85 -> 4.0
                    short.rsi1h >= 80 -> 2.5
                    else -> 1.0
                },
                short.rsi1h >= 85.0,
                "RSI 1s ${num(short.rsi1h)}"
            )
        )

        // 4) Hourly EMA25 distance (6): stretched above mean = snap-back fuel.
        out.add(
            if (short == null) comp("EMA25 mesafesi (1s)", 6.0, null, null, "")
            else comp(
                "EMA25 mesafesi (1s)", 6.0,
                when {
                    short.ema25DistancePct >= 15 -> 6.0
                    short.ema25DistancePct >= 10 -> 5.0
                    short.ema25DistancePct >= 5 -> 3.5
                    short.ema25DistancePct >= 2 -> 2.0
                    else -> 0.5
                },
                short.ema25DistancePct >= 5.0,
                "EMA25 üstü ${pct(short.ema25DistancePct)} (1s)"
            )
        )

        // 5) Exhaustion trigger (8): 1h close back below EMA7.
        out.add(
            when {
                short == null -> comp("Tükenme tetiği", 8.0, null, null, "")
                short.exhaustionTrigger -> comp(
                    "Tükenme tetiği", 8.0, 8.0, true,
                    "tetik aktif: 1s kapanış EMA7 altında"
                )
                else -> comp(
                    "Tükenme tetiği", 8.0, 0.0, false,
                    "tetik yok: 1s EMA7 altı kapanış bekleniyor"
                )
            }
        )

        // 6) Daily RSI (6).
        val rsiD = ctx.rsiDaily
        out.add(
            if (rsiD == null) comp("Günlük RSI", 6.0, null, null, "")
            else comp(
                "Günlük RSI", 6.0,
                when {
                    rsiD >= 80 -> 6.0
                    rsiD >= 75 -> 5.0
                    rsiD >= 70 -> 4.0
                    rsiD >= 65 -> 2.5
                    rsiD >= 55 -> 1.0
                    else -> 0.0
                },
                rsiD >= 70.0,
                "günlük RSI ${num(rsiD)}"
            )
        )

        // 7) Daily EMA25 distance (5).
        val emaDist = ctx.ema25DailyDistPct
        out.add(
            if (emaDist == null) comp("EMA25 mesafesi (günlük)", 5.0, null, null, "")
            else comp(
                "EMA25 mesafesi (günlük)", 5.0,
                when {
                    emaDist >= 25 -> 5.0
                    emaDist >= 15 -> 4.0
                    emaDist >= 8 -> 3.0
                    emaDist >= 3 -> 1.5
                    else -> 0.0
                },
                emaDist >= 8.0,
                "EMA25 üstü ${pct(emaDist)} (günlük)"
            )
        )

        // 8) Cycle position (6): near highs + fresh pump peak.
        val drop = ctx.dropFromHighPct
        out.add(
            if (drop == null) comp("Döngü / zirveye yakınlık", 6.0, null, null, "")
            else {
                val nearPoints = when {
                    drop >= -5 -> 3.0
                    drop >= -15 -> 2.0
                    drop >= -30 -> 1.0
                    else -> 0.0
                }
                val daysSincePump = ctx.daysSinceLastPumpPeak
                val pumpPoints = when {
                    daysSincePump == null -> 0.0
                    daysSincePump <= 7 -> 3.0
                    daysSincePump <= 14 -> 2.5
                    daysSincePump <= 30 -> 1.5
                    daysSincePump <= 60 -> 0.5
                    else -> 0.0
                }
                val pumpText = when {
                    daysSincePump != null ->
                        "son pump tepesi ${num(daysSincePump)}g önce"
                    ctx.stats != null && ctx.daily.isNotEmpty() -> "pump geçmişi yok"
                    else -> "pump geçmişi bilinmiyor"
                }
                val points = nearPoints + pumpPoints
                comp(
                    "Döngü / zirveye yakınlık", 6.0, points, points >= 4.0,
                    "zirveden ${pct(drop)}, $pumpText"
                )
            }
        )

        // 9) Upper-wick repeats (7): repeated rejection at the top.
        val wick = ctx.wick
        out.add(
            if (wick == null) comp("İğne tekrarları", 7.0, null, null, "")
            else {
                var points = when {
                    wick.repeatCount >= 3 -> 7.0
                    wick.repeatCount == 2 -> 5.5
                    else -> 3.5
                }
                if (wick.wickPct >= 40) points = min(7.0, points + 0.5)
                comp(
                    "İğne tekrarları", 7.0, points, wick.repeatCount >= 2,
                    "${wick.repeatCount} iğne tekrarı, iğne ${pct(wick.wickPct)}"
                )
            }
        )

        // 10) Funding (7): crowded longs pay to stay long.
        val funding = ctx.fundingPct
        out.add(
            when {
                funding != null -> comp(
                    "Funding", 7.0,
                    when {
                        funding >= 0.10 -> 7.0
                        funding >= 0.05 -> 6.0
                        funding >= 0.03 -> 4.5
                        funding >= 0.01 -> 2.5
                        funding >= 0.0 -> 1.0
                        else -> 0.0
                    },
                    funding >= 0.03,
                    "funding %${num(funding, 3)}"
                )
                scanner.fundingExtremes.isNotEmpty() -> comp(
                    "Funding", 7.0, 1.5, false,
                    "funding uçlarda değil (nötr varsayıldı)"
                )
                else -> comp("Funding", 7.0, null, null, "")
            }
        )

        // 11) Long/short ratio (6): everyone long = exit liquidity thin.
        val ls = ctx.lsRatio
        out.add(
            when {
                ls != null -> comp(
                    "Long/short oranı", 6.0,
                    when {
                        ls >= 2.5 -> 6.0
                        ls >= 2.0 -> 5.0
                        ls >= 1.6 -> 3.5
                        ls >= 1.3 -> 2.0
                        ls >= 1.0 -> 1.0
                        else -> 0.0
                    },
                    ls >= 1.6,
                    "L/S oranı ${num(ls, 2)}"
                )
                scanner.lsExtremes.isNotEmpty() -> comp(
                    "Long/short oranı", 6.0, 1.5, false,
                    "L/S uçlarda değil (nötr varsayıldı)"
                )
                else -> comp("Long/short oranı", 6.0, null, null, "")
            }
        )

        // 12) OI change (5): fresh leveraged longs piling in.
        val oi = ctx.oiChangePct
        out.add(
            if (oi == null) comp("OI değişimi", 5.0, null, null, "")
            else comp(
                "OI değişimi", 5.0,
                when {
                    oi >= 50 -> 5.0
                    oi >= 30 -> 4.0
                    oi >= 15 -> 2.5
                    oi >= 0 -> 1.0
                    else -> 0.0
                },
                oi >= 15.0,
                "OI 24s ${pct(oi)}"
            )
        )

        // 13) Volume climax (5): blow-off volume, or selling already started.
        val spike = ctx.spike
        out.add(
            when {
                spike != null -> {
                    val points = when {
                        spike.change1hPct <= -2 -> 4.5
                        spike.ratio >= 5 -> 5.0
                        spike.ratio >= 3 -> 4.0
                        else -> 3.0
                    }
                    comp(
                        "Hacim klimaksı", 5.0, points, points >= 4.0,
                        "hacim x${num(spike.ratio, 1)}, 1s ${pct(spike.change1hPct)}"
                    )
                }
                ctx.detailed -> comp(
                    "Hacim klimaksı", 5.0, 1.0, false, "hacim patlaması yok"
                )
                else -> comp("Hacim klimaksı", 5.0, null, null, "")
            }
        )

        // 14) Bollinger squeeze (3): late squeeze in an uptrend can blow off.
        out.add(squeezeComponent(ctx, forDip = false))

        // 15) Whale balance last 1h (6): whale selling into the top.
        out.add(whaleComponent(ctx, forDip = false))

        // 16) Real liquidation flow (6): long liquidations starting.
        out.add(liqComponent(liq, forDip = false))

        // 17) Order-book walls (4): ask wall above = supply.
        out.add(wallsComponent(ctx, forDip = false))

        // 18) Distance to 30d high (5): at/above resistance, extended.
        val high30 = ctx.high30
        out.add(
            if (high30 == null || high30 <= 0) {
                comp("30g direnç mesafesi", 5.0, null, null, "")
            } else {
                val distToHigh = (high30 / ctx.price - 1.0) * 100.0
                comp(
                    "30g direnç mesafesi", 5.0,
                    when {
                        distToHigh <= 2 -> 5.0
                        distToHigh <= 5 -> 4.0
                        distToHigh <= 10 -> 2.5
                        distToHigh <= 20 -> 1.0
                        else -> 0.0
                    },
                    distToHigh <= 5.0,
                    if (distToHigh <= 0) "30g zirvenin üstünde"
                    else "30g zirveye %${num(distToHigh)}"
                )
            }
        )

        // 19) Backtest follow-through (5): pump-short setup, blended with
        // wick setup when wick repeats are present. Keyword "pump" avoids
        // matching the wick setup, which also contains "short".
        out.add(backtestComponent(backtests, "pump", "avı", ctx.wick != null))

        // 20) Early slow-rise still running (4): steady rise is not
        // exhaustion yet = reverse signal.
        out.add(
            when {
                ctx.early != null -> comp(
                    "Erken yükseliş (ters)", 4.0, 0.0, false,
                    "erken yükseliş sürüyor (ters sinyal)"
                )
                ctx.detailed -> comp(
                    "Erken yükseliş (ters)", 4.0, 2.5, true,
                    "erken yükseliş deseni yok"
                )
                else -> comp("Erken yükseliş (ters)", 4.0, null, null, "")
            }
        )

        // 21) Market mood (3): greed favors top-shorts.
        out.add(moodComponent(scanner, forDip = false))

        // 22) Not sitting in a dip base (3): shorting into support is the
        // opposite trade.
        out.add(
            when {
                ctx.dip != null -> comp(
                    "Dip bazında değil", 3.0, 0.0, false,
                    "dip bazında, destekte short ters"
                )
                ctx.daily.size >= 40 -> comp(
                    "Dip bazında değil", 3.0, 2.0, true, "dip bazında değil"
                )
                else -> comp("Dip bazında değil", 3.0, null, null, "")
            }
        )

        return out
    }

    // ---------- shared components ----------

    private fun squeezeComponent(ctx: Ctx, forDip: Boolean): ScoreComponent {
        val maxPoints = if (forDip) 4.0 else 3.0
        val squeeze = ctx.squeeze
        return when {
            squeeze != null -> {
                val base = when {
                    squeeze.bandwidthPercentile <= 5 -> maxPoints
                    squeeze.bandwidthPercentile <= 10 -> maxPoints * 0.75
                    else -> maxPoints * 0.5
                }
                // For a dip, a downtrend squeeze can break down; for a
                // short, only an uptrend squeeze is blow-off fuel.
                val points = if (forDip) {
                    if (squeeze.trend == "aşağı") base * 0.5 else base
                } else {
                    when (squeeze.trend) {
                        "yukarı" -> base * 0.66
                        "yatay" -> base * 0.33
                        else -> base * 0.17
                    }
                }
                comp(
                    "Bollinger sıkışması", maxPoints, points, points >= maxPoints * 0.6,
                    "sıkışma yüzdelik %${num(squeeze.bandwidthPercentile)}, " +
                        "trend ${squeeze.trend}"
                )
            }
            // Squeeze scan covers detailed.take(60) in Repository.scan.
            ctx.detailedIndex != null && ctx.detailedIndex < 60 -> comp(
                "Bollinger sıkışması", maxPoints, maxPoints * 0.125, false,
                "sıkışma yok"
            )
            else -> comp("Bollinger sıkışması", maxPoints, null, null, "")
        }
    }

    private fun whaleComponent(ctx: Ctx, forDip: Boolean): ScoreComponent {
        val total = ctx.whaleBuyQuote + ctx.whaleSellQuote
        if (ctx.whaleCount == 0 || total <= 0) {
            return comp("Balina dengesi (1s)", 6.0, null, null, "")
        }
        val buyShare = ctx.whaleBuyQuote / total
        val share = if (forDip) buyShare else 1.0 - buyShare
        val points = when {
            share >= 0.65 -> 6.0
            share >= 0.55 -> 4.5
            share >= 0.45 -> 3.0
            share >= 0.35 -> 1.5
            else -> 0.0
        }
        return comp(
            "Balina dengesi (1s)", 6.0, points, share >= 0.55,
            "balina alım ${money(ctx.whaleBuyQuote)} / " +
                "satım ${money(ctx.whaleSellQuote)} (1s)"
        )
    }

    private fun liqComponent(
        liq: LiquidationFeed.Aggregate?,
        forDip: Boolean
    ): ScoreComponent {
        val label = "Likidasyon akışı (1s)"
        if (liq == null) return comp(label, 6.0, null, null, "")
        val total = liq.longQuote1h + liq.shortQuote1h
        // Zero prints usually means the feed is off, not "no liquidations".
        if (total <= 0) return comp(label, 6.0, null, null, "")
        val longShare = liq.longQuote1h / total
        val points = if (forDip) {
            // Long flush already happened = capitulation fuel spent.
            when {
                longShare >= 0.7 && liq.longQuote1h >= 50_000 -> 6.0
                longShare >= 0.6 -> 4.5
                longShare >= 0.5 -> 3.0
                longShare <= 0.3 -> 1.0
                else -> 2.0
            }
        } else {
            // Long liquidations starting = the unwind has begun. Mostly
            // short liquidations = squeeze still running, dangerous.
            when {
                longShare >= 0.65 && liq.longQuote1h >= 50_000 -> 6.0
                longShare >= 0.55 -> 4.5
                longShare >= 0.45 -> 3.0
                longShare <= 0.25 -> 0.5
                else -> 1.5
            }
        }
        val biggestText = liq.biggest?.let {
            ", en büyük ${money(it.quoteValue)}"
        } ?: ""
        val clusterText = liq.clusters.firstOrNull()?.let {
            ", küme ${money(it.second)}"
        } ?: ""
        return comp(
            label, 6.0, points,
            if (forDip) longShare >= 0.6 else longShare >= 0.55,
            "long lik. ${money(liq.longQuote1h)}, " +
                "short lik. ${money(liq.shortQuote1h)} (1s)$biggestText$clusterText"
        )
    }

    private fun wallsComponent(ctx: Ctx, forDip: Boolean): ScoreComponent {
        val label = "Emir defteri duvarları"
        val walls = ctx.walls ?: return comp(label, 4.0, null, null, "")
        val bid = walls.bidWallUsd
        val ask = walls.askWallUsd
        if (bid <= 0 && ask <= 0) return comp(label, 4.0, null, null, "")
        val favorable = if (forDip) bid else ask
        val adverse = if (forDip) ask else bid
        val points = when {
            favorable > adverse * 1.5 -> 4.0
            favorable > adverse -> 3.0
            adverse > favorable * 1.5 -> 0.5
            else -> 1.5
        }
        val bidDist = walls.bidDistancePct?.let { " (${pct(it)})" } ?: ""
        val askDist = walls.askDistancePct?.let { " (${pct(it)})" } ?: ""
        return comp(
            label, 4.0, points, favorable > adverse,
            "bid duvarı ${money(bid)}$bidDist, ask duvarı ${money(ask)}$askDist"
        )
    }

    private fun moodComponent(
        scanner: Repository.Scanner,
        forDip: Boolean
    ): ScoreComponent {
        val mood = scanner.mood
        val fg = mood?.fearGreed
            ?: return comp("Piyasa modu", 3.0, null, null, "")
        val points = if (forDip) {
            when {
                fg <= 25 -> 3.0
                fg <= 45 -> 2.0
                fg <= 60 -> 1.2
                else -> 0.3
            }
        } else {
            when {
                fg >= 75 -> 3.0
                fg >= 60 -> 2.0
                fg >= 45 -> 1.2
                else -> 0.3
            }
        }
        val labelText = mood.fearGreedLabel?.let { " ($it)" } ?: ""
        return comp(
            "Piyasa modu", 3.0, points,
            if (forDip) fg <= 45 else fg >= 60,
            "Korku/Açgözlülük: $fg$labelText"
        )
    }

    // ---------- entry / stop / target / position ----------

    private fun buildPick(scored: Scored, direction: PickDirection): TopPick {
        val ctx = scored.ctx
        val price = ctx.price
        return if (direction == PickDirection.DIP_LONG) {
            // Stop below the 14d base low, distance clamped to 3-12% so
            // the 10 USD risk position stays sane in both directions.
            val rawStop = ctx.baseLow14?.let { it * 0.98 } ?: price * 0.94
            val stopDistPct = ((price - rawStop) / price * 100.0)
                .coerceIn(3.0, 12.0)
            val stop = price * (1.0 - stopDistPct / 100.0)
            var entryLow = max(
                ctx.baseLow14?.let { it * 1.01 } ?: price * 0.97,
                price * 0.97
            )
            entryLow = max(entryLow, stop * 1.005)
            val entryHigh = max(price * 1.01, entryLow * 1.005)
            // Target +15%, or 30d resistance if nearer but still >= 1.2R.
            val target15 = price * 1.15
            val resistance = ctx.high30
            val target = if (resistance != null &&
                resistance > price * 1.03 &&
                resistance < target15 &&
                resistance - price >= 1.2 * (price - stop)
            ) resistance else target15
            val position = if (price > stop) 10.0 * price / (price - stop) else 0.0
            val trigger = when {
                ctx.sweepRecent7 == true && ctx.early != null ->
                    "Dip süpürme + erken yükseliş aktif; baz altı kapanış geçersiz"
                ctx.sweepRecent7 == true ->
                    "Dip süpürme görüldü, baz korunuyor; baz altı kapanış geçersiz"
                ctx.early != null ->
                    "Erken yükseliş deseni aktif, süpürme yok; baz altı kapanış geçersiz"
                ctx.range14dPct != null && ctx.range14dPct <= 25.0 ->
                    "Dar baz, süpürme henüz yok; süpürme veya baz üstü kırılım bekle"
                else ->
                    "Baz henüz dar değil; süpürme/baz oluşumu bekle"
            }
            TopPick(
                symbol = ctx.symbol,
                direction = direction,
                score = scored.score,
                price = price,
                change24hPct = ctx.change24hPct,
                entryLow = entryLow,
                entryHigh = entryHigh,
                stopPrice = stop,
                targetPrice = target,
                positionFor10UsdRisk = position,
                triggerText = trigger,
                components = scored.components,
                triggerActive = ctx.sweepRecent7 == true || ctx.early != null
            )
        } else {
            // Stop above the wick high / recent high, clamped to 3-12%.
            val recentHigh = ctx.daily.takeLast(3).maxOfOrNull { it.high }
            val rawStop = maxOf(
                ctx.wick?.let { it.wickHigh * 1.01 } ?: 0.0,
                recentHigh?.let { it * 1.005 } ?: 0.0,
                price * 1.05
            )
            val stopDistPct = ((rawStop - price) / price * 100.0)
                .coerceIn(3.0, 12.0)
            val stop = price * (1.0 + stopDistPct / 100.0)
            val entryLow = price * 0.99
            var entryHigh = min(price * 1.04, stop * 0.995)
            if (entryHigh <= entryLow) entryHigh = entryLow * 1.005
            // Target: hourly EMA25 mean-reversion if far enough below,
            // otherwise -15%.
            val ema25 = ctx.short?.ema25
            val target = if (ema25 != null && ema25 > 0 &&
                ema25 < price * 0.97 && ema25 > price * 0.70
            ) ema25 else price * 0.85
            val position = if (stop > price) 10.0 * price / (stop - price) else 0.0
            val trigger = when {
                ctx.short?.exhaustionTrigger == true ->
                    "Tükenme tetiği aktif: 1s kapanış EMA7 altında"
                ctx.short != null ->
                    "Tetik yok: 1s kapanış EMA7 altına inmeden erken"
                ctx.wick != null && ctx.wick.repeatCount >= 2 ->
                    "İğne tekrarı var; tetik için EMA7 altı 1s kapanış bekle"
                else ->
                    "Tetik yok: tükenme onayı (EMA7 altı 1s kapanış) bekle"
            }
            TopPick(
                symbol = ctx.symbol,
                direction = direction,
                score = scored.score,
                price = price,
                change24hPct = ctx.change24hPct,
                entryLow = entryLow,
                entryHigh = entryHigh,
                stopPrice = stop,
                targetPrice = target,
                positionFor10UsdRisk = position,
                triggerText = trigger,
                components = scored.components,
                triggerActive = ctx.short?.exhaustionTrigger == true
            )
        }
    }
}
