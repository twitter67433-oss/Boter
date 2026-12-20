package com.onur.pumpdump

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext

object Repository {

    val defaultWatchlistNames = listOf("EVAA", "BLESS", "FIGHT", "SKYAI", "USELESS", "ALLO", "INIT")

    data class Universe(
        val stats: List<CoinStats>,
        val crashed: List<CrashedCoin>,
        val watchlistSymbols: List<String>,
        val missingWatchlist: List<String>,
        val scannedCount: Int,
        val loadedAtMs: Long,
        /** All USDT perpetual symbols, for watchlist validation. */
        val allSymbols: Set<String> = emptySet(),
        /** True while batches are still loading (progressive results). */
        val partial: Boolean = false,
        /** exchangeInfo status per symbol (TRADING, SETTLING, ...). */
        val allStatuses: Map<String, String> = emptyMap()
    )

    data class Scanner(
        val early: List<EarlyCandidate>,
        val shorts: List<ShortCandidate>,
        val dips: List<DipCandidate>,
        val wicks: List<WickCandidate>,
        /** All coins prefiltered via 24h ticker. */
        val scannedCount: Int,
        val loadedAtMs: Long,
        /** Coins that got hourly/15m detail fetch. */
        val detailedCount: Int = scannedCount,
        /** Large aggTrades last hour for watchlist/candidates. */
        val whales: List<WhaleTrade> = emptyList(),
        val fundingExtremes: List<FundingExtreme> = emptyList(),
        val volumeSpikes: List<VolumeSpike> = emptyList(),
        val mood: MarketMood? = null,
        val squeezes: List<SqueezeCandidate> = emptyList(),
        val depthWalls: List<DepthWalls> = emptyList(),
        val lsExtremes: List<LsExtreme> = emptyList(),
        /** Symbols that got hourly detail fetch, in scan order. Lets the
         * confluence engine tell "pattern absent" from "not scanned". */
        val detailedSymbols: List<String> = emptyList()
    )

    /** Resolve watchlist names to real USDT perpetual symbols (handles 1000-prefix variants). */
    fun resolveWatchlist(
        names: List<String>,
        perpetuals: Set<String>
    ): Pair<List<String>, List<String>> {
        val found = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for (name in names) {
            val upper = name.uppercase()
            val direct = upper + "USDT"
            val prefixed = "1000" + upper + "USDT"
            when {
                direct in perpetuals -> found.add(direct)
                prefixed in perpetuals -> found.add(prefixed)
                else -> missing.add(upper)
            }
        }
        return found to missing
    }

    /**
     * ALL USDT perpetuals (~514), 365 daily candles each, fetched in batches.
     * [onProgress] receives partial universes so the UI never sits blank.
     * Newly listed coins keep whatever history exists (labelled via historyDays).
     */
    suspend fun loadUniverse(
        settings: AppSettings,
        onProgress: ((Universe, Int, Int) -> Unit)? = null
    ): Universe = withContext(Dispatchers.Default) { coroutineScope {
        val perpetualsDeferred = async { BinanceApi.perpetualSymbols() }
        val tickersDeferred = async { BinanceApi.tickers() }
        val statusesDeferred = async {
            runCatching { BinanceApi.symbolStatuses() }.getOrDefault(emptyMap())
        }
        val perpetuals = perpetualsDeferred.await()
        val tickers = tickersDeferred.await()
        val statuses = statusesDeferred.await()

        val (watchSymbols, missing) = resolveWatchlist(settings.watchlistNames, perpetuals)

        // Watchlist first, then everything else by 24h volume: partial results
        // are useful from the first batch.
        val byVolume = perpetuals
            .sortedByDescending { tickers[it]?.quoteVolume24h ?: 0.0 }
        val ordered = (watchSymbols + byVolume).distinct()

        val stats = mutableListOf<CoinStats>()
        // Crashed list is built incrementally per batch instead of
        // rescanning every loaded coin after each batch.
        val crashed = mutableListOf<CrashedCoin>()
        val batchSize = 64
        var done = 0
        for (batch in ordered.chunked(batchSize)) {
            val dailyMap = BinanceApi.klinesBatch(batch, "1d", 365)
            // Pump/dump stats for the batch in parallel on Default.
            val batchStats = batch.map { symbol ->
                async(Dispatchers.Default) {
                    val daily = dailyMap[symbol].orEmpty()
                    if (daily.size >= 14) {
                        Analysis.coinStats(
                            symbol, tickers[symbol], daily, settings.pumpThresholdPct
                        )
                    } else null
                }
            }.mapNotNull { it.await() }
            stats.addAll(batchStats)
            crashed.addAll(
                batchStats.mapNotNull { Analysis.crashed(it.symbol, it.daily) }
            )
            done += batch.size
            val partial = buildUniverse(
                stats, crashed, watchSymbols, missing, ordered.size,
                perpetuals, statuses, partial = done < ordered.size
            )
            // Progress callback touches Compose state: hand it to Main.
            if (onProgress != null) {
                withContext(Dispatchers.Main) {
                    onProgress.invoke(partial, done, ordered.size)
                }
            }
        }
        buildUniverse(
            stats, crashed, watchSymbols, missing, ordered.size,
            perpetuals, statuses, partial = false
        )
    } }

