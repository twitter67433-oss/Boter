package com.onur.pumpdump

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.TimeUnit

/**
 * Real liquidation prints from public, no-key exchange WebSocket feeds:
 * - Binance futures: wss://fstream.binance.com/ws/!forceOrder@arr
 *   {"o":{"s":"BTCUSDT","S":"SELL","q":"0.01","ap":"65000","T":...}}
 *   S=SELL means a long was liquidated. Binance throttles this stream
 *   (at most one print per symbol per second), so it undercounts.
 * - Bybit linear: wss://stream.bybit.com/v5/public/linear
 *   subscribe {"op":"subscribe","args":["allLiquidation.BTCUSDT"]}
 *   {"topic":"allLiquidation.BTCUSDT","data":[{"T":...,"s":"BTCUSDT",
 *   "S":"Buy","v":"0.5","p":"65000"}]}  S=Buy means a short was liquidated.
 * - OKX: wss://ws.okx.com:8443/ws/v5/public
 *   subscribe {"op":"subscribe","args":[{"channel":"liquidation-orders",
 *   "instType":"SWAP"}]}
 *   data[].details[]: {"side":"sell","posSide":"long","sz":"10",
 *   "bkPx":"65000","ts":"..."}; USD value uses ctVal from the public
 *   instruments endpoint, so it is approximate.
 *
 * Runs only while the app is open (started/stopped by MainActivity).
 * Reconnects with backoff. If nothing connects, status says so honestly.
 */
object LiquidationFeed {
    var events by mutableStateOf<List<LiquidationEvent>>(emptyList())
        private set
    var status by mutableStateOf("bağlanılmadı")
        private set

    private val client = OkHttpClient.Builder()
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private val sockets = mutableListOf<WebSocket>()
    private val connected = mutableSetOf<String>()

    // Incoming prints land in this buffer (WebSocket threads); the Compose
    // state is published at most once per second so a busy liquidation
    // stream cannot recompose the UI dozens of times per second.
    private val buffer = ArrayDeque<LiquidationEvent>()
    @Volatile private var bufferDirty = false
    private var publisher: ScheduledExecutorService? = null
    @Volatile private var running = false
    @Volatile private var okxContractValues: Map<String, Double> = emptyMap()
    private var watchSymbols: List<String> = emptyList()
    private var retryDelayMs = 2_000L

    @Synchronized
    fun start(symbols: List<String>) {
        val wanted = symbols.distinct().take(40)
        if (running && wanted == watchSymbols) return
        stopLocked()
        running = true
        watchSymbols = wanted
        status = "bağlanılıyor…"
        publisher?.shutdownNow()
        publisher = Executors.newSingleThreadScheduledExecutor { runnable ->
            Thread(runnable, "liq-publish").apply { isDaemon = true }
        }.also { executor ->
            executor.scheduleAtFixedRate(
                { try { publish() } catch (e: Exception) { } },
                1, 1, TimeUnit.SECONDS
            )
        }
        connectBinance()
        connectBybit(wanted)
        connectOkx()
        fetchOkxContractValues()
    }

    @Synchronized
    fun stop() = stopLocked()

    private fun stopLocked() {
        running = false
        publisher?.shutdownNow()
        publisher = null
        sockets.forEach { try { it.close(1000, null) } catch (e: Exception) { } }
        sockets.clear()
        connected.clear()
        status = "bağlanılmadı"
    }

    private fun updateStatus() {
        status = if (connected.isEmpty()) {
            "akış bağlanamadı (tekrar deneniyor)"
        } else {
            "canlı: " + connected.sorted().joinToString(", ")
        }
    }

    private fun add(event: LiquidationEvent) {
        if (event.quoteValue <= 0 || event.price <= 0) return
        synchronized(buffer) {
            buffer.addFirst(event)
            while (buffer.size > 500) buffer.removeLast()
        }
        bufferDirty = true
    }

    /** Publish the buffered prints to Compose state (max 1x/second). */
    private fun publish() {
        if (!bufferDirty) return
        bufferDirty = false
        val cutoff = System.currentTimeMillis() - 3 * 60 * 60 * 1000L
        val snapshot = synchronized(buffer) {
            buffer.removeAll { it.timeMs < cutoff }
            buffer.toList()
        }
        events = snapshot
    }

