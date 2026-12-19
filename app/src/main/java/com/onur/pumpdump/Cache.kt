package com.onur.pumpdump

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Disk cache of the last successful universe/scanner summaries, so the app
 * opens instantly with (labelled) stale data while fresh data loads.
 * Daily candles are not cached; coin detail refetches them on open.
 */
object DiskCache {
    private const val FILE = "cache_v11.json"

    data class Cached(val universe: Repository.Universe, val scanner: Repository.Scanner?)

    fun save(context: Context, universe: Repository.Universe, scanner: Repository.Scanner?) {
        try {
            val root = JSONObject()
            root.put("universe", universeToJson(universe))
            if (scanner != null) root.put("scanner", scannerToJson(scanner))
            File(context.filesDir, FILE).writeText(root.toString())
        } catch (e: Exception) {
            // Cache is best-effort; never crash the app for it.
        }
    }

    fun load(context: Context): Cached? = try {
        val file = File(context.filesDir, FILE)
        if (!file.exists()) {
            null
        } else {
            val root = JSONObject(file.readText())
            Cached(
                universe = universeFromJson(root.getJSONObject("universe")),
                scanner = root.optJSONObject("scanner")?.let { scannerFromJson(it) }
            )
        }
    } catch (e: Exception) {
        null
    }

    // ---------- universe ----------

    private fun universeToJson(u: Repository.Universe): JSONObject {
        val stats = JSONArray()
        for (c in u.stats) {
            val o = JSONObject()
            o.put("symbol", c.symbol)
            c.ticker?.let { t ->
                o.put("price", t.lastPrice)
                o.put("change24h", t.change24hPct)
                o.put("quoteVol", t.quoteVolume24h)
            }
            val pumps = JSONArray()
            for (p in c.pumps) {
                val po = JSONObject()
                po.put("start", p.startTime)
                po.put("peak", p.peakTime)
                po.put("startPrice", p.startPrice)
                po.put("peakPrice", p.peakPrice)
                po.put("gain", p.gainPct)
                po.put("daysToPeak", p.daysToPeak)
                if (p.dumpDays != null) po.put("dumpDays", p.dumpDays)
                po.put("maxDrop", p.maxDropPct)
                pumps.put(po)
            }
            o.put("pumps", pumps)
            o.put("avgGain", c.avgGainPct)
            if (c.avgDumpDays != null) o.put("avgDump", c.avgDumpDays)
            if (c.cycleDays != null) o.put("cycle", c.cycleDays)
            o.put("sweeps", c.sweepCount)
            if (c.lastSweepTime != null) o.put("lastSweep", c.lastSweepTime)
            o.put("historyDays", c.historyDays)
            stats.put(o)
        }
        val crashed = JSONArray()
        for (c in u.crashed) {
            val o = JSONObject()
            o.put("symbol", c.symbol)
            o.put("high", c.highPrice)
            o.put("highTime", c.highTime)
            o.put("current", c.currentPrice)
            o.put("drop", c.dropPct)
            o.put("multiple", c.runUpMultiple)
            o.put("daysSincePeak", c.daysSincePeak)
            o.put("historyDays", c.historyDays)
            crashed.put(o)
        }
        return JSONObject()
            .put("stats", stats)
            .put("crashed", crashed)
            .put("watchlist", JSONArray(u.watchlistSymbols))
            .put("missing", JSONArray(u.missingWatchlist))
            .put("scanned", u.scannedCount)
            .put("loadedAt", u.loadedAtMs)
            .put("allSymbols", JSONArray(u.allSymbols.toList()))
            .put("statuses", JSONObject(u.allStatuses))
    }

