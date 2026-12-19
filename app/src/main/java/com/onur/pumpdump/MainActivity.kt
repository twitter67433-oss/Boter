package com.onur.pumpdump

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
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
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var universe by remember { mutableStateOf<Repository.Universe?>(null) }
    var scanner by remember { mutableStateOf<Repository.Scanner?>(null) }
    var loading by remember { mutableStateOf(false) }
    var scanning by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var selected by remember { mutableStateOf<CoinStats?>(null) }

    fun loadAll() {
        if (loading) return
        loading = true
        error = null
        scope.launch {
            try {
                val u = Repository.loadUniverse()
                universe = u
                scanning = true
                try {
                    scanner = Repository.loadScanner(u)
                } catch (e: Exception) {
                    error = "Tarayıcı yüklenemedi: ${e.message}"
                } finally {
                    scanning = false
                }
            } catch (e: Exception) {
                error = e.message ?: "Bilinmeyen hata"
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(Unit) { loadAll() }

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
                    "Kaynak: ${BinanceApi.activeSource} • ${u.scannedCount} coin • ${fmt.format(Date(u.loadedAtMs))}"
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
        Spacer(Modifier.height(8.dp))

        val tabs = listOf("Yakala", "Takip", "Çökmüş", "Döngü")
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
                loading && u == null -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        CircularProgressIndicator(color = Accent)
                        Spacer(Modifier.height(12.dp))
                        Text("100 coin × 365 günlük veri çekiliyor…", color = Muted)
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
                        0 -> ScannerScreen(scanner, scanning) { symbol ->
                            selected = u.stats.firstOrNull { it.symbol == symbol }
                        }
                        1 -> WatchlistScreen(u) { selected = it }
                        2 -> CrashedScreen(u) { symbol ->
                            selected = u.stats.firstOrNull { it.symbol == symbol }
                        }
                        else -> CycleScreen(u) { selected = it }
                    }
                }
            }

            selected?.let { coin ->
                CoinDetailScreen(coin = coin, onClose = { selected = null })
            }
        }
    }
}
