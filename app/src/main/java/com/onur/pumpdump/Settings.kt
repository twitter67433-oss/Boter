package com.onur.pumpdump

import android.content.Context

data class AppSettings(
    val pumpThresholdPct: Double = 50.0,
    val earlyMinChange8hPct: Double = 8.0,
    val alertsEnabled: Boolean = false,
    val breakoutAlertsEnabled: Boolean = false,
    /** Background scalp GİR notifications (same worker). */
    val scalpAlertsEnabled: Boolean = false,
    /** Sound + vibration in-app when a new scalp GİR appears. */
    val scalpSoundEnabled: Boolean = true,
    val watchlistNames: List<String> = Repository.defaultWatchlistNames
)

/** Persisted user settings + alert dedupe timestamps (SharedPreferences). */
object Prefs {
    private const val FILE = "pumpdump_prefs"

    fun load(context: Context): AppSettings {
        val p = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val watch = p.getString("watchlist", null)
            ?.split(",")?.map { it.trim().uppercase() }?.filter { it.isNotEmpty() }
            ?: Repository.defaultWatchlistNames
        return AppSettings(
            pumpThresholdPct = p.getFloat("pumpThreshold", 50f).toDouble(),
            earlyMinChange8hPct = p.getFloat("earlyMin8h", 8f).toDouble(),
            alertsEnabled = p.getBoolean("alertsEnabled", false),
            breakoutAlertsEnabled = p.getBoolean("breakoutAlerts", false),
            scalpAlertsEnabled = p.getBoolean("scalpAlerts", false),
            scalpSoundEnabled = p.getBoolean("scalpSound", true),
            watchlistNames = watch
        )
    }

    fun save(context: Context, settings: AppSettings) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putFloat("pumpThreshold", settings.pumpThresholdPct.toFloat())
            .putFloat("earlyMin8h", settings.earlyMinChange8hPct.toFloat())
            .putBoolean("alertsEnabled", settings.alertsEnabled)
            .putBoolean("breakoutAlerts", settings.breakoutAlertsEnabled)
            .putBoolean("scalpAlerts", settings.scalpAlertsEnabled)
            .putBoolean("scalpSound", settings.scalpSoundEnabled)
            .putString("watchlist", settings.watchlistNames.joinToString(","))
            .apply()
    }

    /** True if this coin+setup was already alerted within [windowMs]. */
    fun wasAlertedRecently(context: Context, key: String, windowMs: Long): Boolean {
        val last = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getLong("alert_$key", 0L)
        return System.currentTimeMillis() - last < windowMs
    }

    fun markAlerted(context: Context, key: String) {
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putLong("alert_$key", System.currentTimeMillis())
            .apply()
    }
}

/** Price alarms, trade journal and exchangeInfo snapshot persistence. */
object UserData {
    private const val FILE = "pumpdump_userdata"

    // ----- price alarms -----
    fun loadAlarms(context: Context): List<PriceAlarm> = try {
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString("alarms", "[]") ?: "[]"
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            PriceAlarm(
                id = o.optLong("id"),
                symbol = o.optString("symbol"),
                targetPrice = o.optDouble("target"),
                above = o.optBoolean("above"),
                createdAtMs = o.optLong("created"),
                active = o.optBoolean("active", true)
            )
        }
    } catch (e: Exception) {
        emptyList()
    }

    fun saveAlarms(context: Context, alarms: List<PriceAlarm>) {
        val arr = org.json.JSONArray()
        for (a in alarms) {
            arr.put(
                org.json.JSONObject()
                    .put("id", a.id).put("symbol", a.symbol)
                    .put("target", a.targetPrice).put("above", a.above)
                    .put("created", a.createdAtMs).put("active", a.active)
            )
        }
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("alarms", arr.toString()).apply()
    }

    // ----- trade journal -----
    fun loadTrades(context: Context): List<TradeEntry> = try {
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString("trades", "[]") ?: "[]"
        val arr = org.json.JSONArray(raw)
        (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            TradeEntry(
                id = o.optLong("id"),
                dateMs = o.optLong("date"),
                symbol = o.optString("symbol"),
                isLong = o.optBoolean("long"),
                entryPrice = o.optDouble("entry"),
                exitPrice = o.optDouble("exit"),
                positionUsd = o.optDouble("position"),
                commissionUsd = o.optDouble("commission")
            )
        }.sortedByDescending { it.dateMs }
    } catch (e: Exception) {
        emptyList()
    }

    fun saveTrades(context: Context, trades: List<TradeEntry>) {
        val arr = org.json.JSONArray()
        for (t in trades) {
            arr.put(
                org.json.JSONObject()
                    .put("id", t.id).put("date", t.dateMs).put("symbol", t.symbol)
                    .put("long", t.isLong).put("entry", t.entryPrice)
                    .put("exit", t.exitPrice).put("position", t.positionUsd)
                    .put("commission", t.commissionUsd)
            )
        }
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("trades", arr.toString()).apply()
    }

    // ----- exchangeInfo snapshot for new-listing detection -----
    /** symbol -> first seen epoch ms. Empty on first run. */
    fun loadSymbolSnapshot(context: Context): Map<String, Long> = try {
        val raw = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
            .getString("symbolSnapshot", "{}") ?: "{}"
        val obj = org.json.JSONObject(raw)
        obj.keys().asSequence().associateWith { obj.optLong(it) }
    } catch (e: Exception) {
        emptyMap()
    }

    fun saveSymbolSnapshot(context: Context, snapshot: Map<String, Long>) {
        val obj = org.json.JSONObject()
        for ((symbol, firstSeen) in snapshot) obj.put(symbol, firstSeen)
        context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit()
            .putString("symbolSnapshot", obj.toString()).apply()
    }
}
