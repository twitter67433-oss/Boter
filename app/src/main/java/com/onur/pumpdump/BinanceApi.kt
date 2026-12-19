package com.onur.pumpdump

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/**
 * Binance Futures public data only. No API key, no orders.
 * Tries www.binance.com first (works in regions where fapi is geo-blocked),
 * then fapi.binance.com. Source label is exposed for honest UI display.
 */
object BinanceApi {

    private val bases = listOf(
        "https://www.binance.com",
        "https://fapi.binance.com"
    )

    @Volatile
    var activeSource: String = "bağlanılmadı"
        private set

    private fun getBlocking(path: String): String {
        var lastError: Exception? = null
        for (base in bases) {
            try {
                val conn = URL(base + path).openConnection() as HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                conn.setRequestProperty("User-Agent", "PumpDumpAnaliz/1.0")
                val code = conn.responseCode
                if (code == 200) {
                    val text = conn.inputStream.bufferedReader().use { it.readText() }
                    activeSource = base.removePrefix("https://")
                    return text
                }
                lastError = IOException("HTTP $code ($base)")
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw IOException("Binance verisine ulaşılamadı: ${lastError?.message}")
    }

    private suspend fun get(path: String): String =
        withContext(Dispatchers.IO) { getBlocking(path) }

    /** USDT perpetual symbols currently trading. */
    suspend fun perpetualSymbols(): Set<String> {
        val json = JSONObject(get("/fapi/v1/exchangeInfo"))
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
        return result
    }

    suspend fun tickers(): Map<String, Ticker> {
        val arr = JSONArray(get("/fapi/v1/ticker/24hr"))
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
        return result
    }

    suspend fun klines(symbol: String, interval: String, limit: Int): List<Candle> {
        val arr = JSONArray(get("/fapi/v1/klines?symbol=$symbol&interval=$interval&limit=$limit"))
        val result = mutableListOf<Candle>()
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
        return result
    }

    /** Parallel kline fetch with limited concurrency; failures become empty lists. */
    suspend fun klinesBatch(
        symbols: List<String>,
        interval: String,
        limit: Int
    ): Map<String, List<Candle>> = coroutineScope {
        val semaphore = Semaphore(8)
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
    suspend fun symbolStatuses(): Map<String, String> {
        val json = JSONObject(get("/fapi/v1/exchangeInfo"))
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
        return result
    }

    /** Recent aggregated trades, newest last. Empty list if unavailable. */
    suspend fun aggTrades(symbol: String, limit: Int = 500): List<WhaleTrade> = try {
        val arr = JSONArray(get("/fapi/v1/aggTrades?symbol=$symbol&limit=$limit"))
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
    } catch (e: Exception) {
        emptyList()
    }

    /** Funding rate percent for every symbol (premiumIndex without symbol). */
    suspend fun allFundingPct(): Map<String, Double> = try {
        val arr = JSONArray(get("/fapi/v1/premiumIndex"))
        val result = mutableMapOf<String, Double>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val rate = o.optString("lastFundingRate").toDoubleOrNull()
            if (rate != null) result[o.optString("symbol")] = rate * 100.0
        }
        result
    } catch (e: Exception) {
        emptyMap()
    }

    private fun getUrlBlocking(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 10_000
        conn.readTimeout = 15_000
        conn.setRequestProperty("User-Agent", "PumpDumpAnaliz/1.1")
        if (conn.responseCode != 200) throw IOException("HTTP " + conn.responseCode)
        return conn.inputStream.bufferedReader().use { it.readText() }
    }

    /**
     * Market mood from public sources: CoinGecko global (BTC dominance),
     * alternative.me Fear & Greed, BTC 24h from Binance ticker passed in.
     * Any failing source becomes null, labelled "veri yok" in UI.
     */
    suspend fun marketMood(btcChange24hPct: Double?): MarketMood =
        withContext(Dispatchers.IO) {
            var dominance: Double? = null
            var fearGreed: Int? = null
            var fearLabel: String? = null
            try {
                val json = JSONObject(getUrlBlocking("https://api.coingecko.com/api/v3/global"))
                dominance = json.getJSONObject("data")
                    .getJSONObject("market_cap_percentage")
                    .optDouble("btc").takeIf { it > 0 }
            } catch (e: Exception) {
                // source unavailable
            }
            try {
                val json = JSONObject(getUrlBlocking("https://api.alternative.me/fng/?limit=1"))
                val first = json.getJSONArray("data").getJSONObject(0)
                fearGreed = first.optString("value").toIntOrNull()
                fearLabel = first.optString("value_classification")
            } catch (e: Exception) {
                // source unavailable
            }
            MarketMood(dominance, fearGreed, fearLabel, btcChange24hPct)
        }

    /** Order book snapshot: bids/asks as (price, quantity) pairs. */
    suspend fun depth(
        symbol: String,
        limit: Int = 100
    ): Pair<List<Pair<Double, Double>>, List<Pair<Double, Double>>> = try {
        val json = JSONObject(get("/fapi/v1/depth?symbol=$symbol&limit=$limit"))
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
    } catch (e: Exception) {
        emptyList<Pair<Double, Double>>() to emptyList()
    }

    /** Funding rate in percent, null if unavailable. */
    suspend fun fundingPct(symbol: String): Double? = try {
        val json = JSONObject(get("/fapi/v1/premiumIndex?symbol=$symbol"))
        json.optString("lastFundingRate").toDoubleOrNull()?.times(100.0)
    } catch (e: Exception) {
        null
    }

    /** Open interest change over ~24h in percent, null if unavailable. */
    suspend fun oiChange24hPct(symbol: String): Double? = try {
        val arr = JSONArray(
            get("/futures/data/openInterestHist?symbol=$symbol&period=1h&limit=25")
        )
        if (arr.length() < 2) {
            null
        } else {
            val first = arr.getJSONObject(0).optString("sumOpenInterestValue").toDoubleOrNull()
            val last = arr.getJSONObject(arr.length() - 1)
                .optString("sumOpenInterestValue").toDoubleOrNull()
            if (first != null && last != null && first > 0) (last / first - 1.0) * 100.0 else null
        }
    } catch (e: Exception) {
        null
    }

    /** Global long/short account ratio, null if unavailable. */
    suspend fun longShortRatio(symbol: String): Double? = try {
        val arr = JSONArray(
            get("/futures/data/globalLongShortAccountRatio?symbol=$symbol&period=1h&limit=1")
        )
        if (arr.length() == 0) null
        else arr.getJSONObject(0).optString("longShortRatio").toDoubleOrNull()
    } catch (e: Exception) {
        null
    }
}
