package com.onur.pumpdump

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.launch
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
    newListings: List<NewListing> = emptyList(),
    statusFlags: List<String> = emptyList(),
    nextRefreshSec: Int? = null,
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
                "${scanner.scannedCount} coin tarandı, ${scanner.detailedCount} coin detaylı • " +
                    "son güncelleme ${fmtDateTime(scanner.loadedAtMs)}" +
                    (nextRefreshSec?.let { " • sonraki yenileme ${it}sn" } ?: ""),
                color = Muted, fontSize = 12.sp,
                modifier = Modifier.padding(start = 16.dp, top = 10.dp)
            )
        }

        item {
            val mood = scanner.mood
            CardBox {
                Text("Piyasa havası", fontWeight = FontWeight.Bold, color = Accent)
                if (mood == null) {
                    Text("veri yok", color = Muted, fontSize = 13.sp)
                } else {
                    StatLine(
                        "BTC dominansı (CoinGecko)",
                        mood.btcDominancePct?.let {
                            String.format(Locale.US, "%%%.1f", it)
                        } ?: "veri yok"
                    )
                    StatLine(
                        "Korku/Açgözlülük (alternative.me)",
                        if (mood.fearGreed != null) {
                            mood.fearGreed.toString() + " • " + (mood.fearGreedLabel ?: "")
                        } else "veri yok"
                    )
                    StatLine(
                        "BTC 24s (Binance)",
                        mood.btcChange24hPct?.let { fmtPct(it) } ?: "veri yok",
                        if ((mood.btcChange24hPct ?: 0.0) >= 0) Green else Red
                    )
                }
            }
        }

        item { SectionTitle("Fonlama aşırılıkları (tüm coinler)") }
        if (scanner.fundingExtremes.isEmpty()) {
            item { EmptyText("Funding verisi yok.") }
        }
        items(scanner.fundingExtremes) { f ->
            CardBox(onClick = { onCoin(f.symbol) }) {
                Row {
                    Text(baseName(f.symbol), fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        modifier = Modifier.weight(1f))
                    Text(
                        fmtPct(f.fundingPct),
                        color = if (f.fundingPct >= 0) Red else Green,
                        fontWeight = FontWeight.Bold
                    )
                }
                StatLine(
                    "Yorum",
                    when {
                        f.fundingPct >= 0.05 -> "kalabalık long, squeeze/dump yakıtı"
                        f.fundingPct > 0 -> "longlar ödüyor"
                        f.fundingPct <= -0.05 -> "kalabalık short, short squeeze yakıtı"
                        else -> "shortlar ödüyor"
                    }
                )
                StatLine("24s değişim", fmtPct(f.change24hPct))
            }
        }

        item { SectionTitle("Hacim patlaması radarı (1s hacim ≥3x)") }
        item {
            EmptyText(
                "${scanner.scannedCount} coin ön tarandı, ${scanner.detailedCount} coin detaylı bakıldı."
            )
        }
        if (scanner.volumeSpikes.isEmpty()) {
            item { EmptyText("Şu an 3x üstü hacim patlaması yok.") }
        }
        items(scanner.volumeSpikes) { v ->
            CardBox(onClick = { onCoin(v.symbol) }) {
                Row {
                    Text(baseName(v.symbol), fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        modifier = Modifier.weight(1f))
                    Text(
                        String.format(Locale.US, "%.1fx", v.ratio),
                        color = Accent, fontWeight = FontWeight.Bold
                    )
                }
                StatLine("Fiyat", fmtPrice(v.price))
                StatLine(
                    "Son 1s değişim", fmtPct(v.change1hPct),
                    if (v.change1hPct >= 0) Green else Red
                )
            }
        }

        item { SectionTitle("Volatilite sıkışması (4s Bollinger)") }
        item {
            EmptyText(
                "${scanner.scannedCount} coin ön tarandı, sıkışma detaylı alt kümede bakıldı. " +
                    "Düşük yüzdelik = dar bant, sert hareket öncesi olabilir."
            )
        }
        if (scanner.squeezes.isEmpty()) {
            item { EmptyText("Dar bantta sıkışan coin yok.") }
        }
        items(scanner.squeezes) { c ->
            CardBox(onClick = { onCoin(c.symbol) }) {
                Row {
                    Text(baseName(c.symbol), fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        modifier = Modifier.weight(1f))
                    Text(
                        "%" + String.format(Locale.US, "%.0f", c.bandwidthPercentile) +
                            " yüzdelik",
                        color = Accent, fontWeight = FontWeight.Bold
                    )
                }
                StatLine("Fiyat", fmtPrice(c.price))
                StatLine("Trend (4s)", c.trend)
                StatLine(
                    "Hacim oranı",
                    String.format(Locale.US, "%.2fx", c.volumeRatio)
                )
            }
        }

        item { SectionTitle("Emir defteri duvarları (±%5)") }
        item {
            EmptyText("Duvarlar sahte olabilir, emir her an iptal edilebilir.")
        }
        if (scanner.depthWalls.isEmpty()) {
            item { EmptyText("Duvar verisi yok.") }
        }
        items(scanner.depthWalls) { w ->
            CardBox(onClick = { onCoin(w.symbol) }) {
                Text(baseName(w.symbol), fontWeight = FontWeight.Bold, fontSize = 15.sp)
                StatLine(
                    "Alış duvarı",
                    if (w.bidWallPrice != null) {
                        fmtPrice(w.bidWallPrice) + " (" +
                            fmtPct(w.bidDistancePct ?: 0.0) + ", " +
                            String.format(Locale.US, "%,.0f$", w.bidWallUsd) + ")"
                    } else "yok",
                    Green
                )
                StatLine(
                    "Satış duvarı",
                    if (w.askWallPrice != null) {
                        fmtPrice(w.askWallPrice) + " (" +
                            fmtPct(w.askDistancePct ?: 0.0) + ", " +
                            String.format(Locale.US, "%,.0f$", w.askWallUsd) + ")"
                    } else "yok",
                    Red
                )
            }
        }

        item { SectionTitle("Long/Short oranı aşırılıkları") }
        if (scanner.lsExtremes.isEmpty()) {
            item { EmptyText("Long/short verisi yok.") }
        }
        items(scanner.lsExtremes) { e ->
            CardBox(onClick = { onCoin(e.symbol) }) {
                Row {
                    Text(baseName(e.symbol), fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        modifier = Modifier.weight(1f))
                    Text(
                        String.format(Locale.US, "%.2f", e.ratio),
                        color = if (e.ratio >= 1) Red else Green,
                        fontWeight = FontWeight.Bold
                    )
                }
                StatLine(
                    "Yorum",
                    when {
                        e.ratio >= 2.0 -> "hesapların çoğu long, kalabalık long"
                        e.ratio > 1.0 -> "long ağırlıklı"
                        e.ratio <= 0.5 -> "hesapların çoğu short, kalabalık short"
                        else -> "short ağırlıklı"
                    }
                )
                StatLine("24s değişim", fmtPct(e.change24hPct))
            }
        }

        if (newListings.isNotEmpty() || statusFlags.isNotEmpty()) {
            item { SectionTitle("Yeni listelenenler / durum değişimi") }
            item {
                EmptyText(
                    "exchangeInfo karşılaştırmasından tespit edildi, resmi duyuru değil."
                )
            }
            items(newListings) { listing ->
                CardBox(onClick = { onCoin(listing.symbol) }) {
                    Row {
                        Text(baseName(listing.symbol), fontWeight = FontWeight.Bold,
                            fontSize = 16.sp, modifier = Modifier.weight(1f))
                        Text("YENİ", color = Green, fontWeight = FontWeight.Bold)
                    }
                    StatLine("İlk görülme", fmtDateTime(listing.firstSeenMs))
                }
            }
            items(statusFlags) { flag ->
                CardBox { Text(flag, color = Red, fontSize = 13.sp) }
            }
        }

        item { SectionTitle("Likidasyonlar (gerçek akış)") }
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Text(
                    "Binance/Bybit/OKX herkese açık akışı • ${LiquidationFeed.status}",
                    color = Muted, fontSize = 12.sp
                )
                val tops = LiquidationFeed.topSymbols()
                if (tops.isNotEmpty()) {
                    Text(
                        "Son 1s en çok likide: " + tops.joinToString("  ") {
                            baseName(it.first) + " " +
                                String.format(Locale.US, "%,.0f$", it.second)
                        },
                        color = Accent, fontSize = 12.sp
                    )
                }
            }
        }
        val liqEvents = LiquidationFeed.recent(15)
        if (liqEvents.isEmpty()) {
            item { EmptyText("Henüz likidasyon baskısı gelmedi veya akış bağlanamadı.") }
        }
        items(liqEvents) { e ->
            CardBox(onClick = { onCoin(e.symbol) }) {
                Row {
                    Text(baseName(e.symbol), fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        modifier = Modifier.weight(1f))
                    Text(
                        String.format(Locale.US, "%,.0f$", e.quoteValue),
                        color = if (e.longLiquidated) Red else Green,
                        fontWeight = FontWeight.Bold
                    )
                }
                StatLine(
                    if (e.longLiquidated) "LONG likide" else "SHORT likide",
                    e.exchange + " • " + fmtPrice(e.price) + " • " + fmtDateTime(e.timeMs)
                )
            }
        }

        item { SectionTitle("Balina hareketleri (son 1s büyük işlemler)") }
        if (scanner.whales.isEmpty()) {
            item { EmptyText("Eşik üstü büyük işlem yok veya veri yok.") }
        }
        items(scanner.whales.take(20)) { w ->
            CardBox(onClick = { onCoin(w.symbol) }) {
                Row {
                    Text(baseName(w.symbol), fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        modifier = Modifier.weight(1f))
                    Text(
                        (if (w.buy) "ALIM " else "SATIM ") +
                            String.format(Locale.US, "%,.0f$", w.quoteValue),
                        color = if (w.buy) Green else Red,
                        fontWeight = FontWeight.Bold
                    )
                }
                StatLine("Fiyat / saat", fmtPrice(w.price) + " • " + fmtDateTime(w.timeMs))
            }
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
fun WatchlistScreen(
    universe: Repository.Universe,
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit,
    onCoin: (CoinStats) -> Unit
) {
    val watchStats = universe.watchlistSymbols.mapNotNull { symbol ->
        universe.stats.firstOrNull { it.symbol == symbol }
    }
    var newSymbol by remember { mutableStateOf("") }
    var addError by remember { mutableStateOf<String?>(null) }
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionTitle("Takip listem") }
        item {
            Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(
                        value = newSymbol,
                        onValueChange = { newSymbol = it.uppercase() },
                        label = { Text("Coin ekle (örn. PEPE)") },
                        singleLine = true,
                        modifier = Modifier.weight(1f)
                    )
                    Button(
                        onClick = {
                            val name = newSymbol.trim().uppercase()
                                .removeSuffix("USDT").removePrefix("1000")
                            val exists = name + "USDT" in universe.allSymbols ||
                                "1000" + name + "USDT" in universe.allSymbols
                            when {
                                name.isEmpty() -> addError = "Coin adı yaz."
                                !exists -> addError =
                                    "$name Binance Futures USDT perpetual listesinde yok."
                                name in settings.watchlistNames ->
                                    addError = "$name zaten listede."
                                else -> {
                                    addError = null
                                    newSymbol = ""
                                    onSettingsChange(
                                        settings.copy(
                                            watchlistNames = settings.watchlistNames + name
                                        )
                                    )
                                }
                            }
                        },
                        modifier = Modifier.padding(start = 8.dp)
                    ) { Text("Ekle") }
                }
                addError?.let { Text(it, color = Red, fontSize = 12.sp) }
            }
        }
        if (universe.missingWatchlist.isNotEmpty()) {
            item {
                EmptyText(
                    "Binance Futures'ta bulunamadı: " +
                        universe.missingWatchlist.joinToString(", ")
                )
            }
        }
        items(watchStats) { coin ->
            Column {
                CoinSummaryCard(coin) { onCoin(coin) }
                TextButton(
                    onClick = {
                        onSettingsChange(
                            settings.copy(
                                watchlistNames = settings.watchlistNames - baseName(coin.symbol)
                            )
                        )
                    },
                    modifier = Modifier.padding(start = 12.dp)
                ) { Text(baseName(coin.symbol) + " takipten çıkar", color = Red, fontSize = 12.sp) }
            }
        }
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
        StatLine("Pump sayısı", coin.pumps.size.toString())
        if (coin.historyDays < 340) {
            StatLine("Geçmiş", coin.historyDays.toString() + " gün (yeni listelenmiş)", Accent)
        }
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
                if (c.historyDays < 340) {
                    StatLine("Geçmiş", c.historyDays.toString() + " gün (yeni)", Accent)
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

// ---------- Döngü ----------

@Composable
fun CycleScreen(universe: Repository.Universe, pumpThresholdPct: Double, onCoin: (CoinStats) -> Unit) {
    var sortMode by remember { mutableStateOf(0) }
    val sorted = when (sortMode) {
        0 -> universe.stats.sortedByDescending { it.pumps.size }
        1 -> universe.stats.filter { it.cycleDays != null }.sortedBy { it.cycleDays }
        else -> universe.stats.filter { it.avgDumpDays != null }.sortedBy { it.avgDumpDays }
    }
    val sortLabels = listOf("En çok pump", "En kısa döngü", "En hızlı dump")
    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionTitle("Isı haritası (tüm coinler, 24s %)") }
        item { HeatMap(universe.stats, onCoin) }
        item { SectionTitle("Pump/dump döngüsü (tüm coinler, %" + pumpThresholdPct.toInt() + "+ pump)") }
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
    var daily by remember(coin.symbol) { mutableStateOf(coin.daily) }
    LaunchedEffect(coin.symbol) {
        try {
            // Cached summaries have no candles; refetch on open.
            if (daily.size < 14) {
                daily = BinanceApi.klines(coin.symbol, "1d", 365)
            }
            pro = Repository.loadProPanel(coin.symbol, daily)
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
        CandleChart(daily, coin.pumps)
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

        SectionTitle("Likidasyonlar (gerçek akış, son 1s)")
        Text(
            "Binance/Bybit/OKX akışı • ${LiquidationFeed.status}",
            color = Muted, fontSize = 12.sp
        )
        val agg = LiquidationFeed.aggregate(coin.symbol)
        if (agg.longQuote1h == 0.0 && agg.shortQuote1h == 0.0) {
            EmptyText("Bu coin için son 1 saatte akıştan likidasyon gelmedi.")
        } else {
            StatLine(
                "Long likide",
                String.format(Locale.US, "%,.0f$", agg.longQuote1h), Red
            )
            StatLine(
                "Short likide",
                String.format(Locale.US, "%,.0f$", agg.shortQuote1h), Green
            )
            agg.biggest?.let { b ->
                StatLine(
                    "En büyük tek likidasyon",
                    String.format(Locale.US, "%,.0f$", b.quoteValue) +
                        " (" + b.exchange + ", " + fmtPrice(b.price) + ")"
                )
            }
            agg.clusters.forEach { (clusterPrice, total) ->
                StatLine(
                    "Yoğunluk bölgesi " + fmtPrice(clusterPrice),
                    String.format(Locale.US, "%,.0f$", total), Accent
                )
            }
        }

        SectionTitle("Tahmini likidasyon bölgeleri")
        Text(
            "Tahmini bölge, gerçek likidasyon haritası değil. Salınım tepe/dipleri, " +
                "yuvarlak sayılar ve EMA/VWAP'tan tahmin edilir.",
            color = Muted, fontSize = 12.sp
        )
        val zones = pro?.liqZones.orEmpty()
        if (zones.isEmpty()) {
            EmptyText("Bölge hesaplanamadı veya pro panel yükleniyor.")
        }
        zones.forEach { z ->
            StatLine(
                (if (z.above) "Üst " else "Alt ") + fmtPrice(z.price) +
                    " (" + "★".repeat(z.strength) + ")",
                fmtPct(z.distancePct) + " • " + z.reason,
                if (z.above) Green else Red
            )
        }

        SectionTitle("Balina hareketleri (son 1s)")
        val whaleList = pro?.whales.orEmpty()
        if (whaleList.isEmpty()) {
            EmptyText("Eşik üstü büyük işlem yok veya veri yok.")
        } else {
            StatLine(
                "Büyük alım / satım",
                String.format(Locale.US, "%,.0f$", pro?.whaleBuyQuote1h ?: 0.0) +
                    " / " +
                    String.format(Locale.US, "%,.0f$", pro?.whaleSellQuote1h ?: 0.0)
            )
            whaleList.forEach { w ->
                StatLine(
                    (if (w.buy) "ALIM " else "SATIM ") + fmtDateTime(w.timeMs),
                    String.format(Locale.US, "%,.0f$", w.quoteValue) +
                        " @ " + fmtPrice(w.price),
                    if (w.buy) Green else Red
                )
            }
        }

        SectionTitle("Pump olayları")
        if (coin.pumps.isEmpty()) EmptyText("Seçili eşikte pump yok.")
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
fun CandleChart(daily: List<Candle>, pumps: List<PumpEvent>) {
    val candles = daily.takeLast(90)
    if (candles.size < 2) {
        EmptyText("Grafik için veri yükleniyor…")
        return
    }
    val minV = candles.minOf { it.low }
    val maxV = candles.maxOf { it.high }
    val range = if (abs(maxV - minV) < 1e-12) 1.0 else maxV - minV
    val offset = daily.size - candles.size
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
            .background(CardBg, RoundedCornerShape(10.dp))
            .padding(8.dp)
    ) {
        val w = size.width
        val h = size.height
        val step = w / candles.size
        val bodyW = maxOf(2f, step * 0.6f)
        fun y(v: Double) = (h - ((v - minV) / range * h).toFloat())
        candles.forEachIndexed { i, c ->
            val cx = step * i + step / 2f
            val up = c.close >= c.open
            val color = if (up) Green else Red
            drawLine(color, Offset(cx, y(c.high)), Offset(cx, y(c.low)), strokeWidth = 1.5f)
            val top = y(maxOf(c.open, c.close))
            val bottom = y(minOf(c.open, c.close))
            drawRect(
                color = color,
                topLeft = Offset(cx - bodyW / 2f, top),
                size = Size(bodyW, maxOf(2f, bottom - top))
            )
        }
        // Pump peak (red) and dump (yellow) markers inside the 90d window.
        val timeToIndex = daily.withIndex().associate { it.value.openTime to it.index }
        pumps.forEach { event ->
            val peakIdx = timeToIndex[event.peakTime]
            if (peakIdx != null && peakIdx >= offset) {
                val i = peakIdx - offset
                drawCircle(
                    Red, radius = 6f,
                    center = Offset(step * i + step / 2f, y(candles[i].high) - 8f)
                )
            }
            val dumpDays = event.dumpDays
            if (peakIdx != null && dumpDays != null) {
                val dumpIdx = peakIdx + dumpDays
                if (dumpIdx in offset until daily.size) {
                    val i = dumpIdx - offset
                    drawCircle(
                        Accent, radius = 6f,
                        center = Offset(step * i + step / 2f, y(candles[i].low) + 8f)
                    )
                }
            }
        }
    }
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(fmtDate(candles.first().openTime), color = Muted, fontSize = 11.sp,
            modifier = Modifier.weight(1f))
        Text("son 90 gün • kırmızı pump zirvesi, sarı dump", color = Muted, fontSize = 11.sp)
        Text(fmtDate(candles.last().openTime), color = Muted, fontSize = 11.sp)
    }
}

/**
 * Heat map of all coins: tiles ordered by 24h volume (biggest first),
 * colored by 24h change. Single Canvas draw, tap opens the coin.
 */
@Composable
fun HeatMap(stats: List<CoinStats>, onCoin: (CoinStats) -> Unit) {
    val sorted = remember(stats) {
        stats.sortedByDescending { it.ticker?.quoteVolume24h ?: 0.0 }
    }
    if (sorted.isEmpty()) {
        EmptyText("Isı haritası için veri yok.")
        return
    }
    val cols = 16
    val rows = (sorted.size + cols - 1) / cols
    var tapped by remember { mutableStateOf<CoinStats?>(null) }
    Column(modifier = Modifier.padding(horizontal = 12.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height((rows * 18).dp)
                .background(CardBg, RoundedCornerShape(10.dp))
                .pointerInput(sorted) {
                    detectTapGestures { offset ->
                        val col = (offset.x / (size.width / cols)).toInt()
                        val row = (offset.y / (size.height / rows)).toInt()
                        val index = row * cols + col
                        if (index in sorted.indices) tapped = sorted[index]
                    }
                }
        ) {
            val cellW = size.width / cols
            val cellH = size.height / rows
            sorted.forEachIndexed { index, coin ->
                val col = index % cols
                val row = index / cols
                val change = coin.ticker?.change24hPct ?: 0.0
                val intensity = (abs(change) / 30.0).coerceIn(0.08, 1.0).toFloat()
                val color = if (change >= 0) {
                    Green.copy(alpha = intensity)
                } else {
                    Red.copy(alpha = intensity)
                }
                drawRect(
                    color = color,
                    topLeft = Offset(col * cellW + 1f, row * cellH + 1f),
                    size = Size(cellW - 2f, cellH - 2f)
                )
            }
        }
        Text(
            "Sol üst en yüksek hacim. Yeşil yükseliş, kırmızı düşüş; koyuluk şiddet. " +
                "Kareye dokun, coin seçilsin.",
            color = Muted, fontSize = 11.sp
        )
        tapped?.let { coin ->
            TextButton(onClick = { onCoin(coin) }) {
                Text(baseName(coin.symbol) + " aç")
            }
        }
    }
}

// ---------- Diğer: ayarlar, alarmlar, günlük, hesaplayıcı, geri test ----------

@Composable
fun OtherScreen(
    universe: Repository.Universe?,
    settings: AppSettings,
    onSettingsChange: (AppSettings) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var alarms by remember { mutableStateOf(UserData.loadAlarms(context)) }
    var trades by remember { mutableStateOf(UserData.loadTrades(context)) }
    var backtest by remember { mutableStateOf<List<BacktestResult>?>(null) }
    var backtesting by remember { mutableStateOf(false) }

    LazyColumn(modifier = Modifier.fillMaxSize()) {
        item { SectionTitle("Ayarlar") }
        item {
            CardBox {
                Text("Pump eşiği", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(30.0, 50.0, 100.0).forEach { value ->
                        Button(
                            onClick = {
                                onSettingsChange(settings.copy(pumpThresholdPct = value))
                            },
                            enabled = settings.pumpThresholdPct != value
                        ) { Text("%" + value.toInt()) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text("Erken yükseliş alt sınırı (8s)", fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(5.0, 8.0, 12.0).forEach { value ->
                        Button(
                            onClick = {
                                onSettingsChange(settings.copy(earlyMinChange8hPct = value))
                            },
                            enabled = settings.earlyMinChange8hPct != value
                        ) { Text("%" + value.toInt()) }
                    }
                }
                Spacer(Modifier.height(10.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Arka plan uyarıları", fontWeight = FontWeight.Bold)
                        Text(
                            "30 dakikada bir tarar; erken yükseliş, SHORT tetiği ve " +
                                "iğne tekrarında bildirim gönderir.",
                            color = Muted, fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = settings.alertsEnabled,
                        onCheckedChange = { enabled ->
                            onSettingsChange(settings.copy(alertsEnabled = enabled))
                        }
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("Kırılım alarmı (takip listesi)", fontWeight = FontWeight.Bold)
                        Text(
                            "Destek/direnç kapanışla kırılırsa bildirim gönderir.",
                            color = Muted, fontSize = 12.sp
                        )
                    }
                    Switch(
                        checked = settings.breakoutAlertsEnabled,
                        onCheckedChange = { enabled ->
                            onSettingsChange(settings.copy(breakoutAlertsEnabled = enabled))
                        }
                    )
                }
                if ((settings.alertsEnabled || settings.breakoutAlertsEnabled) &&
                    !Alerts.hasPermission(context)
                ) {
                    Text(
                        "Bildirim izni kapalı; telefon ayarlarından uygulama bildirimlerini aç.",
                        color = Red, fontSize = 12.sp
                    )
                }
            }
        }

        item { SectionTitle("Fiyat alarmları") }
        item {
            AlarmEditor(
                universe = universe,
                onAdd = { alarm ->
                    alarms = alarms + alarm
                    UserData.saveAlarms(context, alarms)
                }
            )
        }
        if (alarms.isEmpty()) {
            item { EmptyText("Alarm yok. Coin, hedef fiyat ve yön seçip ekle.") }
        }
        items(alarms) { alarm ->
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            baseName(alarm.symbol) + " " +
                                (if (alarm.above) "≥ " else "≤ ") +
                                fmtPrice(alarm.targetPrice),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            if (alarm.active) "aktif" else "tetiklendi / kapalı",
                            color = if (alarm.active) Green else Muted, fontSize = 12.sp
                        )
                    }
                    TextButton(onClick = {
                        alarms = alarms.filter { it.id != alarm.id }
                        UserData.saveAlarms(context, alarms)
                    }) { Text("Sil", color = Red) }
                }
            }
        }

        item { SectionTitle("Pozisyon hesaplayıcı") }
        item { PositionCalculator() }

        item { SectionTitle("İşlem günlüğü") }
        item {
            TradeEditor(onAdd = { trade ->
                trades = listOf(trade) + trades
                UserData.saveTrades(context, trades)
            })
        }
        item { JournalSummary(trades) }
        items(trades) { trade ->
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            baseName(trade.symbol) + " " +
                                (if (trade.isLong) "LONG" else "SHORT") +
                                " • " + fmtDate(trade.dateMs),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            fmtPrice(trade.entryPrice) + " → " + fmtPrice(trade.exitPrice) +
                                " • pozisyon " +
                                String.format(Locale.US, "%,.0f$", trade.positionUsd) +
                                " • komisyon " +
                                String.format(Locale.US, "%.2f$", trade.commissionUsd),
                            color = Muted, fontSize = 12.sp
                        )
                    }
                    Text(
                        String.format(Locale.US, "%+.2f$", trade.netPnlUsd),
                        color = if (trade.netPnlUsd >= 0) Green else Red,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = {
                        trades = trades.filter { it.id != trade.id }
                        UserData.saveTrades(context, trades)
                    }) { Text("Sil", color = Red) }
                }
            }
        }

        item { SectionTitle("Geri test (günlük veriyle yaklaşık)") }
        item {
            CardBox {
                Text(
                    "Setup'ların geçmişte ne sıklıkla hedefe gittiğini tüm coinlerin " +
                        "günlük geçmişinden hesaplar. Saatlik setup'lar günlük mumla " +
                        "yaklaşık temsil edilir; garanti değildir.",
                    color = Muted, fontSize = 12.sp
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = {
                        val stats = universe?.stats.orEmpty()
                        if (stats.isNotEmpty() && !backtesting) {
                            backtesting = true
                            scope.launch(kotlinx.coroutines.Dispatchers.Default) {
                                val result = Analysis.backtestAll(stats)
                                launch(kotlinx.coroutines.Dispatchers.Main) {
                                    backtest = result
                                    backtesting = false
                                }
                            }
                        }
                    },
                    enabled = universe != null && !backtesting
                ) {
                    Text(if (backtesting) "Hesaplanıyor…" else "Geri testi çalıştır")
                }
                backtest?.forEach { result ->
                    StatLine(
                        result.setup,
                        "%" + String.format(Locale.US, "%.1f", result.hitRatePct) +
                            " (" + result.hits + "/" + result.samples + ")" +
                            if (result.samples < 30) " • düşük güven" else "",
                        if (result.samples < 30) Accent else Color.White
                    )
                }
            }
        }
        item { Spacer(Modifier.height(24.dp)) }
    }
}