    private fun buildUniverse(
        stats: List<CoinStats>,
        crashed: List<CrashedCoin>,
        watchSymbols: List<String>,
        missing: List<String>,
        scanned: Int,
        perpetuals: Set<String>,
        statuses: Map<String, String>,
        partial: Boolean
    ): Universe {
        return Universe(
            stats = stats.toList(),
            crashed = crashed.sortedBy { it.dropPct },
            watchlistSymbols = watchSymbols,
            missingWatchlist = missing,
            scannedCount = scanned,
            loadedAtMs = System.currentTimeMillis(),
            allSymbols = perpetuals,
            partial = partial,
            allStatuses = statuses
        )
    }

    /** Recompute pump stats with a new threshold from in-memory daily data (no network). */
    fun recomputeStats(universe: Universe, settings: AppSettings): Universe {
        val stats = universe.stats.map { coin ->
            if (coin.daily.size >= 14) {
                Analysis.coinStats(coin.symbol, coin.ticker, coin.daily, settings.pumpThresholdPct)
            } else coin
        }
        return universe.copy(stats = stats)
    }

    /** Re-resolve watchlist after an edit, using already-loaded symbols/stats. */
    fun withWatchlist(universe: Universe, settings: AppSettings): Universe {
        val (found, missing) = resolveWatchlist(settings.watchlistNames, universe.allSymbols)
        return universe.copy(watchlistSymbols = found, missingWatchlist = missing)
    }

    /**
     * Scanner over ALL coins: 24h ticker prefilter first, hourly/15m detail
     * only for candidates + watchlist, so it stays fast.
     */
    suspend fun loadScanner(universe: Universe, settings: AppSettings): Scanner {
        val tickers = universe.stats.mapNotNull { coin ->
            coin.ticker?.let { coin.symbol to it }
        }.toMap()
        return scan(tickers, universe.watchlistSymbols, settings, universe.stats)
    }

    /** Lightweight scan for background alerts (no full universe needed). */
    suspend fun loadAlertScan(settings: AppSettings): Scanner = coroutineScope {
        val perpetualsDeferred = async { BinanceApi.perpetualSymbols() }
        val tickersDeferred = async { BinanceApi.tickers() }
        val perpetuals = perpetualsDeferred.await()
        val allTickers = tickersDeferred.await()
        val tickers = allTickers.filterKeys { it in perpetuals }
        val (watchSymbols, _) = resolveWatchlist(settings.watchlistNames, perpetuals)
        scan(tickers, watchSymbols, settings, dipStats = emptyList())
    }

