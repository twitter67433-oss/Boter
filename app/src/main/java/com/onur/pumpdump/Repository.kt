package com.onur.pumpdump

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

object Repository {

    val watchlistNames = listOf("EVAA", "BLESS", "FIGHT", "SKYAI", "USELESS", "ALLO", "INIT")

    data class Universe(
        val stats: List<CoinStats>,
        val crashed: List<CrashedCoin>,
        val watchlistSymbols: List<String>,
        val missingWatchlist: List<String>,
        val scannedCount: Int,
        val loadedAtMs: Long
    )

    data class Scanner(
        val early: List<EarlyCandidate>,
        val shorts: List<ShortCandidate>,
        val dips: List<DipCandidate>,
        val wicks: List<WickCandidate>,
        val scannedCount: Int,
        val loadedAtMs: Long
    )

    /** Resolve watchlist names to real USDT perpetual symbols (handles 1000-prefix variants). */
    fun resolveWatchlist(perpetuals: Set<String>): Pair<List<String>, List<String>> {
        val found = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for (name in watchlistNames) {
            val direct = name + "USDT"
            val prefixed = "1000" + name + "USDT"
            when {
                direct in perpetuals -> found.add(direct)
                prefixed in perpetuals -> found.add(prefixed)
                else -> missing.add(name)
            }
        }
        return found to missing
    }

    suspend fun loadUniverse(): Universe = coroutineScope {
        val perpetualsDeferred = async { BinanceApi.perpetualSymbols() }
        val tickersDeferred = async { BinanceApi.tickers() }
        val perpetuals = perpetualsDeferred.await()
        val tickers = tickersDeferred.await()

        val (watchSymbols, missing) = resolveWatchlist(perpetuals)

        val topByVolume = tickers.values
            .filter { it.symbol in perpetuals }
            .sortedByDescending { it.quoteVolume24h }
            .take(100)
            .map { it.symbol }

        val universe = (topByVolume + watchSymbols).distinct()
        val dailyMap = BinanceApi.klinesBatch(universe, "1d", 365)

        val stats = universe.mapNotNull { symbol ->
            val daily = dailyMap[symbol].orEmpty()
            if (daily.size < 30) null
            else Analysis.coinStats(symbol, tickers[symbol], daily)
        }
        val crashed = stats.mapNotNull { Analysis.crashed(it.symbol, it.daily) }
            .sortedBy { it.dropPct }

        Universe(
            stats = stats,
            crashed = crashed,
            watchlistSymbols = watchSymbols,
            missingWatchlist = missing,
            scannedCount = universe.size,
            loadedAtMs = System.currentTimeMillis()
        )
    }

    suspend fun loadScanner(universe: Universe): Scanner = coroutineScope {
        // Scanner universe: top 60 by volume from loaded stats + watchlist.
        val byVolume = universe.stats
            .sortedByDescending { it.ticker?.quoteVolume24h ?: 0.0 }
            .take(60)
            .map { it.symbol }
        val symbols = (byVolume + universe.watchlistSymbols).distinct()
        val tickerBySymbol = universe.stats.associate { it.symbol to it.ticker }

        val hourlyMap = BinanceApi.klinesBatch(symbols, "1h", 48)

        val early = symbols.mapNotNull { symbol ->
            Analysis.earlyCandidate(symbol, hourlyMap[symbol].orEmpty())
        }.sortedByDescending { it.score }

        // Short candidates need funding + OI; only fetch for pre-filtered symbols.
        val shortPreFilter = symbols.filter { symbol ->
            val t = tickerBySymbol[symbol]
            t != null && t.change24hPct >= 35.0
        }
        val shorts = shortPreFilter.mapNotNull { symbol ->
            val ticker = tickerBySymbol[symbol] ?: return@mapNotNull null
            val funding = BinanceApi.fundingPct(symbol)
            val oi = BinanceApi.oiChange24hPct(symbol)
            Analysis.shortCandidate(symbol, ticker, hourlyMap[symbol].orEmpty(), funding, oi)
        }.sortedByDescending { it.score }

        val dips = universe.stats.mapNotNull { Analysis.dipCandidate(it.symbol, it.daily) }
            .sortedByDescending { it.score }

        // Wick hunt on watchlist + biggest 24h movers (15m, 3 days = 288 candles).
        val movers = universe.stats
            .sortedByDescending { kotlin.math.abs(it.ticker?.change24hPct ?: 0.0) }
            .take(30)
            .map { it.symbol }
        val wickSymbols = (universe.watchlistSymbols + movers).distinct()
        val m15Map = BinanceApi.klinesBatch(wickSymbols, "15m", 288)
        val wicks = wickSymbols.mapNotNull { symbol ->
            Analysis.wickCandidate(symbol, m15Map[symbol].orEmpty())
        }.sortedByDescending { it.repeatCount }

        Scanner(
            early = early,
            shorts = shorts,
            dips = dips,
            wicks = wicks,
            scannedCount = symbols.size,
            loadedAtMs = System.currentTimeMillis()
        )
    }

    suspend fun loadProPanel(symbol: String, daily: List<Candle>): ProPanel = coroutineScope {
        val m15 = async { runCatching { BinanceApi.klines(symbol, "15m", 120) }.getOrDefault(emptyList()) }
        val h1 = async { runCatching { BinanceApi.klines(symbol, "1h", 120) }.getOrDefault(emptyList()) }
        val h4 = async { runCatching { BinanceApi.klines(symbol, "4h", 120) }.getOrDefault(emptyList()) }
        val funding = async { BinanceApi.fundingPct(symbol) }
        val oi = async { BinanceApi.oiChange24hPct(symbol) }
        val ls = async { BinanceApi.longShortRatio(symbol) }

        val timeframes = listOf(
            "15dk" to m15.await(),
            "1s" to h1.await(),
            "4s" to h4.await(),
            "1g" to daily
        ).filter { it.second.size >= 30 }
            .map { (label, candles) -> Analysis.tfSummary(label, candles) }

        ProPanel(
            symbol = symbol,
            price = daily.lastOrNull()?.close ?: 0.0,
            timeframes = timeframes,
            fundingPct = funding.await(),
            oiChange24hPct = oi.await(),
            longShortRatio = ls.await(),
            high1y = daily.maxOfOrNull { it.high },
            low1y = daily.minOfOrNull { it.low }
        )
    }
}