@Composable
fun AlarmEditor(universe: Repository.Universe?, onAdd: (PriceAlarm) -> Unit) {
    var symbolText by remember { mutableStateOf("") }
    var targetText by remember { mutableStateOf("") }
    var above by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }
    CardBox {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = symbolText,
                onValueChange = { symbolText = it.uppercase() },
                label = { Text("Coin") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = targetText,
                onValueChange = { targetText = it },
                label = { Text("Hedef fiyat") },
                singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Button(onClick = { above = true }, enabled = !above) { Text("Üstüne çıkarsa") }
            Button(onClick = { above = false }, enabled = above) { Text("Altına inerse") }
            Button(onClick = {
                val name = symbolText.trim().uppercase()
                    .removeSuffix("USDT").removePrefix("1000")
                val target = targetText.replace(",", ".").toDoubleOrNull()
                val symbol = when {
                    universe == null -> null
                    name + "USDT" in universe.allSymbols -> name + "USDT"
                    "1000" + name + "USDT" in universe.allSymbols -> "1000" + name + "USDT"
                    else -> null
                }
                when {
                    symbol == null -> error = "Coin bulunamadı veya veri henüz yüklenmedi."
                    target == null || target <= 0 -> error = "Geçerli hedef fiyat yaz."
                    else -> {
                        error = null
                        onAdd(
                            PriceAlarm(
                                id = System.currentTimeMillis(),
                                symbol = symbol,
                                targetPrice = target,
                                above = above,
                                createdAtMs = System.currentTimeMillis()
                            )
                        )
                        symbolText = ""
                        targetText = ""
                    }
                }
            }) { Text("Alarm ekle") }
        }
        error?.let { Text(it, color = Red, fontSize = 12.sp) }
    }
}

