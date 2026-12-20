package com.onur.pumpdump

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Binance Futures public data only. No API key, no orders.
 * Tries www.binance.com first (works in regions where fapi is geo-blocked),
 * then fapi.binance.com. Source label is exposed for honest UI display.
 *
 * Performance: one shared OkHttp client (connection reuse + gzip), short
 * in-memory TTL caches for exchangeInfo/tickers/funding and parsed klines,
 * and all JSON parsing on Dispatchers.IO so the main thread never blocks.
 */
object BinanceApi {

    private val bases = listOf(
        "https://www.binance.com",
        "https://fapi.binance.com"
    )

    @Volatile
    var activeSource: String = "bağlanılmadı"
        private set

    private val http = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(16, 5, TimeUnit.MINUTES))
        .dispatcher(Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 16
        })
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    // ----- short TTL response cache (exchangeInfo is huge and was
    // fetched twice at startup; tickers/funding refresh often) -----
    private data class CachedBody(val atMs: Long, val body: String)

    private val bodyCache = ConcurrentHashMap<String, CachedBody>()

    private fun ttlFor(path: String): Long = when {
        path.startsWith("/fapi/v1/exchangeInfo") -> 10 * 60_000L
        path == "/fapi/v1/ticker/24hr" -> 15_000L
        path == "/fapi/v1/premiumIndex" -> 30_000L
        else -> 0L
    }

    private fun getBlocking(path: String): String {
        val ttl = ttlFor(path)
        if (ttl > 0) {
            bodyCache[path]?.let { cached ->
                if (System.currentTimeMillis() - cached.atMs < ttl) return cached.body
            }
        }
        var lastError: Exception? = null
        for (base in bases) {
            try {
                val request = Request.Builder()
                    .url(base + path)
                    .header("User-Agent", "PumpDumpAnaliz/1.4")
                    .build()
                http.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        val text = response.body?.string()
                            ?: throw IOException("Boş cevap ($base)")
                        activeSource = base.removePrefix("https://")
                        if (ttl > 0) {
                            bodyCache[path] = CachedBody(System.currentTimeMillis(), text)
                        }
                        return text
                    }
                    lastError = IOException("HTTP ${response.code} ($base)")
                }
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IOException("Binance verisine ulaşılamadı: ${lastError?.message}")
    }

    /** Network + caller-side parsing both stay on IO. */
    private suspend fun <T> io(block: () -> T): T = withContext(Dispatchers.IO) { block() }

    /** USDT perpetual symbols currently trading. */
    suspend fun perpetualSymbols(): Set<String> = io {
        val json = JSONObject(getBlocking("/fapi/v1/exchangeInfo"))
        val arr = json.getJSONArray("symbols")
        val result = mutableSetOf<String>()
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            if (s.optString("contractType") == "PERPETUAL" &&
                s.optString("quoteAsset") == "USDT" &&
                s.optString("status") == "TRADING"
            ) {
                result.add(s.getString("symbol"))
            }
        }
        result
    }

    suspend fun tickers(): Map<String, Ticker> = io {
        val arr = JSONArray(getBlocking("/fapi/v1/ticker/24hr"))
        val result = mutableMapOf<String, Ticker>()
        for (i in 0 until arr.length()) {
            val t = arr.getJSONObject(i)
            val symbol = t.getString("symbol")
            result[symbol] = Ticker(
                symbol = symbol,
                lastPrice = t.optString("lastPrice").toDoubleOrNull() ?: 0.0,
                change24hPct = t.optString("priceChangePercent").toDoubleOrNull() ?: 0.0,
                quoteVolume24h = t.optString("quoteVolume").toDoubleOrNull() ?: 0.0
            )
        }
        result
    }

    // ----- parsed-klines cache: repeat scans within the TTL skip both
    // the network and the JSON parse. Lists are shared, never mutated. -----
    private data class CachedKlines(val atMs: Long, val candles: List<Candle>)

    private val klineCache = ConcurrentHashMap<String, CachedKlines>()

    private fun klineTtlMs(interval: String): Long = when (interval) {
        "1m" -> 10_000L
        "5m" -> 20_000L
        "15m" -> 60_000L
        "1h", "4h" -> 120_000L
        "1d" -> 600_000L
        else -> 30_000L
    }

    suspend fun klines(symbol: String, interval: String, limit: Int): List<Candle> {
        val key = "$symbol|$interval|$limit"
        klineCache[key]?.let { cached ->
            if (System.currentTimeMillis() - cached.atMs < klineTtlMs(interval)) {
                return cached.candles
            }
        }
        val candles = io {
            val arr = JSONArray(
                getBlocking("/fapi/v1/klines?symbol=$symbol&interval=$interval&limit=$limit")
            )
            val result = ArrayList<Candle>(arr.length())
            for (i in 0 until arr.length()) {
                val k = arr.getJSONArray(i)
                result.add(
                    Candle(
                        openTime = k.getLong(0),
                        open = k.getString(1).toDouble(),
                        high = k.getString(2).toDouble(),
                        low = k.getString(3).toDouble(),
                        close = k.getString(4).toDouble(),
                        volume = k.getString(5).toDouble(),
                        quoteVolume = k.getString(7).toDouble()
                    )
                )
            }
            result
        }
        if (klineCache.size > 1500) klineCache.clear()
        klineCache[key] = CachedKlines(System.currentTimeMillis(), candles)
        return candles
    }

    /** Parallel kline fetch with limited concurrency; failures become empty lists. */
    suspend fun klinesBatch(
        symbols: List<String>,
        interval: String,
        limit: Int
    ): Map<String, List<Candle>> = coroutineScope {
        val semaphore = Semaphore(16)
        symbols.map { symbol ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    val candles = try {
                        klines(symbol, interval, limit)
                    } catch (e: Exception) {
                        emptyList()
                    }
                    symbol to candles
                }
            }
        }.awaitAll().toMap()
    }

    /** All USDT perpetual symbols with their exchangeInfo status (TRADING, SETTLING, ...). */
    suspend fun symbolStatuses(): Map<String, String> = io {
        val json = JSONObject(getBlocking("/fapi/v1/exchangeInfo"))
        val arr = json.getJSONArray("symbols")
        val result = mutableMapOf<String, String>()
        for (i in 0 until arr.length()) {
            val s = arr.getJSONObject(i)
            if (s.optString("contractType") == "PERPETUAL" &&
                s.optString("quoteAsset") == "USDT"
            ) {
                result[s.getString("symbol")] = s.optString("status")
            }
        }
        result
    }

    /** Recent aggregated trades, newest last. Empty list if unavailable. */
    suspend fun aggTrades(symbol: String, limit: Int = 500): List<WhaleTrade> = try {
        io {
            val arr = JSONArray(getBlocking("/fapi/v1/aggTrades?symbol=$symbol&limit=$limit"))
            val result = mutableListOf<WhaleTrade>()
            for (i in 0 until arr.length()) {
                val t = arr.getJSONObject(i)
                val price = t.optString("p").toDoubleOrNull() ?: continue
                val qty = t.optString("q").toDoubleOrNull() ?: continue
                // m=true means buyer is maker, so the taker sold.
                result.add(
                    WhaleTrade(
                        symbol = symbol,
                        price = price,
                        quoteValue = price * qty,
                        buy = !t.optBoolean("m"),
                        timeMs = t.optLong("T")
                    )
                )
            }
            result
        }
    } catch (e: Exception) {
        emptyList()
    }

    /** Funding rate percent for every symbol (premiumIndex without symbol). */
    suspend fun allFundingPct(): Map<String, Double> = try {
        io {
            val arr = JSONArray(getBlocking("/fapi/v1/premiumIndex"))
            val result = mutableMapOf<String, Double>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val rate = o.optString("lastFundingRate").toDoubleOrNull()
                if (rate != null) result[o.optString("symbol")] = rate * 100.0
            }
            result
        }
    } catch (e: Exception) {
        emptyMap()
    }

    private fun getUrlBlocking(url: String): String {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", "PumpDumpAnaliz/1.4")
            .build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP " + response.code)
            return response.body?.string() ?: throw IOException("Boş cevap")
        }
    }

    /**
     * Market mood from public sources: CoinGecko global (BTC dominance),
     * alternative.me Fear & Greed, BTC 24h from Binance ticker passed in.
     * Any failing source becomes null, labelled "veri yok" in UI.
     * Both sources are fetched in parallel.
     */
    suspend fun marketMood(btcChange24hPct: Double?): MarketMood = coroutineScope {
        val dominanceDeferred = async(Dispatchers.IO) {
            try {
                val json = JSONObject(getUrlBlocking("https://api.coingecko.com/api/v3/global"))
                json.getJSONObject("data")
                    .getJSONObject("market_cap_percentage")
                    .optDouble("btc").takeIf { it > 0 }
            } catch (e: Exception) {
                null
            }
        }
        val fearDeferred = async(Dispatchers.IO) {
            try {
                val json = JSONObject(getUrlBlocking("https://api.alternative.me/fng/?limit=1"))
                val first = json.getJSONArray("data").getJSONObject(0)
                first.optString("value").toIntOrNull() to
                    first.optString("value_classification")
            } catch (e: Exception) {
                null to null
            }
        }
        val (fearGreed, fearLabel) = fearDeferred.await()
        MarketMood(dominanceDeferred.await(), fearGreed, fearLabel, btcChange24hPct)
    }

    /** Order book snapshot: bids/asks as (price, quantity) pairs. */
    suspend fun depth(
        symbol: String,
        limit: Int = 100
    ): Pair<List<Pair<Double, Double>>, List<Pair<Double, Double>>> = try {
        io {
            val json = JSONObject(getBlocking("/fapi/v1/depth?symbol=$symbol&limit=$limit"))
            fun parse(key: String): List<Pair<Double, Double>> {
                val arr = json.optJSONArray(key) ?: return emptyList()
                return (0 until arr.length()).mapNotNull { i ->
                    val level = arr.getJSONArray(i)
                    val price = level.optString(0).toDoubleOrNull()
                    val qty = level.optString(1).toDoubleOrNull()
                    if (price != null && qty != null) price to qty else null
                }
            }
            parse("bids") to parse("asks")
        }
    } catch (e: Exception) {
        emptyList<Pair<Double, Double>>() to emptyList()
    }

    /** Funding rate in percent, null if unavailable. */
    suspend fun fundingPct(symbol: String): Double? = try {
        io {
            val json = JSONObject(getBlocking("/fapi/v1/premiumIndex?symbol=$symbol"))
            json.optString("lastFundingRate").toDoubleOrNull()?.times(100.0)
        }
    } catch (e: Exception) {
        null
    }

    /** Open interest change over ~24h in percent, null if unavailable. */
    suspend fun oiChange24hPct(symbol: String): Double? = try {
        io {
            val arr = JSONArray(
                getBlocking("/futures/data/openInterestHist?symbol=$symbol&period=1h&limit=25")
            )
            if (arr.length() < 2) {
                null
            } else {
                val first = arr.getJSONObject(0).optString("sumOpenInterestValue").toDoubleOrNull()
                val last = arr.getJSONObject(arr.length() - 1)
                    .optString("sumOpenInterestValue").toDoubleOrNull()
                if (first != null && last != null && first > 0) (last / first - 1.0) * 100.0 else null
            }
        }
    } catch (e: Exception) {
        null
    }

    /** Global long/short account ratio, null if unavailable. */
    suspend fun longShortRatio(symbol: String): Double? = try {
        io {
            val arr = JSONArray(
                getBlocking("/futures/data/globalLongShortAccountRatio?symbol=$symbol&period=1h&limit=1")
            )
            if (arr.length() == 0) null
            else arr.getJSONObject(0).optString("longShortRatio").toDoubleOrNull()
        }
    } catch (e: Exception) {
        null
    }
}
