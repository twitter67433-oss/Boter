package com.onur.pumpdump

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

// ---------- formatting ----------

fun fmtPrice(v: Double): String = when {
    v >= 1000 -> String.format(Locale.US, "%,.0f", v)
    v >= 1 -> String.format(Locale.US, "%.3f", v)
    v >= 0.01 -> String.format(Locale.US, "%.4f", v)
    else -> String.format(Locale.US, "%.6f", v)
}

fun fmtPct(v: Double): String =
    (if (v > 0) "+" else "") + String.format(Locale.US, "%.1f", v) + "%"

fun fmtDate(ms: Long): String =
    SimpleDateFormat("dd.MM.yyyy", Locale("tr")).format(Date(ms))

fun fmtDateTime(ms: Long): String =
    SimpleDateFormat("dd.MM HH:mm", Locale("tr")).format(Date(ms))

fun baseName(symbol: String): String =
    symbol.removeSuffix("USDT").removePrefix("1000")

// ---------- shared UI ----------

@Composable
fun CardBox(onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    var modifier = Modifier
        .fillMaxWidth()
        .padding(horizontal = 12.dp, vertical = 5.dp)
        .background(CardBg, RoundedCornerShape(10.dp))
    if (onClick != null) modifier = modifier.clickable { onClick() }
    Box(modifier = modifier.padding(14.dp)) {
        Column { content() }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = Accent,
        modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 4.dp)
    )
}

@Composable
fun EmptyText(text: String) {
    Text(text, color = Muted, fontSize = 14.sp, modifier = Modifier.padding(16.dp))
}