    private fun listener(
        exchange: String,
        onOpen: (WebSocket) -> Unit,
        onMessage: (String) -> Unit,
        reconnect: () -> Unit
    ): WebSocketListener = object : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            synchronized(this@LiquidationFeed) {
                connected.add(exchange)
                retryDelayMs = 2_000L
                updateStatus()
            }
            onOpen(webSocket)
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            try {
                onMessage(text)
            } catch (e: Exception) {
                // Ignore malformed frames; the stream continues.
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            scheduleReconnect(exchange, reconnect)
        }

        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
            scheduleReconnect(exchange, reconnect)
        }
    }

    private fun scheduleReconnect(exchange: String, reconnect: () -> Unit) {
        synchronized(this) {
            if (!running) return
            connected.remove(exchange)
            updateStatus()
        }
        val delay = retryDelayMs
        retryDelayMs = minOf(retryDelayMs * 2, 60_000L)
        Thread {
            try {
                Thread.sleep(delay)
            } catch (e: InterruptedException) {
                return@Thread
            }
            synchronized(this) {
                if (running) reconnect()
            }
        }.start()
    }

    private fun open(url: String, listener: WebSocketListener) {
        val socket = client.newWebSocket(Request.Builder().url(url).build(), listener)
        synchronized(this) { sockets.add(socket) }
    }

    private fun connectBinance() {
        open(
            "wss://fstream.binance.com/ws/!forceOrder@arr",
            listener("Binance", onOpen = {}, onMessage = { text ->
                val root = JSONObject(text)
                val o = root.optJSONObject("o") ?: return@listener
                val symbol = o.optString("s")
                val price = o.optString("ap").toDoubleOrNull()
                    ?: o.optString("p").toDoubleOrNull() ?: return@listener
                val qty = o.optString("q").toDoubleOrNull() ?: return@listener
                add(
                    LiquidationEvent(
                        exchange = "Binance",
                        symbol = symbol,
                        longLiquidated = o.optString("S") == "SELL",
                        price = price,
                        quoteValue = price * qty,
                        timeMs = o.optLong("T", System.currentTimeMillis())
                    )
                )
            }, reconnect = { connectBinance() })
        )
    }

    private fun connectBybit(symbols: List<String>) {
        if (symbols.isEmpty()) return
        open(
            "wss://stream.bybit.com/v5/public/linear",
            listener("Bybit", onOpen = { socket ->
                val args = JSONArray()
                symbols.forEach { args.put("allLiquidation.$it") }
                socket.send(
                    JSONObject().put("op", "subscribe").put("args", args).toString()
                )
            }, onMessage = { text ->
                val root = JSONObject(text)
                val data = root.optJSONArray("data") ?: return@listener
                for (i in 0 until data.length()) {
                    val d = data.getJSONObject(i)
                    val price = d.optString("p").toDoubleOrNull() ?: continue
                    val qty = d.optString("v").toDoubleOrNull() ?: continue
                    add(
                        LiquidationEvent(
                            exchange = "Bybit",
                            symbol = d.optString("s"),
                            // Bybit: S=Buy is the liquidation order side,
                            // meaning a short position was liquidated.
                            longLiquidated = d.optString("S") == "Sell",
                            price = price,
                            quoteValue = price * qty,
                            timeMs = d.optLong("T", System.currentTimeMillis())
                        )
                    )
                }
            }, reconnect = { connectBybit(symbols) })
        )
    }

    private fun connectOkx() {
        open(
            "wss://ws.okx.com:8443/ws/v5/public",
            listener("OKX", onOpen = { socket ->
                socket.send(
                    """{"op":"subscribe","args":[{"channel":"liquidation-orders","instType":"SWAP"}]}"""
                )
            }, onMessage = { text ->
                if (text == "pong") return@listener
                val root = JSONObject(text)
                val data = root.optJSONArray("data") ?: return@listener
                for (i in 0 until data.length()) {
                    val item = data.getJSONObject(i)
                    val instId = item.optString("instId") // BTC-USDT-SWAP
                    val symbol = instId.removeSuffix("-SWAP").replace("-", "")
                    val ctVal = okxContractValues[instId] ?: 1.0
                    val details = item.optJSONArray("details") ?: continue
                    for (j in 0 until details.length()) {
                        val d = details.getJSONObject(j)
                        val price = d.optString("bkPx").toDoubleOrNull() ?: continue
                        val size = d.optString("sz").toDoubleOrNull() ?: continue
                        add(
                            LiquidationEvent(
                                exchange = "OKX",
                                symbol = symbol,
                                longLiquidated = d.optString("posSide") == "long",
                                price = price,
                                quoteValue = price * size * ctVal,
                                timeMs = d.optString("ts").toLongOrNull()
                                    ?: System.currentTimeMillis()
                            )
                        )
                    }
                }
            }, reconnect = { connectOkx() })
        )
    }

    private fun fetchOkxContractValues() {
        Thread {
            try {
                val conn = java.net.URL(
                    "https://www.okx.com/api/v5/public/instruments?instType=SWAP"
                ).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                if (conn.responseCode == 200) {
                    val root = JSONObject(
                        conn.inputStream.bufferedReader().use { it.readText() }
                    )
                    val data = root.optJSONArray("data") ?: return@Thread
                    val map = mutableMapOf<String, Double>()
                    for (i in 0 until data.length()) {
                        val item = data.getJSONObject(i)
                        val ctVal = item.optString("ctVal").toDoubleOrNull()
                        if (ctVal != null) map[item.optString("instId")] = ctVal
                    }
                    okxContractValues = map
                }
            } catch (e: Exception) {
                // Values stay approximate with ctVal=1 fallback labelled in UI.
            }
        }.start()
    }

    // ---------- aggregation ----------

    data class Aggregate(
        val longQuote1h: Double,
        val shortQuote1h: Double,
        val biggest: LiquidationEvent?,
        /** Price clusters (1% buckets) with total liquidated USD, biggest first. */
        val clusters: List<Pair<Double, Double>>
    )

    /** Aggregates for many symbols in one pass over the event list. */
    fun aggregates(symbols: Set<String>): Map<String, Aggregate> {
        val now = System.currentTimeMillis()
        val bySymbol = events
            .filter { it.symbol in symbols && it.timeMs >= now - 3_600_000L }
            .groupBy { it.symbol }
        return symbols.associateWith { symbol ->
            aggregateOf(bySymbol[symbol].orEmpty())
        }
    }

    fun aggregate(symbol: String): Aggregate {
        val now = System.currentTimeMillis()
        val mine = events.filter { it.symbol == symbol && it.timeMs >= now - 3_600_000L }
        return aggregateOf(mine)
    }

    private fun aggregateOf(mine: List<LiquidationEvent>): Aggregate {
        val buckets = mutableMapOf<Double, Double>()
        for (e in mine) {
            if (e.price <= 0) continue
            val bucket = Math.pow(1.01, Math.round(Math.log(e.price) / Math.log(1.01)).toDouble())
            buckets[bucket] = (buckets[bucket] ?: 0.0) + e.quoteValue
        }
        return Aggregate(
            longQuote1h = mine.filter { it.longLiquidated }.sumOf { it.quoteValue },
            shortQuote1h = mine.filter { !it.longLiquidated }.sumOf { it.quoteValue },
            biggest = mine.maxByOrNull { it.quoteValue },
            clusters = buckets.entries
                .sortedByDescending { it.value }
                .take(3)
                .map { it.key to it.value }
        )
    }

    fun recent(limit: Int = 20): List<LiquidationEvent> =
        events.sortedByDescending { it.timeMs }.take(limit)

    /** Symbols with the biggest liquidation totals in the last hour. */
    fun topSymbols(limit: Int = 5): List<Pair<String, Double>> {
        val now = System.currentTimeMillis()
        return events.filter { it.timeMs >= now - 3_600_000L }
            .groupBy { it.symbol }
            .map { (symbol, list) -> symbol to list.sumOf { it.quoteValue } }
            .sortedByDescending { it.second }
            .take(limit)
    }
}
