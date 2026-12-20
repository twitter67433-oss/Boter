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
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ---------- design system colors ----------

val Bg = Color(0xFF0B0E11)
val CardBg = Color(0xFF161B22)
val Accent = Color(0xFFF0B90B)
val Green = Color(0xFF2EBD85)
val Red = Color(0xFFF6465D)
val Amber = Color(0xFFFF8A00)
val Muted = Color(0xFF848E9C)
val BorderColor = Color(0xFF232A33)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    background = Bg,
                    surface = CardBg,
                    surfaceVariant = CardBg,
                    primary = Accent,
                    onBackground = Color.White,
                    onSurface = Color.White,
                    onSurfaceVariant = Muted,
                    outline = BorderColor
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
    // 0 Özet, 1 Scalp, 2 Yakala, 3 Takip, 4 Katalog, 5 Diğer
    var tab by rememberSaveable { mutableIntStateOf(0) }
    // Disk cache is loaded off the main thread in LaunchedEffect below so
    // the first frame is never blocked by file IO + JSON parsing.
    var universe by remember { mutableStateOf<Repository.Universe?>(null) }
    var scanner by remember { mutableStateOf<Repository.Scanner?>(null) }
    var topPicks by remember { mutableStateOf<TopPicks?>(null) }
    var picksLoading by remember { mutableStateOf(false) }
    var picksError by remember { mutableStateOf<String?>(null) }
    var picksGeneration by remember { mutableIntStateOf(0) }
    var staleCache by remember { mutableStateOf(false) }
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

    /** Score computation runs async after each scanner load; newest run wins. */
    fun computeTopPicks(u: Repository.Universe, s: Repository.Scanner) {
        val generation = ++picksGeneration
        picksLoading = true
        picksError = null
        scope.launch {
            try {
                val result = Repository.loadTopPicks(u, s)
                if (generation == picksGeneration) {
                    topPicks = result
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == picksGeneration) {
                    picksError = "Skorlar hesaplanamadı: ${e.message}"
                }
            } finally {
                if (generation == picksGeneration) {
                    picksLoading = false
                }
            }
        }
    }

    fun applySettings(newSettings: AppSettings) {
        val old = settings
        settings = newSettings
        Prefs.save(context, newSettings)
        if (newSettings.alertsEnabled || newSettings.breakoutAlertsEnabled ||
            newSettings.scalpAlertsEnabled
        ) {
            if (Build.VERSION.SDK_INT >= 33 && !Alerts.hasPermission(context)) {
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
            Alerts.schedule(context)
        } else {
            Alerts.cancel(context)
        }
        universe?.let { u ->
            if (newSettings.pumpThresholdPct != old.pumpThresholdPct) {
                // Recomputing pump stats for ~517 coins is heavy: Default.
                scope.launch {
                    var updated = withContext(Dispatchers.Default) {
                        Repository.recomputeStats(u, newSettings)
                    }
                    if (newSettings.watchlistNames != old.watchlistNames) {
                        updated = Repository.withWatchlist(updated, newSettings)
                    }
                    universe = updated
                    scanner?.let { s -> computeTopPicks(updated, s) }
                }
            } else if (newSettings.watchlistNames != old.watchlistNames) {
                val updated = Repository.withWatchlist(u, newSettings)
                universe = updated
                scanner?.let { s -> computeTopPicks(updated, s) }
            }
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
                computeTopPicks(u, s)
                withContext(Dispatchers.IO) { DiskCache.save(context, u, s) }
                PumpWidgetProvider.updateAll(context)
            } catch (e: CancellationException) {
                throw e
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
                // Listing diff + alarm check do file IO: keep off Main.
                scope.launch(Dispatchers.Default) {
                    detectListings(u)
                    checkPriceAlarmsInApp(u)
                }
                scanning = true
                try {
                    val s = Repository.loadScanner(u, settings)
                    scanner = s
                    computeTopPicks(u, s)
                    withContext(Dispatchers.IO) { DiskCache.save(context, u, s) }
                    PumpWidgetProvider.updateAll(context)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = "Tarayıcı yüklenemedi: ${e.message}"
                } finally {
                    scanning = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "Bilinmeyen hata"
            } finally {
                loading = false
                progress = null
            }
        }
    }

    LaunchedEffect(Unit) {
        if (settings.alertsEnabled || settings.breakoutAlertsEnabled ||
            settings.scalpAlertsEnabled
        ) {
            Alerts.schedule(context)
        }
        // Cached snapshot first (labelled stale) so Özet opens instantly,
        // then fresh data supersedes it. Cache IO stays off Main.
        val cached = withContext(Dispatchers.IO) { DiskCache.load(context) }
        if (cached != null && universe == null) {
            universe = cached.universe
            scanner = cached.scanner
            staleCache = true
            if (cached.scanner != null) {
                computeTopPicks(cached.universe, cached.scanner)
            }
        }
        loadAll()
    }

    // Liquidation feeds run only while the app is open.
    val watchSymbols = universe?.watchlistSymbols.orEmpty()
    DisposableEffect(watchSymbols) {
        LiquidationFeed.start(watchSymbols)
        onDispose { LiquidationFeed.stop() }
    }

    // Scanner (and scores) auto-refresh every 3 minutes while
    // Özet or Yakala is open; switching between them keeps the countdown.
    val autoRefresh = tab == 0 || tab == 2
    LaunchedEffect(autoRefresh) {
        if (!autoRefresh) {
            nextRefreshSec = null
            return@LaunchedEffect
        }
        while (true) {
            var remaining = 180
            while (remaining > 0) {
                nextRefreshSec = remaining
                delay(1000)
                remaining--
            }
            loadScannerOnly()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Compact header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Pump Dump Analiz",
                        fontSize = 20.sp, fontWeight = FontWeight.Bold
                    )
                    val u = universe
                    val timeText = if (u != null) {
                        val fmt = SimpleDateFormat("HH:mm", Locale("tr"))
                        "Kaynak: ${BinanceApi.activeSource} • ${u.scannedCount} coin • " +
                            fmt.format(Date(u.loadedAtMs)) +
                            if (staleCache && loading) " (önbellek, yenileniyor)" else ""
                    } else {
                        "Binance Futures verisi yükleniyor"
                    }
                    Text(
                        timeText, fontSize = 12.sp, color = Muted,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = { loadAll() },
                    enabled = !loading,
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Text(if (loading) "Yükleniyor" else "Yenile", fontSize = 13.sp)
                }
            }

            // Brake reminder, one slim line
            Text(
                "Fren: 10\$ risk • günlük -50\$ stop • +50\$'de dur — istatistik, garanti değil",
                fontSize = 11.sp,
                color = Amber,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            progress?.let { (done, total) ->
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { if (total == 0) 0f else done.toFloat() / total },
                    color = Accent,
                    trackColor = BorderColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                )
                Text(
                    "Tüm coinler yükleniyor: $done / $total",
                    color = Muted, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            val u = universe
            if (error != null && u != null && tab != 5) {
                Text(
                    error ?: "",
                    color = Red, fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                when {
                    tab == 5 -> OtherScreen(u, settings) { applySettings(it) }
                    u == null && error != null && !loading -> {
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                "Veri alınamadı",
                                fontWeight = FontWeight.Bold, color = Red
                            )
                            Spacer(Modifier.height(8.dp))
                            Text(error ?: "", color = Muted)
                            Spacer(Modifier.height(12.dp))
                            Button(onClick = { loadAll() }) { Text("Tekrar dene") }
                        }
                    }
                    u == null -> {
                        Column(
                            modifier = Modifier.align(Alignment.Center),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            CircularProgressIndicator(color = Accent)
                            Spacer(Modifier.height(12.dp))
                            Text("Tüm coinlerin verisi çekiliyor…", color = Muted)
                        }
                    }
                    else -> when (tab) {
                        0 -> DashboardScreen(
                            universe = u,
                            scanner = scanner,
                            scanning = scanning,
                            topPicks = topPicks,
                            picksLoading = picksLoading,
                            picksError = picksError,
                            newListings = newListings,
                            statusFlags = statusFlags,
                            nextRefreshSec = { nextRefreshSec }
                        ) { symbol ->
                            selected = u.stats.firstOrNull { it.symbol == symbol }
                        }
                        1 -> ScalpScreen(
                            universe = u,
                            scanner = scanner,
                            topPicks = topPicks,
                            settings = settings
                        ) { symbol ->
                            selected = u.stats.firstOrNull { it.symbol == symbol }
                        }
                        2 -> ScannerScreen(
                            scanner = scanner,
                            scanning = scanning,
                            newListings = newListings,
                            statusFlags = statusFlags,
                            nextRefreshSec = { nextRefreshSec }
                        ) { symbol ->
                            selected = u.stats.firstOrNull { it.symbol == symbol }
                        }
                        3 -> WatchlistScreen(u, settings, { applySettings(it) }) {
                            selected = it
                        }
                        else -> CatalogScreen(u, settings.pumpThresholdPct) {
                            selected = it
                        }
                    }
                }
            }

            val destinations = remember { listOf(
                "⌂" to "Özet",
                "⚡" to "Scalp",
                "◎" to "Yakala",
                "★" to "Takip",
                "▦" to "Katalog",
                "⚙" to "Diğer"
            ) }
            NavigationBar(containerColor = CardBg) {
                destinations.forEachIndexed { index, (glyph, label) ->
                    NavigationBarItem(
                        selected = tab == index,
                        onClick = { tab = index },
                        icon = { Text(glyph, fontSize = 18.sp) },
                        label = { Text(label, fontSize = 11.sp) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Accent,
                            selectedTextColor = Accent,
                            unselectedIconColor = Muted,
                            unselectedTextColor = Muted,
                            indicatorColor = Accent.copy(alpha = 0.15f)
                        )
                    )
                }
            }
        }

        // Coin detail overlays everything, including the bottom bar.
        selected?.let { coin ->
            val pick = topPicks?.let { picks ->
                (picks.dipLongs + picks.tepeShorts)
                    .firstOrNull { it.symbol == coin.symbol }
            }
            CoinDetailScreen(
                coin = coin,
                pick = pick,
                onClose = { selected = null }
            )
        }
    }
}