@Composable
fun StatLine(label: String, value: String, valueColor: Color = Color.White) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(label, color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ---------- Yakala (scanner) ----------

@Composable
fun ScannerScreen(
    scanner: Repository.Scanner?,
    scanning: Boolean,
    onCoin: (String) -> Unit
) {
    if (scanner == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Accent)
                Spacer(Modifier.height(10.dp))
                Text(if (scanning) "Tarama yapılıyor…" else "Tarayıcı hazır değil", color = Muted)
            }
        }
        return
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item {
            Text(
                "${scanner.scannedCount} coin tarandı • ${fmtDateTime(scanner.loadedAtMs)}",
                color = Muted, fontSize = 12.sp,
                modifier = Modifier.padding(start = 16.dp, top = 10.dp)
            )
        }

        item { SectionTitle("Erken yükseliş (gece başlayıp yavaş çıkanlar)") }
        if (scanner.early.isEmpty()) {
            item { EmptyText("Şu an kriterlere uyan erken yükseliş yok.") }
        }
        items(scanner.early) { c ->
            CardBox(onClick = { onCoin(c.symbol) }) {
                Row {
                    Text(baseName(c.symbol), fontWeight = FontWeight.Bold, fontSize = 17.sp,
                        modifier = Modifier.weight(1f))
                    Text(fmtPct(c.change8hPct) + " / 8s", color = Green, fontWeight = FontWeight.Bold)
                }
                StatLine("Fiyat", fmtPrice(c.price))
                StatLine("Yeşil saat oranı", "%" + (c.greenRatio * 100).toInt())
                StatLine("Hacim oranı", String.format(Locale.US, "%.2fx", c.volumeRatio))
                StatLine(
                    "Yükseliş başlangıcı",
                    fmtDateTime(c.riseStartTime) + if (c.nightStart) " (gece)" else ""
                )
                StatLine("+%15 hedef", fmtPrice(c.target15Price), Green)
                StatLine("Geçersizlik (orta nokta)", fmtPrice(c.invalidationPrice), Red)
                StatLine("Skor", c.score.toString() + " / 7")
            }
        }

        item { SectionTitle("SHORT adayları (şişmiş pump)") }
        if (scanner.shorts.isEmpty()) {
            item { EmptyText("Şu an 24s +%35 ve RSI 85 üstü coin yok.") }
        }
        items(scanner.shorts) { c ->
            CardBox(onClick = { onCoin(c.symbol) }) {
                Row {
                    Text(baseName(c.symbol), fontWeight = FontWeight.Bold, fontSize = 17.sp,
                        modifier = Modifier.weight(1f))
                    Text(fmtPct(c.change24hPct) + " / 24s", color = Green, fontWeight = FontWeight.Bold)
                }
                StatLine("Fiyat", fmtPrice(c.price))
                StatLine("RSI (1s)", String.format(Locale.US, "%.1f", c.rsi1h), Red)
                StatLine("EMA25 mesafesi", fmtPct(c.ema25DistancePct))
                StatLine("EMA7 / EMA25", fmtPrice(c.ema7) + " / " + fmtPrice(c.ema25))
                StatLine(
                    "Funding",
                    c.fundingPct?.let { fmtPct(it) } ?: "veri yok",
                    if ((c.fundingPct ?: 0.0) > 0.03) Red else Color.White
                )
                StatLine("OI değişimi 24s", c.oiChange24hPct?.let { fmtPct(it) } ?: "veri yok")
                StatLine(
                    "Tetik (1s EMA7 altı kapanış)",
                    if (c.exhaustionTrigger) "VAR" else "yok, squeeze riski",
                    if (c.exhaustionTrigger) Green else Red
                )
                StatLine("Skor", c.score.toString() + " / 8")
            }
        }

        item { SectionTitle("DİP LONG izleme (dump sonrası taban)") }
        if (scanner.dips.isEmpty()) {
            item { EmptyText("Taban yapan çökmüş coin yok.") }
        }
        items(scanner.dips) { c ->
            CardBox(onClick = { onCoin(c.symbol) }) {
                Row {
                    Text(baseName(c.symbol), fontWeight = FontWeight.Bold, fontSize = 17.sp,
                        modifier = Modifier.weight(1f))
                    Text(fmtPct(c.dropFromHighPct), color = Red, fontWeight = FontWeight.Bold)
                }
                StatLine("Fiyat", fmtPrice(c.price))
                StatLine("14 gün aralık genişliği", fmtPct(c.range14dPct))
                StatLine("Dip süpürme (son 7g)", if (c.sweptLowRecently) "var" else "yok")
                StatLine("Skor", c.score.toString() + " / 5")
            }
        }

        item { SectionTitle("İğne avı (15dk tepe süpürme)") }
        if (scanner.wicks.isEmpty()) {
            item { EmptyText("Yatay + uzun iğne deseni bulunamadı.") }
        }
        items(scanner.wicks) { c ->
            CardBox(onClick = { onCoin(c.symbol) }) {
                Row {
                    Text(baseName(c.symbol), fontWeight = FontWeight.Bold, fontSize = 17.sp,
                        modifier = Modifier.weight(1f))
                    Text(c.repeatCount.toString() + " iğne", color = Accent,
                        fontWeight = FontWeight.Bold)
                }
                StatLine("Yatay fiyat", fmtPrice(c.rangePrice))
                StatLine("İğne tepesi", fmtPrice(c.wickHigh) + " (" + fmtPct(c.wickPct) + ")", Red)
                StatLine("Son iğne", fmtDateTime(c.lastWickTime))
                StatLine(
                    "10\$ riskle pozisyon",
                    String.format(Locale.US, "%,.0f\$", c.positionFor10UsdRisk)
                )
                Text(
                    "Uyarı: iğne gelmeden short açarsan iğne seni likide edebilir. Kapanış yataya dönmeden işlem yok.",
                    color = Red, fontSize = 12.sp
                )
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------- Takip ----------

@Composable
fun WatchlistScreen(universe: Repository.Universe, onCoin: (CoinStats) -> Unit) {
    val watchStats = universe.watchlistSymbols.mapNotNull { symbol ->
        universe.stats.firstOrNull { it.symbol == symbol }
    }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionTitle("Takip listem") }
        if (universe.missingWatchlist.isNotEmpty()) {
            item {
                EmptyText(
                    "Binance Futures'ta bulunamadı: " +
                        universe.missingWatchlist.joinToString(", ")
                )
            }
        }
        items(watchStats) { coin -> CoinSummaryCard(coin) { onCoin(coin) } }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun CoinSummaryCard(coin: CoinStats, onClick: () -> Unit) {
    CardBox(onClick = onClick) {
        Row {
            Text(baseName(coin.symbol), fontWeight = FontWeight.Bold, fontSize = 17.sp,
                modifier = Modifier.weight(1f))
            val ch = coin.ticker?.change24hPct ?: 0.0
            Text(fmtPct(ch) + " / 24s", color = if (ch >= 0) Green else Red,
                fontWeight = FontWeight.Bold)
        }
        StatLine("Fiyat", fmtPrice(coin.ticker?.lastPrice ?: coin.daily.lastOrNull()?.close ?: 0.0))
        StatLine("Pump sayısı (1y, %50+)", coin.pumps.size.toString())
        StatLine("Ortalama pump", fmtPct(coin.avgGainPct), Green)
        StatLine(
            "Ortalama dump süresi",
            coin.avgDumpDays?.let { String.format(Locale.US, "%.1f gün", it) } ?: "henüz yok"
        )
        StatLine(
            "Döngü aralığı",
            coin.cycleDays?.let { String.format(Locale.US, "%.1f gün", it) } ?: "yetersiz veri"
        )
        StatLine("SL süpürme (1y)", coin.sweepCount.toString())
    }
}

// ---------- Çökmüş ----------

@Composable
fun CrashedScreen(universe: Repository.Universe, onCoin: (String) -> Unit) {
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionTitle("Çökmüş coinler (zirveden %80+ düşüş)") }
        if (universe.crashed.isEmpty()) {
            item { EmptyText("Bu kriterde coin yok.") }
        }
        items(universe.crashed) { c ->
            CardBox(onClick = { onCoin(c.symbol) }) {
                Row {
                    Text(baseName(c.symbol), fontWeight = FontWeight.Bold, fontSize = 17.sp,
                        modifier = Modifier.weight(1f))
                    Text(fmtPct(c.dropPct), color = Red, fontWeight = FontWeight.Bold)
                }
                StatLine("Zirve", fmtPrice(c.highPrice) + " • " + fmtDate(c.highTime))
                StatLine("Şimdiki fiyat", fmtPrice(c.currentPrice))
                StatLine(
                    "Önceki çıkış",
                    String.format(Locale.US, "%.1fx", c.runUpMultiple), Green
                )
                StatLine("Zirveden beri", c.daysSincePeak.toString() + " gün")
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------- Döngü ----------

@Composable
fun CycleScreen(universe: Repository.Universe, onCoin: (CoinStats) -> Unit) {
    var sortMode by remember { mutableStateOf(0) }
    val sorted = when (sortMode) {
        0 -> universe.stats.sortedByDescending { it.pumps.size }
        1 -> universe.stats.filter { it.cycleDays != null }.sortedBy { it.cycleDays }
        else -> universe.stats.filter { it.avgDumpDays != null }.sortedBy { it.avgDumpDays }
    }
    val sortLabels = listOf("En çok pump", "En kısa döngü", "En hızlı dump")
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionTitle("Pump/dump döngüsü (son 1 yıl, %50+ pump)") }
        item {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                sortLabels.forEachIndexed { index, label ->
                    Button(
                        onClick = { sortMode = index },
                        enabled = sortMode != index
                    ) { Text(label, fontSize = 12.sp) }
                }
            }
        }
        items(sorted) { coin -> CoinSummaryCard(coin) { onCoin(coin) } }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------- Coin detail + pro panel ----------

@Composable
fun CoinDetailScreen(coin: CoinStats, onClose: () -> Unit) {
    var pro by remember(coin.symbol) { mutableStateOf<ProPanel?>(null) }
    var proError by remember(coin.symbol) { mutableStateOf<String?>(null) }
    LaunchedEffect(coin.symbol) {
        try {
            pro = Repository.loadProPanel(coin.symbol, coin.daily)
        } catch (e: Exception) {
            proError = e.message
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Bg)
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(baseName(coin.symbol), fontSize = 24.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f))
            Button(onClick = onClose) { Text("Kapat") }
        }
        val ch = coin.ticker?.change24hPct ?: 0.0
        Text(
            fmtPrice(coin.ticker?.lastPrice ?: 0.0) + "  " + fmtPct(ch) + " / 24s",
            color = if (ch >= 0) Green else Red, fontSize = 16.sp
        )
        Spacer(Modifier.height(12.dp))
        PriceChart(coin.daily, coin.pumps)
        Spacer(Modifier.height(16.dp))

        SectionTitle("Döngü istatistiği")
        StatLine("Pump sayısı (1y)", coin.pumps.size.toString())
        StatLine("Ortalama pump", fmtPct(coin.avgGainPct), Green)
        StatLine(
            "Ortalama dump süresi",
            coin.avgDumpDays?.let { String.format(Locale.US, "%.1f gün", it) } ?: "henüz yok"
        )
        StatLine(
            "Döngü aralığı",
            coin.cycleDays?.let { String.format(Locale.US, "%.1f gün", it) } ?: "yetersiz veri"
        )
        StatLine("SL süpürme (1y)", coin.sweepCount.toString())
        coin.lastSweepTime?.let { StatLine("Son süpürme", fmtDate(it)) }

        SectionTitle("Pro panel")
        val p = pro
        when {
            proError != null -> EmptyText("Pro veri alınamadı: $proError")
            p == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(color = Accent)
                Text("  Yükleniyor…", color = Muted)
            }
            else -> {
                p.timeframes.forEach { tf ->
                    StatLine(
                        tf.label + " trend / RSI",
                        tf.trend + " / " + String.format(Locale.US, "%.0f", tf.rsi),
                        when {
                            tf.rsi >= 85 -> Red
                            tf.rsi <= 20 -> Green
                            else -> Color.White
                        }
                    )
                }
                StatLine("Funding", p.fundingPct?.let { fmtPct(it) } ?: "veri yok")
                StatLine("OI değişimi 24s", p.oiChange24hPct?.let { fmtPct(it) } ?: "veri yok")
                StatLine(
                    "Long/Short oranı",
                    p.longShortRatio?.let { String.format(Locale.US, "%.2f", it) } ?: "veri yok"
                )
                StatLine("1y zirve", p.high1y?.let { fmtPrice(it) } ?: "veri yok")
                StatLine("1y dip", p.low1y?.let { fmtPrice(it) } ?: "veri yok")
            }
        }

        SectionTitle("Pump olayları")
        if (coin.pumps.isEmpty()) EmptyText("Son 1 yılda %50+ pump yok.")
        coin.pumps.reversed().forEach { event ->
            CardBox {
                StatLine("Başlangıç", fmtDate(event.startTime) + " • " + fmtPrice(event.startPrice))
                StatLine("Zirve", fmtDate(event.peakTime) + " • " + fmtPrice(event.peakPrice))
                StatLine("Yükseliş", fmtPct(event.gainPct) + " (" + event.daysToPeak + " gün)", Green)
                StatLine(
                    "Dump (-%30)",
                    event.dumpDays?.let { it.toString() + " gün sonra" } ?: "henüz yok",
                    Red
                )
                StatLine("En kötü düşüş (60g)", fmtPct(event.maxDropPct), Red)
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
fun PriceChart(daily: List<Candle>, pumps: List<PumpEvent>) {
    if (daily.size < 2) return
    val closes = daily.map { it.close }
    val minV = closes.min()
    val maxV = closes.max()
    val range = if (abs(maxV - minV) < 1e-12) 1.0 else maxV - minV
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(180.dp)
            .background(CardBg, RoundedCornerShape(10.dp))
            .padding(8.dp)
    ) {
        val w = size.width
        val h = size.height
        fun x(i: Int) = w * i / (closes.size - 1)
        fun y(v: Double) = (h - ((v - minV) / range * h).toFloat())
        val path = Path()
        closes.forEachIndexed { i, v ->
            if (i == 0) path.moveTo(x(i), y(v)) else path.lineTo(x(i), y(v))
        }
        drawPath(path, color = Accent, style = Stroke(width = 2.5f))
        // Pump peaks as red dots.
        val timeToIndex = daily.withIndex().associate { it.value.openTime to it.index }
        pumps.forEach { event ->
            val idx = timeToIndex[event.peakTime]
            if (idx != null) {
                drawCircle(Red, radius = 5f, center = Offset(x(idx), y(closes[idx])))
            }
        }
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(fmtDate(daily.first().openTime), color = Muted, fontSize = 11.sp,
            modifier = Modifier.weight(1f))
        Text("kırmızı nokta = pump zirvesi", color = Muted, fontSize = 11.sp)
        Text(fmtDate(daily.last().openTime), color = Muted, fontSize = 11.sp)
    }
}