    private fun universeFromJson(root: JSONObject): Repository.Universe {
        val stats = mutableListOf<CoinStats>()
        val arr = root.getJSONArray("stats")
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val symbol = o.getString("symbol")
            val ticker = if (o.has("price")) {
                Ticker(
                    symbol,
                    o.optDouble("price"),
                    o.optDouble("change24h"),
                    o.optDouble("quoteVol")
                )
            } else null
            val pumps = mutableListOf<PumpEvent>()
            val pa = o.optJSONArray("pumps") ?: JSONArray()
            for (j in 0 until pa.length()) {
                val p = pa.getJSONObject(j)
                pumps.add(
                    PumpEvent(
                        startTime = p.optLong("start"),
                        peakTime = p.optLong("peak"),
                        startPrice = p.optDouble("startPrice"),
                        peakPrice = p.optDouble("peakPrice"),
                        gainPct = p.optDouble("gain"),
                        daysToPeak = p.optInt("daysToPeak"),
                        dumpDays = if (p.has("dumpDays")) p.optInt("dumpDays") else null,
                        maxDropPct = p.optDouble("maxDrop")
                    )
                )
            }
            stats.add(
                CoinStats(
                    symbol = symbol,
                    ticker = ticker,
                    daily = emptyList(),
                    pumps = pumps,
                    avgGainPct = o.optDouble("avgGain"),
                    avgDumpDays = if (o.has("avgDump")) o.optDouble("avgDump") else null,
                    cycleDays = if (o.has("cycle")) o.optDouble("cycle") else null,
                    sweepCount = o.optInt("sweeps"),
                    lastSweepTime = if (o.has("lastSweep")) o.optLong("lastSweep") else null,
                    historyDays = o.optInt("historyDays", 365)
                )
            )
        }
        val crashed = mutableListOf<CrashedCoin>()
        val ca = root.optJSONArray("crashed") ?: JSONArray()
        for (i in 0 until ca.length()) {
            val o = ca.getJSONObject(i)
            crashed.add(
                CrashedCoin(
                    symbol = o.getString("symbol"),
                    highPrice = o.optDouble("high"),
                    highTime = o.optLong("highTime"),
                    currentPrice = o.optDouble("current"),
                    dropPct = o.optDouble("drop"),
                    runUpMultiple = o.optDouble("multiple"),
                    daysSincePeak = o.optInt("daysSincePeak"),
                    historyDays = o.optInt("historyDays", 365)
                )
            )
        }
        fun stringList(key: String): List<String> {
            val a = root.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).map { a.optString(it) }
        }
        return Repository.Universe(
            stats = stats,
            crashed = crashed,
            watchlistSymbols = stringList("watchlist"),
            missingWatchlist = stringList("missing"),
            scannedCount = root.optInt("scanned"),
            loadedAtMs = root.optLong("loadedAt"),
            allSymbols = stringList("allSymbols").toSet(),
            partial = false,
            allStatuses = root.optJSONObject("statuses")?.let { obj ->
                obj.keys().asSequence().associateWith { obj.optString(it) }
            } ?: emptyMap()
        )
    }

    // ---------- scanner ----------

    private fun scannerToJson(s: Repository.Scanner): JSONObject {
        val early = JSONArray()
        for (c in s.early) {
            early.put(
                JSONObject()
                    .put("symbol", c.symbol).put("price", c.price)
                    .put("change8h", c.change8hPct).put("green", c.greenRatio)
                    .put("volRatio", c.volumeRatio).put("riseStart", c.riseStartTime)
                    .put("night", c.nightStart).put("target", c.target15Price)
                    .put("invalidation", c.invalidationPrice).put("score", c.score)
            )
        }
        val shorts = JSONArray()
        for (c in s.shorts) {
            val o = JSONObject()
                .put("symbol", c.symbol).put("price", c.price)
                .put("change24h", c.change24hPct).put("rsi", c.rsi1h)
                .put("ema7", c.ema7).put("ema25", c.ema25)
                .put("dist", c.ema25DistancePct).put("trigger", c.exhaustionTrigger)
                .put("score", c.score)
            if (c.fundingPct != null) o.put("funding", c.fundingPct)
            if (c.oiChange24hPct != null) o.put("oi", c.oiChange24hPct)
            shorts.put(o)
        }
        val dips = JSONArray()
        for (c in s.dips) {
            dips.put(
                JSONObject()
                    .put("symbol", c.symbol).put("price", c.price)
                    .put("drop", c.dropFromHighPct).put("range", c.range14dPct)
                    .put("swept", c.sweptLowRecently).put("score", c.score)
            )
        }
        val wicks = JSONArray()
        for (c in s.wicks) {
            wicks.put(
                JSONObject()
                    .put("symbol", c.symbol).put("rangePrice", c.rangePrice)
                    .put("wickHigh", c.wickHigh).put("wickPct", c.wickPct)
                    .put("repeats", c.repeatCount).put("lastWick", c.lastWickTime)
                    .put("position", c.positionFor10UsdRisk)
            )
        }
        val whales = JSONArray()
        for (c in s.whales) {
            whales.put(
                JSONObject()
                    .put("symbol", c.symbol).put("price", c.price)
                    .put("quote", c.quoteValue).put("buy", c.buy)
                    .put("time", c.timeMs)
            )
        }
        val funding = JSONArray()
        for (c in s.fundingExtremes) {
            funding.put(
                JSONObject().put("symbol", c.symbol)
                    .put("funding", c.fundingPct).put("change24h", c.change24hPct)
            )
        }
        val spikes = JSONArray()
        for (c in s.volumeSpikes) {
            spikes.put(
                JSONObject().put("symbol", c.symbol).put("price", c.price)
                    .put("ratio", c.ratio).put("change1h", c.change1hPct)
            )
        }
        val squeezes = JSONArray()
        for (c in s.squeezes) {
            squeezes.put(
                JSONObject().put("symbol", c.symbol).put("price", c.price)
                    .put("percentile", c.bandwidthPercentile).put("trend", c.trend)
                    .put("volRatio", c.volumeRatio)
            )
        }
        val walls = JSONArray()
        for (c in s.depthWalls) {
            val o = JSONObject().put("symbol", c.symbol)
                .put("bidUsd", c.bidWallUsd).put("askUsd", c.askWallUsd)
            if (c.bidWallPrice != null) o.put("bidPrice", c.bidWallPrice)
            if (c.bidDistancePct != null) o.put("bidDist", c.bidDistancePct)
            if (c.askWallPrice != null) o.put("askPrice", c.askWallPrice)
            if (c.askDistancePct != null) o.put("askDist", c.askDistancePct)
            walls.put(o)
        }
        val ls = JSONArray()
        for (c in s.lsExtremes) {
            ls.put(
                JSONObject().put("symbol", c.symbol).put("ratio", c.ratio)
                    .put("change24h", c.change24hPct)
            )
        }
        val root = JSONObject()
            .put("early", early).put("shorts", shorts).put("whales", whales)
            .put("funding", funding).put("spikes", spikes)
            .put("squeezes", squeezes).put("walls", walls).put("ls", ls)
        s.mood?.let { mood ->
            val o = JSONObject()
            if (mood.btcDominancePct != null) o.put("dominance", mood.btcDominancePct)
            if (mood.fearGreed != null) o.put("fearGreed", mood.fearGreed)
            if (mood.fearGreedLabel != null) o.put("fearLabel", mood.fearGreedLabel)
            if (mood.btcChange24hPct != null) o.put("btcChange", mood.btcChange24hPct)
            root.put("mood", o)
        }
        return root
            .put("dips", dips).put("wicks", wicks)
            .put("scanned", s.scannedCount).put("detailed", s.detailedCount)
            .put("detailedSymbols", JSONArray(s.detailedSymbols))
            .put("loadedAt", s.loadedAtMs)
    }

    private fun scannerFromJson(root: JSONObject): Repository.Scanner {
        fun objs(key: String): List<JSONObject> {
            val a = root.optJSONArray(key) ?: return emptyList()
            return (0 until a.length()).map { a.getJSONObject(it) }
        }
        return Repository.Scanner(
            early = objs("early").map { o ->
                EarlyCandidate(
                    o.getString("symbol"), o.optDouble("price"), o.optDouble("change8h"),
                    o.optDouble("green"), o.optDouble("volRatio"), o.optLong("riseStart"),
                    o.optBoolean("night"), o.optDouble("target"),
                    o.optDouble("invalidation"), o.optInt("score")
                )
            },
            shorts = objs("shorts").map { o ->
                ShortCandidate(
                    o.getString("symbol"), o.optDouble("price"), o.optDouble("change24h"),
                    o.optDouble("rsi"), o.optDouble("ema7"), o.optDouble("ema25"),
                    o.optDouble("dist"),
                    if (o.has("funding")) o.optDouble("funding") else null,
                    if (o.has("oi")) o.optDouble("oi") else null,
                    o.optBoolean("trigger"), o.optInt("score")
                )
            },
            dips = objs("dips").map { o ->
                DipCandidate(
                    o.getString("symbol"), o.optDouble("price"), o.optDouble("drop"),
                    o.optDouble("range"), o.optBoolean("swept"), o.optInt("score")
                )
            },
            wicks = objs("wicks").map { o ->
                WickCandidate(
                    o.getString("symbol"), o.optDouble("rangePrice"),
                    o.optDouble("wickHigh"), o.optDouble("wickPct"),
                    o.optInt("repeats"), o.optLong("lastWick"), o.optDouble("position")
                )
            },
            scannedCount = root.optInt("scanned"),
            loadedAtMs = root.optLong("loadedAt"),
            detailedCount = root.optInt("detailed"),
            whales = objs("whales").map { o ->
                WhaleTrade(
                    o.getString("symbol"), o.optDouble("price"),
                    o.optDouble("quote"), o.optBoolean("buy"), o.optLong("time")
                )
            },
            fundingExtremes = objs("funding").map { o ->
                FundingExtreme(
                    o.getString("symbol"), o.optDouble("funding"),
                    o.optDouble("change24h")
                )
            },
            volumeSpikes = objs("spikes").map { o ->
                VolumeSpike(
                    o.getString("symbol"), o.optDouble("price"),
                    o.optDouble("ratio"), o.optDouble("change1h")
                )
            },
            mood = root.optJSONObject("mood")?.let { o ->
                MarketMood(
                    if (o.has("dominance")) o.optDouble("dominance") else null,
                    if (o.has("fearGreed")) o.optInt("fearGreed") else null,
                    o.optString("fearLabel").ifEmpty { null },
                    if (o.has("btcChange")) o.optDouble("btcChange") else null
                )
            },
            squeezes = objs("squeezes").map { o ->
                SqueezeCandidate(
                    o.getString("symbol"), o.optDouble("price"),
                    o.optDouble("percentile"), o.optString("trend"),
                    o.optDouble("volRatio")
                )
            },
            depthWalls = objs("walls").map { o ->
                DepthWalls(
                    o.getString("symbol"),
                    if (o.has("bidPrice")) o.optDouble("bidPrice") else null,
                    o.optDouble("bidUsd"),
                    if (o.has("bidDist")) o.optDouble("bidDist") else null,
                    if (o.has("askPrice")) o.optDouble("askPrice") else null,
                    o.optDouble("askUsd"),
                    if (o.has("askDist")) o.optDouble("askDist") else null
                )
            },
            lsExtremes = objs("ls").map { o ->
                LsExtreme(
                    o.getString("symbol"), o.optDouble("ratio"),
                    o.optDouble("change24h")
                )
            },
            // Tolerant of old caches written before this field existed.
            detailedSymbols = root.optJSONArray("detailedSymbols")?.let { a ->
                (0 until a.length()).map { a.optString(it) }
                    .filter { it.isNotEmpty() }
            } ?: emptyList()
        )
    }
}