    private suspend fun scan(
        tickers: Map<String, Ticker>,
        watchSymbols: List<String>,
        settings: AppSettings,
        dipStats: List<CoinStats>
    ): Scanner = withContext(Dispatchers.Default) { coroutineScope {
        val all = tickers.values.toList()
        // Prefilter candidates from the 24h ticker across every coin.
        // Detail fetches stay capped so a scan finishes in seconds;
        // scanned/detailed counts are labelled in the UI.
        val earlyPool = all.filter { it.change24hPct >= settings.earlyMinChange8hPct * 0.5 }
            .sortedByDescending { it.change24hPct }.take(50).map { it.symbol }
        val shortPool = all.filter { it.change24hPct >= 35.0 }.map { it.symbol }
        val moverPool = all.sortedByDescending { kotlin.math.abs(it.change24hPct) }
            .take(30).map { it.symbol }
        val volumePool = all.sortedByDescending { it.quoteVolume24h }
            .take(30).map { it.symbol }
        val detailed = (watchSymbols + earlyPool + shortPool + moverPool + volumePool)
            .distinct().take(120)
        // Wick hunt on watchlist + biggest movers (15m, 3 days = 288 candles).
        val wickSymbols = (watchSymbols + moverPool).distinct().take(30)
        // Volatility squeeze on 4h for a prefiltered subset (cap 40).
        val squeezeSymbols = detailed.take(40)

        // Independent fetches run in parallel instead of one after another.
        val hourlyDeferred = async { BinanceApi.klinesBatch(detailed, "1h", 48) }
        val m15Deferred = async { BinanceApi.klinesBatch(wickSymbols, "15m", 288) }
        val h4Deferred = async { BinanceApi.klinesBatch(squeezeSymbols, "4h", 120) }
        val fundingDeferred = async { BinanceApi.allFundingPct() }
        val moodDeferred = async {
            BinanceApi.marketMood(tickers["BTCUSDT"]?.change24hPct)
        }
        val hourlyMap = hourlyDeferred.await()

        val early = detailed.mapNotNull { symbol ->
            Analysis.earlyCandidate(
                symbol, hourlyMap[symbol].orEmpty(), settings.earlyMinChange8hPct
            )
        }.sortedByDescending { it.score }

        val shorts = shortPool.map { symbol ->
            async {
                val ticker = tickers[symbol] ?: return@async null
                val fundingDeferred2 = async { BinanceApi.fundingPct(symbol) }
                val oiDeferred = async { BinanceApi.oiChange24hPct(symbol) }
                Analysis.shortCandidate(
                    symbol, ticker, hourlyMap[symbol].orEmpty(),
                    fundingDeferred2.await(), oiDeferred.await()
                )
            }
        }.mapNotNull { it.await() }.sortedByDescending { it.score }

        val dips = dipStats.mapNotNull { Analysis.dipCandidate(it.symbol, it.daily) }
            .sortedByDescending { it.score }

        val m15Map = m15Deferred.await()
        val wicks = wickSymbols.mapNotNull { symbol ->
            Analysis.wickCandidate(symbol, m15Map[symbol].orEmpty())
        }.sortedByDescending { it.repeatCount }

        // Funding extremes across ALL coins (one premiumIndex call).
        val fundingAll = fundingDeferred.await()
        val fundingSorted = fundingAll.entries
            .filter { it.key in tickers }
            .sortedByDescending { it.value }
        val fundingExtremes = (fundingSorted.take(8) + fundingSorted.takeLast(8))
            .distinctBy { it.key }
            .map { (symbol, funding) ->
                FundingExtreme(symbol, funding, tickers[symbol]?.change24hPct ?: 0.0)
            }

        // Volume explosion: last 1h quote volume vs prior 23h hourly average,
        // computed on the detailed set (prefiltered from all coins).
        val volumeSpikes = detailed.mapNotNull { symbol ->
            val hourly = hourlyMap[symbol].orEmpty()
            if (hourly.size < 24) return@mapNotNull null
            val lastHour = hourly.last()
            val priorAvg = hourly.dropLast(1).takeLast(23)
                .map { it.quoteVolume }.average()
            if (priorAvg <= 0) return@mapNotNull null
            val ratio = lastHour.quoteVolume / priorAvg
            if (ratio < 3.0) return@mapNotNull null
            val change1h = if (lastHour.open > 0) {
                (lastHour.close / lastHour.open - 1.0) * 100.0
            } else 0.0
            VolumeSpike(symbol, lastHour.close, ratio, change1h)
        }.sortedByDescending { it.ratio }

        val mood = moodDeferred.await()

        val h4Map = h4Deferred.await()
        val squeezes = squeezeSymbols.mapNotNull { symbol ->
            Analysis.squeezeCandidate(symbol, h4Map[symbol].orEmpty())
        }.sortedBy { it.bandwidthPercentile }

        // Order book walls for watchlist + strongest candidates (cap 8).
        val depthSymbols = (watchSymbols + early.map { it.symbol } +
            shorts.map { it.symbol }).distinct().take(8)
        val walls = depthSymbols.map { symbol ->
            async {
                val price = tickers[symbol]?.lastPrice ?: return@async null
                val (bids, asks) = BinanceApi.depth(symbol, 100)
                Analysis.depthWalls(symbol, price, bids, asks)
            }
        }.mapNotNull { it.await() }

        // Long/short account ratio extremes on a prefiltered subset (cap 24).
        val lsSymbols = (watchSymbols + moverPool + volumePool).distinct().take(24)
        val lsValues = coroutineScope {
            lsSymbols.map { symbol ->
                async { symbol to BinanceApi.longShortRatio(symbol) }
            }.map { it.await() }
        }.mapNotNull { (symbol, ratio) ->
            ratio?.let {
                LsExtreme(symbol, it, tickers[symbol]?.change24hPct ?: 0.0)
            }
        }.sortedByDescending { it.ratio }
        val lsExtremes = (lsValues.take(6) + lsValues.takeLast(6)).distinctBy { it.symbol }

        // Whale aggTrades for watchlist + strongest candidates (cap 10 coins).
        val whaleSymbols = (watchSymbols + early.map { it.symbol } +
            shorts.map { it.symbol }).distinct().take(10)
        val whales = whaleSymbols.map { symbol ->
            async {
                val trades = BinanceApi.aggTrades(symbol, 500)
                Analysis.whaleTrades(trades, tickers[symbol]?.quoteVolume24h ?: 0.0)
            }
        }.flatMap { it.await() }.sortedByDescending { it.timeMs }.take(60)

        Scanner(
            early = early,
            shorts = shorts,
            dips = dips,
            wicks = wicks,
            scannedCount = tickers.size,
            loadedAtMs = System.currentTimeMillis(),
            detailedCount = detailed.size,
            whales = whales,
            fundingExtremes = fundingExtremes,
            volumeSpikes = volumeSpikes,
            mood = mood,
            squeezes = squeezes,
            depthWalls = walls,
            lsExtremes = lsExtremes,
            detailedSymbols = detailed
        )
    } }