@Composable
fun PositionCalculator() {
    var kasaText by remember { mutableStateOf("1000") }
    var riskText by remember { mutableStateOf("10") }
    var entryText by remember { mutableStateOf("") }
    var stopText by remember { mutableStateOf("") }
    CardBox {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = kasaText, onValueChange = { kasaText = it },
                label = { Text("Kasa $") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = riskText, onValueChange = { riskText = it },
                label = { Text("Risk $") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = entryText, onValueChange = { entryText = it },
                label = { Text("Giriş fiyatı") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = stopText, onValueChange = { stopText = it },
                label = { Text("Stop fiyatı") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        val kasa = kasaText.replace(",", ".").toDoubleOrNull() ?: 0.0
        val risk = riskText.replace(",", ".").toDoubleOrNull() ?: 0.0
        val entry = entryText.replace(",", ".").toDoubleOrNull() ?: 0.0
        val stop = stopText.replace(",", ".").toDoubleOrNull() ?: 0.0
        if (entry > 0 && stop > 0 && entry != stop && risk > 0) {
            val isLong = stop < entry
            val stopDistPct = abs(entry - stop) / entry * 100.0
            val position = risk / (stopDistPct / 100.0)
            val quantity = position / entry
            val leverageNeeded = if (kasa > 0) position / kasa else 0.0
            val feeRoundTrip = position * 0.0010
            val dir = if (isLong) 1.0 else -1.0
            val target15 = entry * (1.0 + dir * 0.15)
            val target15Net = position * 0.15 - feeRoundTrip
            val r15 = entry + dir * abs(entry - stop) * 1.5
            val r2 = entry + dir * abs(entry - stop) * 2.0
            Spacer(Modifier.height(8.dp))
            StatLine("Yön", if (isLong) "LONG" else "SHORT")
            StatLine("Stop mesafesi", fmtPct(stopDistPct))
            StatLine(
                "Pozisyon büyüklüğü",
                String.format(Locale.US, "%,.0f$", position)
            )
            StatLine(
                "Miktar",
                String.format(Locale.US, "%,.4f", quantity)
            )
            StatLine(
                "Gerekli kaldıraç (tüm kasa teminat)",
                String.format(Locale.US, "%.1fx", leverageNeeded)
            )
            StatLine(
                "Tahmini gidiş-dönüş komisyon",
                String.format(Locale.US, "%.2f$", feeRoundTrip)
            )
            StatLine(
                "+%15 hedef",
                fmtPrice(target15) + " (net " +
                    String.format(Locale.US, "%+.0f$", target15Net) + ")",
                Green
            )
            StatLine("1.5R / 2R hedef", fmtPrice(r15) + " / " + fmtPrice(r2), Green)
            Text(
                "Likidasyon fiyatı stopun ötesinde olmalı; kaldıraç büyüdükçe " +
                    "likidasyon girişe yaklaşır, stop çalışmadan likide olabilirsin.",
                color = Accent, fontSize = 12.sp
            )
            if (risk > 10.0) {
                Text(
                    "Uyarı: risk frenindeki 10\$ sınırının üstünde.",
                    color = Red, fontSize = 13.sp, fontWeight = FontWeight.Bold
                )
            }
            if (position > kasa && kasa > 0) {
                Text(
                    "Uyarı: pozisyon kasadan büyük, kaldıraç şart ve likidasyon riski var.",
                    color = Red, fontSize = 13.sp, fontWeight = FontWeight.Bold
                )
            }
        } else {
            Text(
                "Giriş ve stop fiyatını yaz, pozisyon büyüklüğü hesaplansın.",
                color = Muted, fontSize = 12.sp
            )
        }
    }
}

@Composable
fun TradeEditor(onAdd: (TradeEntry) -> Unit) {
    var symbolText by remember { mutableStateOf("") }
    var isLong by remember { mutableStateOf(true) }
    var entryText by remember { mutableStateOf("") }
    var exitText by remember { mutableStateOf("") }
    var positionText by remember { mutableStateOf("") }
    var commissionText by remember { mutableStateOf("0") }
    var error by remember { mutableStateOf<String?>(null) }
    CardBox {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = symbolText,
                onValueChange = { symbolText = it.uppercase() },
                label = { Text("Coin") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
            Button(onClick = { isLong = true }, enabled = !isLong) { Text("LONG") }
            Button(onClick = { isLong = false }, enabled = isLong) { Text("SHORT") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = entryText, onValueChange = { entryText = it },
                label = { Text("Giriş") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = exitText, onValueChange = { exitText = it },
                label = { Text("Çıkış") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = positionText, onValueChange = { positionText = it },
                label = { Text("Pozisyon $") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
            OutlinedTextField(
                value = commissionText, onValueChange = { commissionText = it },
                label = { Text("Komisyon $") }, singleLine = true,
                modifier = Modifier.weight(1f)
            )
        }
        Button(onClick = {
            val entry = entryText.replace(",", ".").toDoubleOrNull()
            val exit = exitText.replace(",", ".").toDoubleOrNull()
            val position = positionText.replace(",", ".").toDoubleOrNull()
            val commission = commissionText.replace(",", ".").toDoubleOrNull() ?: 0.0
            if (symbolText.isBlank() || entry == null || exit == null ||
                position == null || entry <= 0 || position <= 0
            ) {
                error = "Coin, giriş, çıkış ve pozisyon alanlarını doldur."
            } else {
                error = null
                onAdd(
                    TradeEntry(
                        id = System.currentTimeMillis(),
                        dateMs = System.currentTimeMillis(),
                        symbol = symbolText.trim().uppercase(),
                        isLong = isLong,
                        entryPrice = entry,
                        exitPrice = exit,
                        positionUsd = position,
                        commissionUsd = commission
                    )
                )
                symbolText = ""; entryText = ""; exitText = ""; positionText = ""
            }
        }) { Text("İşlemi kaydet") }
        error?.let { Text(it, color = Red, fontSize = 12.sp) }
    }
}

@Composable
fun JournalSummary(trades: List<TradeEntry>) {
    val todayStart = java.util.Calendar.getInstance().apply {
        set(java.util.Calendar.HOUR_OF_DAY, 0)
        set(java.util.Calendar.MINUTE, 0)
        set(java.util.Calendar.SECOND, 0)
        set(java.util.Calendar.MILLISECOND, 0)
    }.timeInMillis
    val today = trades.filter { it.dateMs >= todayStart }
    val todayNet = today.sumOf { it.netPnlUsd }
    CardBox {
        Text("Bugün (fren kontrolü)", fontWeight = FontWeight.Bold, color = Accent)
        StatLine(
            "Bugünkü net",
            String.format(Locale.US, "%+.2f$", todayNet),
            if (todayNet >= 0) Green else Red
        )
        StatLine("Bugünkü işlem", today.size.toString() + " / 3")
        when {
            todayNet >= 50.0 -> Text(
                "DUR: +50\$ frenine ulaştın, bugün başka işlem yok.",
                color = Green, fontWeight = FontWeight.Bold
            )
            todayNet <= -50.0 -> Text(
                "DUR: -50\$ günlük zarar sınırına ulaştın, bugün başka işlem yok.",
                color = Red, fontWeight = FontWeight.Bold
            )
            today.size >= 3 -> Text(
                "DUR: günlük 3 işlem doldu.",
                color = Accent, fontWeight = FontWeight.Bold
            )
            else -> Text(
                "Fren içinde: +50 / -50 stop, en fazla 3 işlem, işlem başına 10\$ risk.",
                color = Muted, fontSize = 12.sp
            )
        }
        val byDay = trades.groupBy { fmtDate(it.dateMs) }
        if (byDay.size > 1) {
            Spacer(Modifier.height(6.dp))
            byDay.entries.take(7).forEach { (day, list) ->
                StatLine(
                    day + " (" + list.size + " işlem)",
                    String.format(Locale.US, "%+.2f$", list.sumOf { it.netPnlUsd })
                )
            }
        }
    }
}
