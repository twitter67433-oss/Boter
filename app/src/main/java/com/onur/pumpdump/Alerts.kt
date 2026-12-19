package com.onur.pumpdump

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

/**
 * Background alerts: periodic WorkManager scan (~30 min, network required).
 * Notifies on early slow-rise candidates, SHORT exhaustion triggers and
 * wick-sweep repeats. Same coin+setup is deduped for 6 hours.
 */
object Alerts {
    private const val WORK_NAME = "pumpdump_alert_scan"
    private const val CHANNEL_ID = "pumpdump_alerts"
    private const val DEDUPE_MS = 6 * 60 * 60 * 1000L

    fun schedule(context: Context) {
        val request = PeriodicWorkRequestBuilder<AlertWorker>(30, TimeUnit.MINUTES)
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build()
            )
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request
        )
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context).cancelUniqueWork(WORK_NAME)
    }

    fun hasPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < 33) return true
        return ContextCompat.checkSelfPermission(
            context, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun notify(
        context: Context,
        key: String,
        title: String,
        text: String,
        dedupeMs: Long = DEDUPE_MS
    ) {
        if (!hasPermission(context)) return
        if (Prefs.wasAlertedRecently(context, key, dedupeMs)) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE)
            as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID, "Pump/Dump uyarıları",
                    NotificationManager.IMPORTANCE_DEFAULT
                )
            )
        }
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pending = PendingIntent.getActivity(
            context, key.hashCode(), intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        try {
            NotificationManagerCompat.from(context).notify(key.hashCode(), notification)
            Prefs.markAlerted(context, key)
        } catch (e: SecurityException) {
            // Permission revoked between check and post; stay silent.
        }
    }
}

class AlertWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val settings = Prefs.load(applicationContext)
        // Price alarms are checked even if setup alerts are off.
        checkPriceAlarms()
        if (settings.breakoutAlertsEnabled) checkBreakouts(settings)
        if (!settings.alertsEnabled && !settings.scalpAlertsEnabled) {
            return Result.success()
        }
        val scanner = try {
            Repository.loadAlertScan(settings)
        } catch (e: Exception) {
            return Result.retry()
        }
        if (settings.scalpAlertsEnabled) checkScalp(settings, scanner)
        if (!settings.alertsEnabled) return Result.success()
        for (c in scanner.early) {
            Alerts.notify(
                applicationContext,
                key = "early_${c.symbol}",
                title = "Erken yükseliş: ${baseName(c.symbol)}",
                text = "8 saatte ${fmtPct(c.change8hPct)}, fiyat ${fmtPrice(c.price)}. " +
                    "+%15 hedef ${fmtPrice(c.target15Price)}, geçersizlik " +
                    "${fmtPrice(c.invalidationPrice)}. Fren: 10\$ risk."
            )
        }
        for (c in scanner.shorts) {
            if (!c.exhaustionTrigger) continue
            Alerts.notify(
                applicationContext,
                key = "short_${c.symbol}",
                title = "SHORT tetiği: ${baseName(c.symbol)}",
                text = "24s ${fmtPct(c.change24hPct)}, RSI " +
                    String.format(java.util.Locale.US, "%.0f", c.rsi1h) +
                    ", 1s kapanış EMA7 altında. Fiyat ${fmtPrice(c.price)}, " +
                    "EMA25 ${fmtPrice(c.ema25)}. Fren: 10\$ risk."
            )
        }
        PumpWidgetProvider.updateAll(applicationContext)
        for (c in scanner.wicks) {
            if (c.repeatCount < 2) continue
            Alerts.notify(
                applicationContext,
                key = "wick_${c.symbol}",
                title = "İğne avı tekrarı: ${baseName(c.symbol)}",
                text = "${c.repeatCount}. iğne, yatay ${fmtPrice(c.rangePrice)}, " +
                    "iğne tepesi ${fmtPrice(c.wickHigh)}. İğne öncesi short likide olabilir."
            )
        }
        // Confluence top picks (score >= MIN_SCORE only). Isolated in
        // try/catch so a failure here never breaks the other alerts.
        // The score is a confidence score, never a guarantee.
        try {
            val picks = Repository.loadAlertTopPicks(settings, scanner)
            for (p in picks.dipLongs) {
                Alerts.notify(
                    applicationContext,
                    key = "toppick_dip_${p.symbol}",
                    title = "En güçlü dip long adayı: ${baseName(p.symbol)} " +
                        "(skor ${p.score}/100)",
                    text = "Fiyat ${fmtPrice(p.price)}, giriş " +
                        "${fmtPrice(p.entryLow)}-${fmtPrice(p.entryHigh)}, " +
                        "stop ${fmtPrice(p.stopPrice)}, hedef " +
                        "${fmtPrice(p.targetPrice)}, pozisyon ~" +
                        String.format(java.util.Locale.US, "%.0f", p.positionFor10UsdRisk) +
                        "\$. ${p.triggerText}. Güven skoru garanti değil, fren: 10\$ risk."
                )
            }
            for (p in picks.tepeShorts) {
                Alerts.notify(
                    applicationContext,
                    key = "toppick_short_${p.symbol}",
                    title = "En güçlü tepe short adayı: ${baseName(p.symbol)} " +
                        "(skor ${p.score}/100)",
                    text = "Fiyat ${fmtPrice(p.price)}, giriş " +
                        "${fmtPrice(p.entryLow)}-${fmtPrice(p.entryHigh)}, " +
                        "stop ${fmtPrice(p.stopPrice)}, hedef " +
                        "${fmtPrice(p.targetPrice)}, pozisyon ~" +
                        String.format(java.util.Locale.US, "%.0f", p.positionFor10UsdRisk) +
                        "\$. ${p.triggerText}. Güven skoru garanti değil, fren: 10\$ risk."
                )
            }
        } catch (e: Exception) {
            // Top picks are best-effort; other alerts already went out.
        }
        return Result.success()
    }

    /**
     * Scalp GİR notifications: same 5m-direction / 1m-entry logic as the
     * Scalp tab, on watchlist + scanner candidates (cap 60). Dedupe 1h
     * per coin+direction. Score is a confidence score, never a guarantee.
     */
    private suspend fun checkScalp(
        settings: AppSettings,
        scanner: Repository.Scanner
    ) {
        try {
            val perpetuals = BinanceApi.perpetualSymbols()
            val (watchSymbols, _) =
                Repository.resolveWatchlist(settings.watchlistNames, perpetuals)
            val symbols = Repository.scalpSymbols(watchSymbols, scanner, null)
            if (symbols.isEmpty()) return
            val picks = try {
                Repository.loadAlertTopPicks(settings, scanner)
            } catch (e: Exception) {
                null
            }
            val confluenceScores = mutableMapOf<String, Int>()
            picks?.let { p ->
                (p.dipLongs + p.tepeShorts).forEach {
                    confluenceScores[it.symbol] = it.score
                }
            }
            val result = Repository.loadScalp(
                symbols, confluenceScores, force = true
            )
            for (signal in result.signals) {
                Alerts.notify(
                    applicationContext,
                    key = "scalp_" + signal.symbol +
                        if (signal.isLong) "_long" else "_short",
                    title = (if (signal.isLong) "GİR LONG: " else "GİR SHORT: ") +
                        baseName(signal.symbol) + " (skor " + signal.score + ")",
                    text = "Giriş " + fmtPrice(signal.entryPrice) +
                        ", stop " + fmtPrice(signal.stopPrice) +
                        ", hedef " + fmtPrice(signal.targetPrice) +
                        ", pozisyon ~" +
                        String.format(
                            java.util.Locale.US, "%,.0f",
                            signal.positionFor10UsdRisk
                        ) +
                        "\$. " + signal.reason +
                        ". Güven skoru garanti değil, fren: 10\$ risk.",
                    dedupeMs = 60 * 60 * 1000L
                )
            }
        } catch (e: Exception) {
            // Scalp alerts are best-effort; other alerts still run.
        }
    }

    /** Watchlist support/resistance break with 1h close confirmation. */
    private suspend fun checkBreakouts(settings: AppSettings) {
        val perpetuals = try {
            BinanceApi.perpetualSymbols()
        } catch (e: Exception) {
            return
        }
        val (symbols, _) = Repository.resolveWatchlist(settings.watchlistNames, perpetuals)
        for (symbol in symbols) {
            try {
                val daily = BinanceApi.klines(symbol, "1d", 40)
                val hourly = BinanceApi.klines(symbol, "1h", 3)
                if (daily.size < 20 || hourly.isEmpty()) continue
                val prior = daily.dropLast(1).takeLast(30)
                val resistance = prior.maxOf { it.high }
                val support = prior.minOf { it.low }
                val lastClose = hourly.last().close
                val prevClose = hourly.getOrNull(hourly.size - 2)?.close ?: continue
                when {
                    lastClose > resistance && prevClose <= resistance -> Alerts.notify(
                        applicationContext,
                        key = "break_up_${symbol}_" +
                            (System.currentTimeMillis() / 86_400_000L),
                        title = "Direnç kırıldı: ${baseName(symbol)}",
                        text = "1s kapanış ${fmtPrice(lastClose)}, direnç " +
                            "${fmtPrice(resistance)} üstünde. Sahte kırılım olabilir, freni koru."
                    )
                    lastClose < support && prevClose >= support -> Alerts.notify(
                        applicationContext,
                        key = "break_down_${symbol}_" +
                            (System.currentTimeMillis() / 86_400_000L),
                        title = "Destek kırıldı: ${baseName(symbol)}",
                        text = "1s kapanış ${fmtPrice(lastClose)}, destek " +
                            "${fmtPrice(support)} altında. Sahte kırılım olabilir, freni koru."
                    )
                }
            } catch (e: Exception) {
                // Skip this coin; next run retries.
            }
        }
    }

    private suspend fun checkPriceAlarms() {
        val alarms = UserData.loadAlarms(applicationContext).filter { it.active }
        if (alarms.isEmpty()) return
        val tickers = try {
            BinanceApi.tickers()
        } catch (e: Exception) {
            return
        }
        var changed = false
        val updated = UserData.loadAlarms(applicationContext).map { alarm ->
            val price = tickers[alarm.symbol]?.lastPrice
            val hit = alarm.active && price != null && price > 0 &&
                if (alarm.above) price >= alarm.targetPrice else price <= alarm.targetPrice
            if (hit) {
                changed = true
                Alerts.notify(
                    applicationContext,
                    key = "price_${alarm.id}",
                    title = "Fiyat alarmı: ${baseName(alarm.symbol)}",
                    text = "Fiyat ${fmtPrice(price ?: 0.0)}, hedef " +
                        "${if (alarm.above) "üstüne" else "altına"} " +
                        fmtPrice(alarm.targetPrice) + " idi."
                )
                alarm.copy(active = false)
            } else alarm
        }
        if (changed) UserData.saveAlarms(applicationContext, updated)
    }
}