    /**
     * Confluence top picks from the loaded universe + scanner: backtest
     * follow-through on Dispatchers.Default, real liquidation aggregates
     * for candidate symbols, then [Confluence.compute]. Score is a
     * confidence score, never a guarantee; empty lists below threshold
     * mean "şu an güçlü aday yok, bekle".
     */
    suspend fun loadTopPicks(universe: Universe, scanner: Scanner): TopPicks {
        val candidateSymbols = (
            scanner.shorts.map { it.symbol } + scanner.dips.map { it.symbol } +
                scanner.early.map { it.symbol } + scanner.wicks.map { it.symbol } +
                scanner.volumeSpikes.map { it.symbol } +
                scanner.fundingExtremes.map { it.symbol } +
                scanner.lsExtremes.map { it.symbol } +
                scanner.squeezes.map { it.symbol } +
                scanner.depthWalls.map { it.symbol } +
                scanner.whales.map { it.symbol } +
                universe.crashed.map { it.symbol }
            ).distinct()
        return withContext(Dispatchers.Default) {
            val liqAggregates = LiquidationFeed.aggregates(candidateSymbols.toSet())
            val backtests = backtestCached(universe)
            Confluence.compute(
                stats = universe.stats,
                crashed = universe.crashed,
                scanner = scanner,
                backtests = backtests,
                liqAggregates = liqAggregates
            )
        }
    }

    // Backtest follow-through depends only on the loaded daily data;
    // reuse it while the same universe snapshot is rescored (e.g. every
    // 3-minute scanner refresh) instead of recomputing over all coins.
    @Volatile private var backtestCacheKey: Long = -1L
    @Volatile private var backtestCache: List<BacktestResult> = emptyList()

    private fun backtestCached(universe: Universe): List<BacktestResult> {
        val key = universe.loadedAtMs * 1_000_003L + universe.stats.size
        if (key == backtestCacheKey) return backtestCache
        val result = Analysis.backtestAll(universe.stats)
        backtestCache = result
        backtestCacheKey = key
        return result
    }

    /**
     * Top picks for the background alert worker: daily 365 klines for the
     * union of scanner candidate symbols (cap 48), no backtest/liquidation
     * data (those components become "veri yok" and are normalized out).
     * Same [Confluence.MIN_SCORE] threshold as the UI path.
     */
    suspend fun loadAlertTopPicks(settings: AppSettings, scanner: Scanner): TopPicks {
        val candidateSymbols = (
            scanner.shorts.map { it.symbol } + scanner.dips.map { it.symbol } +
                scanner.early.map { it.symbol } + scanner.wicks.map { it.symbol } +
                scanner.volumeSpikes.map { it.symbol } +
                scanner.fundingExtremes.map { it.symbol } +
                scanner.lsExtremes.map { it.symbol } +
                scanner.squeezes.map { it.symbol } +
                scanner.depthWalls.map { it.symbol } +
                scanner.whales.map { it.symbol }
            ).distinct().take(48)
        if (candidateSymbols.isEmpty()) {
            return Confluence.compute(emptyList(), emptyList(), scanner)
        }
        val tickers = runCatching { BinanceApi.tickers() }.getOrDefault(emptyMap())
        val dailyMap = BinanceApi.klinesBatch(candidateSymbols, "1d", 365)
        val stats = candidateSymbols.mapNotNull { symbol ->
            val daily = dailyMap[symbol].orEmpty()
            if (daily.size < 14) null else Analysis.coinStats(
                symbol, tickers[symbol], daily, settings.pumpThresholdPct
            )
        }
        val crashed = stats.mapNotNull { Analysis.crashed(it.symbol, it.daily) }
        return withContext(Dispatchers.Default) {
            Confluence.compute(stats, crashed, scanner)
        }
    }

