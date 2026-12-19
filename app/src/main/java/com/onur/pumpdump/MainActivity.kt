package com.onur.pumpdump

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val Bg = Color(0xFF0B0E11)
val CardBg = Color(0xFF161B22)
val Accent = Color(0xFFF0B90B)
val Green = Color(0xFF2EBD85)
val Red = Color(0xFFF6465D)
val Muted = Color(0xFF848E9C)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Bg,
                    surface = CardBg,
                    primary = Accent,
                    onBackground = Color.White,
                    onSurface = Color.White
                )
            ) {
                App()
            }
        }
    }
}

@Composable
fun App() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var settings by remember { mutableStateOf(Prefs.load(context)) }
    val cached = remember { DiskCache.load(context) }
    var tab by remember { mutableIntStateOf(0) }
    var universe by remember { mutableStateOf(cached?.universe) }
    var scanner by remember { mutableStateOf(cached?.scanner) }
    var staleCache by remember { mutableStateOf(cached != null) }
    var loading by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<CoinStats?>(null) }
    var newListings by remember { mutableStateOf<List<NewListing>>(emptyList()) }
    var statusFlags by remember { mutableStateOf<List<String>>(emptyList()) }
    var nextRefreshSec by remember { mutableStateOf<Int?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    fun applySettings(newSettings: AppSettings) {
        val old = settings
        settings = newSettings
        Prefs.save(context, newSettings)
        if (newSettings.alertsEnabled || newSettings.breakoutAlertsEnabled) {
            if (Build.VERSION.SDK_INT >= 33 && !Alerts.hasPermission(context)) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Alerts.schedule(context)
        } else {
            Alerts.cancel(context)
        }
        universe?.let { u ->
            var updated = u
            if (newSettings.pumpThresholdPct != old.pumpThresholdPct) {
                updated = Repository.recomputeStats(updated, newSettings)
            }
            if (newSettings.watchlistNames != old.watchlistNames) {
                updated = Repository.withWatchlist(updated, newSettings)
            }
            universe = updated
        }
    }

    fun detectListings(u: Repository.Universe) {
        val snapshot = UserData.loadSymbolSnapshot(context)
        val now = System.currentTimeMillis()
        if (snapshot.isEmpty()) {
            // First run: record baseline, nothing is "new" yet.
            UserData.saveSymbolSnapshot(context, u.allSymbols.associateWith { now })
            newListings = emptyList()
            statusFlags = emptyList()
            return
        }
        val fresh = u.allSymbols.filter { it !in snapshot }
        newListings = fresh.map { NewListing(it, now) }
            .sortedBy { it.symbol }
        val flags = mutableListOf<String>()
        for ((symbol, status) in u.allStatuses) {
            if (status != "TRADING") {
                flags.add(baseName(symbol) + " durumu: " + status)
            }
        }
        for (symbol in snapshot.keys) {
            if (symbol !in u.allStatuses) {
                flags.add(baseName(symbol) + " listeden kalkmış görünüyor")
            }
        }
        statusFlags = flags.sorted()
        val merged = snapshot.toMutableMap()
        for (symbol in fresh) merged[symbol] = now
        UserData.saveSymbolSnapshot(context, merged)
    }

    fun checkPriceAlarmsInApp(u: Repository.Universe) {
        val alarms = UserData.loadAlarms(context)
        if (alarms.none { it.active }) return
        var changed = false
        val updated = alarms.map { alarm ->
            val price = u.stats.firstOrNull { it.symbol == alarm.symbol }
                ?.ticker?.lastPrice
            val hit = alarm.active && price != null && price > 0 &&
                if (alarm.above) price >= alarm.targetPrice
                else price <= alarm.targetPrice
            if (hit) {
                changed = true
                Alerts.notify(
                    context,
                    key = "price_${alarm.id}",
                    title = "Fiyat alarmı: " + baseName(alarm.symbol),
                    text = "Fiyat " + fmtPrice(price ?: 0.0) + ", hedef " +
                        (if (alarm.above) "üstüne " else "altına ") +
                        fmtPrice(alarm.targetPrice) + " idi."
                )
                alarm.copy(active = false)
            } else alarm
        }
        if (changed) UserData.saveAlarms(context, updated)
    }

    fun loadScannerOnly() {
        val u = universe ?: return
        if (scanning) return
        scanning = true
        scope.launch {
            try {
                val s = Repository.loadScanner(u, settings)
                scanner = s
                withContext(Dispatchers.IO) { DiskCache.save(context, u, s) }
                PumpWidgetProvider.updateAll(context)
            } catch (e: Exception) {
                error = "Tarayıcı yüklenemedi: ${e.message}"
            } finally {
                scanning = false
            }
        }
    }

    fun loadAll() {
        if (loading) return
        loading = true
        error = null
        scope.launch {
            try {
                val u = Repository.loadUniverse(settings) { partial, done, total ->
                    universe = partial
                    progress = done to total
                }
                universe = u
                staleCache = false
                progress = null
                detectListings(u)
                checkPriceAlarmsInApp(u)
                scanning = true
                try {
                    val s = Repository.loadScanner(u, settings)
                    scanner = s
                    withContext(Dispatchers.IO) { DiskCache.save(context, u, s) }
                    PumpWidgetProvider.updateAll(context)
                } catch (e: Exception) {
                    error = "Tarayıcı yüklenemedi: ${e.message}"
                } finally {
                    scanning = false
                }
            } catch (e: Exception) {
                error = e.message ?: "Bilinmeyen hata"
            } finally {
                loading = false
                progress = null
            }
        }
    }

    LaunchedEffect(Unit) {
        if (settings.alertsEnabled || settings.breakoutAlertsEnabled) {
            Alerts.schedule(context)
        }
        loadAll()
    }

    // Liquidation feeds run only while the app is open.
    val watchSymbols = universe?.watchlistSymbols.orEmpty()
    DisposableEffect(watchSymbols) {
        LiquidationFeed.start(watchSymbols)
        onDispose { LiquidationFeed.stop() }
    }

    // Scanner auto-refresh every 3 minutes while the Yakala tab is open.
    val currentTab by rememberUpdatedState(tab)
    LaunchedEffect(tab) {
        if (tab != 0) {
            nextRefreshSec = null
            return@LaunchedEffect
        }
        while (currentTab == 0) {
            var remaining = 180
            while (remaining > 0 && currentTab == 0) {
                nextRefreshSec = remaining
                delay(1000)
                remaining--
            }
            if (currentTab == 0) loadScannerOnly()
        }
        nextRefreshSec = null
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Pump Dump Analiz", fontSize = 20.sp, fontWeight = FontWeight.Bold)
                val u = universe
                val timeText = if (u != null) {
                    val fmt = SimpleDateFormat("HH:mm", Locale("tr"))
                    "Kaynak: ${BinanceApi.activeSource} • ${u.scannedCount} coin • " +
                        fmt.format(Date(u.loadedAtMs)) +
                        if (staleCache && loading) " (önbellek, yenileniyor)" else ""
                } else {
                    "Binance Futures verisi yükleniyor"
                }
                Text(timeText, fontSize = 12.sp, color = Muted)
            }
            Button(onClick = { loadAll() }, enabled = !loading) {
                Text(if (loading) "Yükleniyor" else "Yenile")
            }
        }

        Text(
            "Fren: işlem başına 10\$ risk, günlük -50\$ stop. Bu istatistiktir, sinyal/kâr garantisi değil.",
            fontSize = 12.sp,
            color = Accent,
            modifier = Modifier.padding(horizontal = 16.dp)
        )
        progress?.let { (done, total) ->
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(
                progress = { if (total == 0) 0f else done.toFloat() / total },
                color = Accent,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
            )
            Text(
                "Tüm coinler yükleniyor: $done / $total",
                color = Muted, fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        Spacer(Modifier.height(8.dp))

        val tabs = listOf("Yakala", "Takip", "Çökmüş", "Döngü", "Diğer")
        ScrollableTabRow(selectedTabIndex = tab, containerColor = Bg, edgePadding = 8.dp) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = tab == index,
                    onClick = { tab = index },
                    text = { Text(title) }
                )
            }
        }

        Box(modifier = Modifier.fillMaxSize()) {
            val u = universe
            when {
                tab == 4 -> OtherScreen(u, settings) { applySettings(it) }
                loading && u == null -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Accent)
                        Spacer(Modifier.height(12.dp))
                        Text("Tüm coinlerin verisi çekiliyor…", color = Muted)
                    }
                }
                error != null && u == null -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text("Veri alınamadı", fontWeight = FontWeight.Bold, color = Red)
                        Spacer(Modifier.height(8.dp))
                        Text(error ?: "", color = Muted)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = { loadAll() }) { Text("Tekrar dene") }
                    }
                }
                u != null -> {
                    when (tab) {
                        0 -> ScannerScreen(
                            scanner = scanner,
                            scanning = scanning,
                            newListings = newListings,
                            statusFlags = statusFlags,
                            nextRefreshSec = nextRefreshSec
                        ) { symbol ->
                            selected = u.stats.firstOrNull { it.symbol == symbol }
                        }
                        1 -> WatchlistScreen(u, settings, { applySettings(it) }) {
                            selected = it
                        }
                        2 -> CrashedScreen(u) { symbol ->
                            selected = u.stats.firstOrNull { it.symbol == symbol }
                        }
                        else -> CycleScreen(u, settings.pumpThresholdPct) { selected = it }
                    }
                }
            }

            selected?.let { coin ->
                CoinDetailScreen(coin = coin, onClose = { selected = null })
            }
        }
    }
}
