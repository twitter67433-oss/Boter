package com.onur.pumpdump

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Home-screen widget: BTC 24h %, top early-rise and top short candidate
 * from the disk cache, last update time. Tap opens the app.
 */
class PumpWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {
        fun updateAll(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, PumpWidgetProvider::class.java)
                )
                val provider = PumpWidgetProvider()
                provider.onUpdate(context, manager, ids)
            } catch (e: Exception) {
                // Widget update is best-effort.
            }
        }

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_layout)
            val cached = DiskCache.load(context)
            val btc = cached?.universe?.stats
                ?.firstOrNull { it.symbol == "BTCUSDT" }?.ticker
            views.setTextViewText(
                R.id.widget_btc,
                if (btc != null) {
                    "BTC " + fmtPrice(btc.lastPrice) + "  " + fmtPct(btc.change24hPct) + " / 24s"
                } else {
                    "BTC: veri yok (uygulamayı aç)"
                }
            )
            val early = cached?.scanner?.early?.firstOrNull()
            views.setTextViewText(
                R.id.widget_early,
                if (early != null) {
                    "Erken: " + baseName(early.symbol) + " " +
                        fmtPct(early.change8hPct) + " / 8s"
                } else {
                    "Erken yükseliş: yok"
                }
            )
            val short = cached?.scanner?.shorts?.firstOrNull()
            views.setTextViewText(
                R.id.widget_short,
                if (short != null) {
                    "SHORT: " + baseName(short.symbol) + " " +
                        fmtPct(short.change24hPct) + " / 24s" +
                        if (short.exhaustionTrigger) " • tetik var" else ""
                } else {
                    "SHORT adayı: yok"
                }
            )
            val updated = cached?.scanner?.loadedAtMs ?: cached?.universe?.loadedAtMs
            views.setTextViewText(
                R.id.widget_updated,
                if (updated != null) {
                    "Son güncelleme " +
                        SimpleDateFormat("HH:mm", Locale("tr")).format(Date(updated))
                } else {
                    ""
                }
            )
            val intent = Intent(context, MainActivity::class.java)
            val pending = PendingIntent.getActivity(
                context, 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_root, pending)
            return views
        }
    }
}