    // ----- scalp (5m direction, 1m entry) -----

    private var scalpCache: ScalpResult? = null
    private var scalpCacheAtMs: Long = 0L
    private var scalpCacheKey: String = ""

    /** Watchlist + scanner candidates + biggest movers, capped at 40. */
    fun scalpSymbols(
        watchSymbols: List<String>,
        scanner: Scanner?,
        universe: Universe?
    ): List<String> {
        val pool = LinkedHashSet<String>()
        pool.addAll(watchSymbols)
        scanner?.let { s ->
            s.early.forEach { pool.add(it.symbol) }
            s.shorts.forEach { pool.add(it.symbol) }
            s.dips.forEach { pool.add(it.symbol) }
            s.wicks.forEach { pool.add(it.symbol) }
            s.volumeSpikes.forEach { pool.add(it.symbol) }
            s.fundingExtremes.forEach { pool.add(it.symbol) }
            s.lsExtremes.forEach { pool.add(it.symbol) }
            s.squeezes.forEach { pool.add(it.symbol) }
        }
        universe?.stats
            ?.sortedByDescending { kotlin.math.abs(it.ticker?.change24hPct ?: 0.0) }
            ?.forEach { pool.add(it.symbol) }
        return pool.take(40)
    }

    /**
     * Scalp scan: 5m + 1m klines for up to 40 symbols (parallel batches
     * via [BinanceApi.klinesBatch]). Result cached 30s per symbol set so
     * the tab's 30s auto-refresh never double-fetches.
     */
    suspend fun loadScalp(
        symbols: List<String>,
        confluenceScores: Map<String, Int> = emptyMap(),
        force: Boolean = false
    ): ScalpResult {
        val key = symbols.joinToString(",")
        val now = System.currentTimeMillis()
        val cached = scalpCache
        if (!force && cached != null && key == scalpCacheKey &&
            now - scalpCacheAtMs < 30_000L
        ) {
            return cached
        }
        val (m5Map, m1Map) = coroutineScope {
            val m5 = async { BinanceApi.klinesBatch(symbols, "5m", 60) }
            val m1 = async { BinanceApi.klinesBatch(symbols, "1m", 60) }
            m5.await() to m1.await()
        }
        val result = withContext(Dispatchers.Default) {
            Scalp.evaluateAll(symbols, m5Map, m1Map, confluenceScores)
        }
        scalpCache = result
        scalpCacheAtMs = System.currentTimeMillis()
        scalpCacheKey = key
        return result
    }

    suspend fun loadProPanel(symbol: String, daily: List<Candle>): ProPanel = coroutineScope {
        val m15 = async { runCatching { BinanceApi.klines(symbol, "15m", 120) }.getOrDefault(emptyList()) }
        val h1 = async { runCatching { BinanceApi.klines(symbol, "1h", 120) }.getOrDefault(emptyList()) }
        val h4 = async { runCatching { BinanceApi.klines(symbol, "4h", 120) }.getOrDefault(emptyList()) }
        val funding = async { BinanceApi.fundingPct(symbol) }
        val oi = async { BinanceApi.oiChange24hPct(symbol) }
        val ls = async { BinanceApi.longShortRatio(symbol) }
        val agg = async { BinanceApi.aggTrades(symbol, 500) }

        val timeframes = listOf(
            "15dk" to m15.await(),
            "1s" to h1.await(),
            "4s" to h4.await(),
            "1g" to daily
        ).filter { it.second.size >= 30 }
            .map { (label, candles) -> Analysis.tfSummary(label, candles) }

        val price = daily.lastOrNull()?.close ?: 0.0
        val fundingValue = funding.await()
        val oiValue = oi.await()
        val hourly = h1.await()
        val whaleList = Analysis.whaleTrades(agg.await(), 0.0)
        ProPanel(
            symbol = symbol,
            price = price,
            timeframes = timeframes,
            fundingPct = fundingValue,
            oiChange24hPct = oiValue,
            longShortRatio = ls.await(),
            high1y = daily.maxOfOrNull { it.high },
            low1y = daily.minOfOrNull { it.low },
            liqZones = Analysis.liquidationZones(
                daily, hourly, price, fundingValue, oiValue
            ),
            whales = whaleList.take(15),
            whaleBuyQuote1h = whaleList.filter { it.buy }.sumOf { it.quoteValue },
            whaleSellQuote1h = whaleList.filter { !it.buy }.sumOf { it.quoteValue }
        )
    }
}
