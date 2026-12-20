package com.onur.pumpdump

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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

// ---------- shared UI / design system ----------
// Screen padding 12dp, gaps 8dp, cards rounded 16dp with subtle border.
// Type scale: title 20 / section 16 / body 14 / caption 12.
// Green = long, red = short, amber = warning.

@Composable
fun CardBox(onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    var modifier = Modifier
        .fillMaxWidth()
        .clip(RoundedCornerShape(16.dp))
        .background(CardBg)
        .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
    if (onClick != null) modifier = modifier.clickable { onClick() }
    Box(modifier = modifier.padding(12.dp)) {
        Column { content() }
    }
}

@Composable
fun SectionTitle(text: String) {
    Text(
        text,
        fontSize = 16.sp,
        fontWeight = FontWeight.Bold,
        color = Color.White,
        modifier = Modifier.padding(top = 10.dp, bottom = 2.dp)
    )
}

@Composable
fun EmptyText(text: String) {
    Text(
        text, color = Muted, fontSize = 13.sp,
        modifier = Modifier.padding(vertical = 6.dp)
    )
}

@Composable
fun NoteText(text: String, color: Color = Muted) {
    Text(text, color = color, fontSize = 12.sp, lineHeight = 16.sp)
}

@Composable
fun StatLine(label: String, value: String, valueColor: Color = Color.White) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp)
    ) {
        Text(label, color = Muted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(value, color = valueColor, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/** Custom chip (no experimental FilterChip): selected = Accent bg, dark text. */
@Composable
fun AppChip(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(percent = 50))
            .background(if (selected) Accent else CardBg)
            .border(
                1.dp,
                if (selected) Accent else BorderColor,
                RoundedCornerShape(percent = 50)
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            label,
            color = if (selected) Bg else Muted,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

@Composable
fun ChipRow(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    counts: List<Int>? = null
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(labels.indices.toList(), key = { it }) { index ->
            val count = counts?.getOrNull(index)
            AppChip(
                label = if (count != null) labels[index] + " " + count else labels[index],
                selected = index == selectedIndex
            ) { onSelect(index) }
        }
    }
}

@Composable
fun ScoreBadge(score: Int, color: Color) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.15f))
            .border(1.dp, color.copy(alpha = 0.55f), RoundedCornerShape(8.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp)
    ) {
        Text(
            score.toString(),
            color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold
        )
    }
}

fun fmtPoints(v: Double): String =
    if (v % 1.0 == 0.0) v.toInt().toString()
    else String.format(Locale.US, "%.1f", v)

/** Score component checklist: ✓ passed, ✗ failed, – veri yok. */
@Composable
fun ComponentChecklist(components: List<ScoreComponent>) {
    Column {
        components.forEach { component ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(vertical = 2.dp)
            ) {
                Text(
                    when (component.passed) {
                        true -> "✓"
                        false -> "✗"
                        null -> "–"
                    },
                    color = when (component.passed) {
                        true -> Green
                        false -> Red
                        null -> Amber
                    },
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    modifier = Modifier.width(20.dp)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(component.label, fontSize = 13.sp)
                    val detail = when {
                        component.passed == null && component.valueText.isNotBlank() ->
                            component.valueText + " • veri yok"
                        component.passed == null -> "veri yok"
                        else -> component.valueText
                    }
                    if (detail.isNotBlank()) {
                        Text(detail, color = Muted, fontSize = 12.sp)
                    }
                }
                Text(
                    fmtPoints(component.points) + "/" + fmtPoints(component.maxPoints),
                    color = Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold
                )
            }
        }
    }
}

/** Compact scanner row: symbol + main metric + one packed subline. */
@Composable
fun CompactCoinRow(
    symbol: String,
    metric: String,
    metricColor: Color,
    subline: String,
    /** Plain verdict: (gir, isLong). Null hides the badge. */
    verdict: Pair<Boolean, Boolean>? = null,
    onClick: () -> Unit
) {
    CardBox(onClick = onClick) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                baseName(symbol), fontWeight = FontWeight.Bold, fontSize = 15.sp,
                modifier = Modifier.weight(1f)
            )
            if (verdict != null) {
                VerdictBadge(gir = verdict.first, isLong = verdict.second)
                Spacer(Modifier.width(8.dp))
            }
            Text(metric, color = metricColor, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        if (subline.isNotBlank()) {
            Text(subline, color = Muted, fontSize = 12.sp, lineHeight = 16.sp)
        }
    }
}

// ---------- Yakala (scanner, kategori çipleri) ----------

@Composable
fun ScannerScreen(
    scanner: Repository.Scanner?,
    scanning: Boolean,
    newListings: List<NewListing> = emptyList(),
    statusFlags: List<String> = emptyList(),
    nextRefreshSec: () -> Int? = { null },
    onCoin: (String) -> Unit
) {
    var category by rememberSaveable { mutableIntStateOf(0) }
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
    val labels = listOf(
        "Erken Yükseliş", "Short", "Dip Long", "İğne", "Fonlama", "Hacim",
        "Sıkışma", "Likidasyon", "Balina", "Duvarlar", "L/S Oranı", "Yeni"
    )
    val counts = listOf(
        scanner.early.size,
        scanner.shorts.size,
        scanner.dips.size,
        scanner.wicks.size,
        scanner.fundingExtremes.size,
        scanner.volumeSpikes.size,
        scanner.squeezes.size,
        0, // liquidation count is read inside the chip item below
        minOf(20, scanner.whales.size),
        scanner.depthWalls.size,
        scanner.lsExtremes.size,
        newListings.size + statusFlags.size
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Text(
                "${scanner.scannedCount} coin tarandı, ${scanner.detailedCount} coin detaylı • " +
                    "son güncelleme ${fmtDateTime(scanner.loadedAtMs)}" +
                    (nextRefreshSec()?.let { " • sonraki yenileme ${it}sn" } ?: ""),
                color = Muted, fontSize = 12.sp
            )
        }
        item {
            // Read the liquidation snapshot here so its 1s updates only
            // recompose this chip row, not the whole scanner screen.
            val liqCount = minOf(15, LiquidationFeed.events.size)
            ChipRow(
                labels, category, { category = it },
                counts.toMutableList().also { it[7] = liqCount }
            )
        }

        when (category) {
            0 -> {
                item { NoteText("Gece başlayıp yavaş çıkanlar.") }
                if (scanner.early.isEmpty()) {
                    item { EmptyText("Şu an kriterlere uyan erken yükseliş yok.") }
                }
                items(scanner.early, key = { it.symbol }) { c ->
                    CompactCoinRow(
                        symbol = c.symbol,
                        metric = fmtPct(c.change8hPct) + " / 8s",
                        metricColor = Green,
                        subline = "Fiyat " + fmtPrice(c.price) +
                            " • yeşil saat %" + (c.greenRatio * 100).toInt() +
                            " • hacim " + String.format(Locale.US, "%.2fx", c.volumeRatio) +
                            " • başlangıç " + fmtDateTime(c.riseStartTime) +
                            (if (c.nightStart) " (gece)" else "") +
                            " • +%15 hedef " + fmtPrice(c.target15Price) +
                            " • geçersizlik " + fmtPrice(c.invalidationPrice) +
                            " • skor " + c.score + "/7",
                        verdict = (c.score >= 5) to true
                    ) { onCoin(c.symbol) }
                }
            }
            1 -> {
                item { NoteText("Şişmiş pump adayları: 24s +%35 ve RSI 85 üstü.") }
                if (scanner.shorts.isEmpty()) {
                    item { EmptyText("Şu an 24s +%35 ve RSI 85 üstü coin yok.") }
                }
                items(scanner.shorts, key = { it.symbol }) { c ->
                    CompactCoinRow(
                        symbol = c.symbol,
                        metric = "RSI " + String.format(Locale.US, "%.0f", c.rsi1h),
                        metricColor = Red,
                        subline = "24s " + fmtPct(c.change24hPct) +
                            " • fiyat " + fmtPrice(c.price) +
                            " • EMA25 mesafesi " + fmtPct(c.ema25DistancePct) +
                            " • EMA7/25 " + fmtPrice(c.ema7) + "/" + fmtPrice(c.ema25) +
                            " • funding " + (c.fundingPct?.let { fmtPct(it) } ?: "veri yok") +
                            " • OI 24s " + (c.oiChange24hPct?.let { fmtPct(it) } ?: "veri yok") +
                            " • tetik (1s EMA7 altı kapanış) " +
                            (if (c.exhaustionTrigger) "VAR" else "yok, squeeze riski") +
                            " • skor " + c.score + "/8",
                        verdict = (c.exhaustionTrigger && c.score >= 5) to false
                    ) { onCoin(c.symbol) }
                }
            }
            2 -> {
                item { NoteText("Dump sonrası taban yapan çökmüş coinler.") }
                if (scanner.dips.isEmpty()) {
                    item { EmptyText("Taban yapan çökmüş coin yok.") }
                }
                items(scanner.dips, key = { it.symbol }) { c ->
                    CompactCoinRow(
                        symbol = c.symbol,
                        metric = fmtPct(c.dropFromHighPct),
                        metricColor = Red,
                        subline = "Fiyat " + fmtPrice(c.price) +
                            " • 14g aralık " + fmtPct(c.range14dPct) +
                            " • dip süpürme (7g) " + (if (c.sweptLowRecently) "var" else "yok") +
                            " • skor " + c.score + "/5",
                        verdict = (c.sweptLowRecently && c.score >= 4) to true
                    ) { onCoin(c.symbol) }
                }
            }
            3 -> {
                item {
                    NoteText(
                        "Uyarı: iğne gelmeden short açarsan iğne seni likide edebilir. " +
                            "Kapanış yataya dönmeden işlem yok.",
                        color = Amber
                    )
                }
                if (scanner.wicks.isEmpty()) {
                    item { EmptyText("Yatay + uzun iğne deseni bulunamadı.") }
                }
                items(scanner.wicks, key = { it.symbol }) { c ->
                    CompactCoinRow(
                        symbol = c.symbol,
                        metric = c.repeatCount.toString() + " iğne",
                        metricColor = Accent,
                        subline = "Yatay " + fmtPrice(c.rangePrice) +
                            " • iğne tepesi " + fmtPrice(c.wickHigh) +
                            " (" + fmtPct(c.wickPct) + ")" +
                            " • son iğne " + fmtDateTime(c.lastWickTime) +
                            " • 10\$ riskle pozisyon " +
                            String.format(Locale.US, "%,.0f\$", c.positionFor10UsdRisk),
                        verdict = (c.repeatCount >= 2) to false
                    ) { onCoin(c.symbol) }
                }
            }
            4 -> {
                item {
                    NoteText(
                        "Tüm coinler. Pozitif fonlama: longlar ödüyor; aşırı pozitif " +
                            "kalabalık long, squeeze/dump yakıtı. Negatifte tersi."
                    )
                }
                if (scanner.fundingExtremes.isEmpty()) {
                    item { EmptyText("Funding verisi yok.") }
                }
                items(scanner.fundingExtremes, key = { it.symbol }) { f ->
                    CompactCoinRow(
                        symbol = f.symbol,
                        metric = fmtPct(f.fundingPct),
                        metricColor = if (f.fundingPct >= 0) Red else Green,
                        subline = when {
                            f.fundingPct >= 0.05 -> "kalabalık long, squeeze/dump yakıtı"
                            f.fundingPct > 0 -> "longlar ödüyor"
                            f.fundingPct <= -0.05 -> "kalabalık short, short squeeze yakıtı"
                            else -> "shortlar ödüyor"
                        } + " • 24s " + fmtPct(f.change24hPct),
                        verdict = false to (f.fundingPct < 0)
                    ) { onCoin(f.symbol) }
                }
            }
            5 -> {
                item {
                    NoteText(
                        "1s hacim ≥3x. ${scanner.scannedCount} coin ön tarandı, " +
                            "${scanner.detailedCount} coin detaylı bakıldı."
                    )
                }
                if (scanner.volumeSpikes.isEmpty()) {
                    item { EmptyText("Şu an 3x üstü hacim patlaması yok.") }
                }
                items(scanner.volumeSpikes, key = { it.symbol }) { v ->
                    CompactCoinRow(
                        symbol = v.symbol,
                        metric = String.format(Locale.US, "%.1fx", v.ratio),
                        metricColor = Accent,
                        subline = "Fiyat " + fmtPrice(v.price) +
                            " • son 1s " + fmtPct(v.change1hPct),
                        verdict = (v.ratio >= 5.0 &&
                            kotlin.math.abs(v.change1hPct) >= 2.0) to
                            (v.change1hPct >= 0)
                    ) { onCoin(v.symbol) }
                }
            }
            6 -> {
                item {
                    NoteText(
                        "4s Bollinger. ${scanner.scannedCount} coin ön tarandı, sıkışma " +
                            "detaylı alt kümede bakıldı. Düşük yüzdelik = dar bant, " +
                            "sert hareket öncesi olabilir."
                    )
                }
                if (scanner.squeezes.isEmpty()) {
                    item { EmptyText("Dar bantta sıkışan coin yok.") }
                }
                items(scanner.squeezes, key = { it.symbol }) { c ->
                    CompactCoinRow(
                        symbol = c.symbol,
                        metric = "%" + String.format(Locale.US, "%.0f", c.bandwidthPercentile) +
                            " yüzdelik",
                        metricColor = Accent,
                        subline = "Fiyat " + fmtPrice(c.price) +
                            " • trend (4s) " + c.trend +
                            " • hacim " + String.format(Locale.US, "%.2fx", c.volumeRatio),
                        verdict = false to (c.trend == "yukarı")
                    ) { onCoin(c.symbol) }
                }
            }
            7 -> {
                item {
                    // Read the liquidation snapshot inside this item so its
                    // 1s updates recompose only here, not the whole screen.
                    val liqSnapshot = LiquidationFeed.events
                    val liqEvents = remember(liqSnapshot) {
                        LiquidationFeed.recent(15)
                    }
                    val tops = remember(liqSnapshot) {
                        LiquidationFeed.topSymbols()
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        NoteText(
                            "Binance/Bybit/OKX herkese açık akışı • ${LiquidationFeed.status}"
                        )
                        if (tops.isNotEmpty()) {
                            Text(
                                "Son 1s en çok likide: " + tops.joinToString("  ") {
                                    baseName(it.first) + " " +
                                        String.format(Locale.US, "%,.0f\$", it.second)
                                },
                                color = Accent, fontSize = 12.sp
                            )
                        }
                        if (liqEvents.isEmpty()) {
                            EmptyText("Henüz likidasyon baskısı gelmedi veya akış bağlanamadı.")
                        }
                        liqEvents.forEach { e ->
                            CompactCoinRow(
                                symbol = e.symbol,
                                metric = String.format(Locale.US, "%,.0f\$", e.quoteValue),
                                metricColor = if (e.longLiquidated) Red else Green,
                                subline = (if (e.longLiquidated) "LONG likide" else "SHORT likide") +
                                    " • " + e.exchange + " • " + fmtPrice(e.price) +
                                    " • " + fmtDateTime(e.timeMs),
                                verdict = false to e.longLiquidated
                            ) { onCoin(e.symbol) }
                        }
                    }
                }
            }
            8 -> {
                item { NoteText("Son 1s büyük işlemler.") }
                if (scanner.whales.isEmpty()) {
                    item { EmptyText("Eşik üstü büyük işlem yok veya veri yok.") }
                }
                items(scanner.whales.take(20), key = { it.symbol + it.timeMs }) { w ->
                    CompactCoinRow(
                        symbol = w.symbol,
                        metric = (if (w.buy) "ALIM " else "SATIM ") +
                            String.format(Locale.US, "%,.0f\$", w.quoteValue),
                        metricColor = if (w.buy) Green else Red,
                        subline = fmtPrice(w.price) + " • " + fmtDateTime(w.timeMs),
                        verdict = false to w.buy
                    ) { onCoin(w.symbol) }
                }
            }
            9 -> {
                item {
                    NoteText(
                        "Emir defteri duvarları (±%5). Duvarlar sahte olabilir, " +
                            "emir her an iptal edilebilir.",
                        color = Amber
                    )
                }
                if (scanner.depthWalls.isEmpty()) {
                    item { EmptyText("Duvar verisi yok.") }
                }
                items(scanner.depthWalls, key = { it.symbol }) { w ->
                    val bidStronger = w.bidWallUsd >= w.askWallUsd
                    CompactCoinRow(
                        symbol = w.symbol,
                        metric = (if (bidStronger) "alış " else "satış ") +
                            String.format(
                                Locale.US, "%,.0f\$",
                                if (bidStronger) w.bidWallUsd else w.askWallUsd
                            ),
                        metricColor = if (bidStronger) Green else Red,
                        subline = "Alış duvarı " + if (w.bidWallPrice != null) {
                            fmtPrice(w.bidWallPrice) + " (" +
                                fmtPct(w.bidDistancePct ?: 0.0) + ", " +
                                String.format(Locale.US, "%,.0f\$", w.bidWallUsd) + ")"
                        } else "yok" +
                            " • satış duvarı " + if (w.askWallPrice != null) {
                            fmtPrice(w.askWallPrice) + " (" +
                                fmtPct(w.askDistancePct ?: 0.0) + ", " +
                                String.format(Locale.US, "%,.0f\$", w.askWallUsd) + ")"
                        } else "yok",
                        verdict = false to bidStronger
                    ) { onCoin(w.symbol) }
                }
            }
            10 -> {
                item { NoteText("Hesap bazlı long/short oranı aşırılıkları.") }
                if (scanner.lsExtremes.isEmpty()) {
                    item { EmptyText("Long/short verisi yok.") }
                }
                items(scanner.lsExtremes, key = { it.symbol }) { e ->
                    CompactCoinRow(
                        symbol = e.symbol,
                        metric = String.format(Locale.US, "%.2f", e.ratio),
                        metricColor = if (e.ratio >= 1) Red else Green,
                        subline = when {
                            e.ratio >= 2.0 -> "hesapların çoğu long, kalabalık long"
                            e.ratio > 1.0 -> "long ağırlıklı"
                            e.ratio <= 0.5 -> "hesapların çoğu short, kalabalık short"
                            else -> "short ağırlıklı"
                        } + " • 24s " + fmtPct(e.change24hPct),
                        verdict = false to (e.ratio < 1.0)
                    ) { onCoin(e.symbol) }
                }
            }
            else -> {
                item {
                    NoteText(
                        "exchangeInfo karşılaştırmasından tespit edildi, resmi duyuru değil."
                    )
                }
                if (newListings.isEmpty() && statusFlags.isEmpty()) {
                    item { EmptyText("Yeni listelenen veya durum değişimi yok.") }
                }
                items(newListings, key = { it.symbol }) { listing ->
                    CompactCoinRow(
                        symbol = listing.symbol,
                        metric = "YENİ",
                        metricColor = Green,
                        subline = "İlk görülme " + fmtDateTime(listing.firstSeenMs),
                        verdict = false to true
                    ) { onCoin(listing.symbol) }
                }
                items(statusFlags, key = { it }) { flag ->
                    CardBox { Text(flag, color = Red, fontSize = 13.sp) }
                }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

// ---------- Takip (2 sütun ızgara) ----------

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
    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                SectionTitle("Takip listem")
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
                if (universe.missingWatchlist.isNotEmpty()) {
                    EmptyText(
                        "Binance Futures'ta bulunamadı: " +
                            universe.missingWatchlist.joinToString(", ")
                    )
                }
            }
        }
        if (watchStats.isEmpty()) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                EmptyText("Takip listesi boş. Yukarıdan coin ekle.")
            }
        }
        gridItems(watchStats) { coin ->
            val change = coin.ticker?.change24hPct ?: 0.0
            CardBox(onClick = { onCoin(coin) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        baseName(coin.symbol), fontWeight = FontWeight.Bold,
                        fontSize = 15.sp, modifier = Modifier.weight(1f)
                    )
                    Text(
                        fmtPct(change),
                        color = if (change >= 0) Green else Red,
                        fontWeight = FontWeight.Bold, fontSize = 13.sp
                    )
                }
                Text(
                    fmtPrice(
                        coin.ticker?.lastPrice
                            ?: coin.daily.lastOrNull()?.close ?: 0.0
                    ) + " / 24s",
                    color = Muted, fontSize = 12.sp
                )
                StatLine("Pump", coin.pumps.size.toString())
                StatLine("Ort. pump", fmtPct(coin.avgGainPct), Green)
                StatLine(
                    "Döngü",
                    coin.cycleDays?.let {
                        String.format(Locale.US, "%.1f gün", it)
                    } ?: "yetersiz"
                )
                if (coin.historyDays < 340) {
                    StatLine("Geçmiş", coin.historyDays.toString() + " gün", Amber)
                }
                Text(
                    "Takipten çıkar",
                    color = Red, fontSize = 12.sp,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .clickable {
                            onSettingsChange(
                                settings.copy(
                                    watchlistNames =
                                        settings.watchlistNames - baseName(coin.symbol)
                                )
                            )
                        }
                        .padding(horizontal = 4.dp, vertical = 4.dp)
                )
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) { Spacer(Modifier.height(16.dp)) }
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

// ---------- Katalog: Çökmüş | Döngü ----------

@Composable
fun CatalogScreen(
    universe: Repository.Universe,
    pumpThresholdPct: Double,
    onCoin: (CoinStats) -> Unit
) {
    var section by rememberSaveable { mutableIntStateOf(0) }
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            ChipRow(
                labels = listOf("Çökmüş", "Döngü"),
                selectedIndex = section,
                onSelect = { section = it },
                counts = listOf(universe.crashed.size, universe.stats.size)
            )
        }
        Box(modifier = Modifier.weight(1f)) {
            if (section == 0) {
                CrashedScreen(universe) { symbol ->
                    universe.stats.firstOrNull { it.symbol == symbol }
                        ?.let { onCoin(it) }
                }
            } else {
                CycleScreen(universe, pumpThresholdPct, onCoin)
            }
        }
    }
}

// ---------- Çökmüş ----------

@Composable
fun CrashedScreen(universe: Repository.Universe, onCoin: (String) -> Unit) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { SectionTitle("Çökmüş coinler (zirveden %80+ düşüş)") }
        if (universe.crashed.isEmpty()) {
            item { EmptyText("Bu kriterde coin yok.") }
        }
        items(universe.crashed, key = { it.symbol }) { c ->
            CompactCoinRow(
                symbol = c.symbol,
                metric = fmtPct(c.dropPct),
                metricColor = Red,
                subline = "Zirve " + fmtPrice(c.highPrice) + " • " + fmtDate(c.highTime) +
                    " • şimdi " + fmtPrice(c.currentPrice) +
                    " • önceki çıkış " +
                    String.format(Locale.US, "%.1fx", c.runUpMultiple) +
                    " • zirveden beri " + c.daysSincePeak + " gün" +
                    if (c.historyDays < 340) {
                        " • geçmiş " + c.historyDays + " gün (yeni)"
                    } else ""
            ) { onCoin(c.symbol) }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

// ---------- Döngü ----------

@Composable
fun CycleScreen(universe: Repository.Universe, pumpThresholdPct: Double, onCoin: (CoinStats) -> Unit) {
    var sortMode by rememberSaveable { mutableIntStateOf(0) }
    val sorted = remember(universe.stats, sortMode) {
        when (sortMode) {
            0 -> universe.stats.sortedByDescending { it.pumps.size }
            1 -> universe.stats.filter { it.cycleDays != null }.sortedBy { it.cycleDays }
            else -> universe.stats.filter { it.avgDumpDays != null }
                .sortedBy { it.avgDumpDays }
        }
    }
    val sortLabels = listOf("En çok pump", "En kısa döngü", "En hızlı dump")
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item { SectionTitle("Isı haritası (tüm coinler, 24s %)") }
        item { HeatMap(universe.stats, onCoin) }
        item {
            SectionTitle(
                "Pump/dump döngüsü (tüm coinler, %" + pumpThresholdPct.toInt() + "+ pump)"
            )
        }
        item { ChipRow(sortLabels, sortMode, { sortMode = it }) }
        items(sorted, key = { it.symbol }) { coin -> CoinSummaryCard(coin) { onCoin(coin) } }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

// ---------- Coin detail + pro panel ----------

@Composable
fun CoinDetailScreen(coin: CoinStats, pick: TopPick? = null, onClose: () -> Unit) {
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
            .padding(12.dp)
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
        pick?.let { p ->
            val isLong = p.direction == PickDirection.DIP_LONG
            val pickColor = if (isLong) Green else Red
            Spacer(Modifier.height(12.dp))
            CardBox {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    ScoreBadge(p.score, pickColor)
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (isLong) "Dip Long adayı" else "Tepe Short adayı",
                            color = pickColor, fontWeight = FontWeight.Bold,
                            fontSize = 16.sp
                        )
                        Text(
                            "güven skoru, garanti değil",
                            color = Muted, fontSize = 12.sp
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(
                    progress = { (p.score / 100f).coerceIn(0f, 1f) },
                    color = pickColor,
                    trackColor = BorderColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(percent = 50))
                )
                Spacer(Modifier.height(6.dp))
                StatLine(
                    "Giriş aralığı",
                    fmtPrice(p.entryLow) + "–" + fmtPrice(p.entryHigh)
                )
                StatLine("Stop", fmtPrice(p.stopPrice), Red)
                StatLine("Hedef", fmtPrice(p.targetPrice), Green)
                StatLine(
                    "10\$ riskle pozisyon",
                    String.format(Locale.US, "%,.0f\$", p.positionFor10UsdRisk)
                )
                if (p.triggerText.isNotBlank()) {
                    Text(
                        "Tetik: " + p.triggerText,
                        color = Amber, fontSize = 12.sp
                    )
                }
                Spacer(Modifier.height(4.dp))
                ComponentChecklist(p.components)
            }
        }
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
            .background(CardBg, RoundedCornerShape(16.dp))
            .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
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
    Column {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height((rows * 18).dp)
                .clip(RoundedCornerShape(16.dp))
                .background(CardBg)
                .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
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

// ---------- Diğer: Alarmlar | Hesaplayıcı | Günlük | Ayarlar | Geri Test ----------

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
    var section by rememberSaveable { mutableIntStateOf(0) }
    val labels = listOf("Alarmlar", "Hesaplayıcı", "Günlük", "Ayarlar", "Geri Test")

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            ChipRow(labels, section, { section = it })
        }
        Box(modifier = Modifier.weight(1f)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                when (section) {
                    0 -> {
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
                        items(alarms, key = { it.id }) { alarm ->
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
                                            color = if (alarm.active) Green else Muted,
                                            fontSize = 12.sp
                                        )
                                    }
                                    TextButton(onClick = {
                                        alarms = alarms.filter { it.id != alarm.id }
                                        UserData.saveAlarms(context, alarms)
                                    }) { Text("Sil", color = Red) }
                                }
                            }
                        }
                    }
                    1 -> {
                        item { SectionTitle("Pozisyon hesaplayıcı") }
                        item { PositionCalculator() }
                    }
                    2 -> {
                        item { SectionTitle("İşlem günlüğü") }
                        item {
                            TradeEditor(onAdd = { trade ->
                                trades = listOf(trade) + trades
                                UserData.saveTrades(context, trades)
                            })
                        }
                        item { JournalSummary(trades) }
                        items(trades, key = { it.id }) { trade ->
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
                                            fmtPrice(trade.entryPrice) + " → " +
                                                fmtPrice(trade.exitPrice) +
                                                " • pozisyon " +
                                                String.format(
                                                    Locale.US, "%,.0f\$", trade.positionUsd
                                                ) +
                                                " • komisyon " +
                                                String.format(
                                                    Locale.US, "%.2f\$", trade.commissionUsd
                                                ),
                                            color = Muted, fontSize = 12.sp
                                        )
                                    }
                                    Text(
                                        String.format(Locale.US, "%+.2f\$", trade.netPnlUsd),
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
                    }
                    3 -> {
                        item { SectionTitle("Ayarlar") }
                        item {
                            CardBox {
                                Text("Pump eşiği", fontWeight = FontWeight.Bold)
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(30.0, 50.0, 100.0).forEach { value ->
                                        AppChip(
                                            label = "%" + value.toInt(),
                                            selected = settings.pumpThresholdPct == value
                                        ) {
                                            onSettingsChange(
                                                settings.copy(pumpThresholdPct = value)
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                Text(
                                    "Erken yükseliş alt sınırı (8s)",
                                    fontWeight = FontWeight.Bold
                                )
                                Spacer(Modifier.height(6.dp))
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf(5.0, 8.0, 12.0).forEach { value ->
                                        AppChip(
                                            label = "%" + value.toInt(),
                                            selected = settings.earlyMinChange8hPct == value
                                        ) {
                                            onSettingsChange(
                                                settings.copy(earlyMinChange8hPct = value)
                                            )
                                        }
                                    }
                                }
                                Spacer(Modifier.height(12.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "Arka plan uyarıları",
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            "30 dakikada bir tarar; erken yükseliş, SHORT " +
                                                "tetiği ve iğne tekrarında bildirim gönderir.",
                                            color = Muted, fontSize = 12.sp
                                        )
                                    }
                                    Switch(
                                        checked = settings.alertsEnabled,
                                        onCheckedChange = { enabled ->
                                            onSettingsChange(
                                                settings.copy(alertsEnabled = enabled)
                                            )
                                        }
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "Kırılım alarmı (takip listesi)",
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            "Destek/direnç kapanışla kırılırsa bildirim gönderir.",
                                            color = Muted, fontSize = 12.sp
                                        )
                                    }
                                    Switch(
                                        checked = settings.breakoutAlertsEnabled,
                                        onCheckedChange = { enabled ->
                                            onSettingsChange(
                                                settings.copy(
                                                    breakoutAlertsEnabled = enabled
                                                )
                                            )
                                        }
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "Scalp GİR bildirimi",
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            "Arka planda 5dk yön + 1dk giriş tarar; " +
                                                "net fırsat olursa GİR bildirimi gönderir.",
                                            color = Muted, fontSize = 12.sp
                                        )
                                    }
                                    Switch(
                                        checked = settings.scalpAlertsEnabled,
                                        onCheckedChange = { enabled ->
                                            onSettingsChange(
                                                settings.copy(
                                                    scalpAlertsEnabled = enabled
                                                )
                                            )
                                        }
                                    )
                                }
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            "Scalp ses + titreşim",
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            "Scalp sekmesinde yeni GİR çıkınca " +
                                                "ses ve titreşimle uyarır.",
                                            color = Muted, fontSize = 12.sp
                                        )
                                    }
                                    Switch(
                                        checked = settings.scalpSoundEnabled,
                                        onCheckedChange = { enabled ->
                                            onSettingsChange(
                                                settings.copy(
                                                    scalpSoundEnabled = enabled
                                                )
                                            )
                                        }
                                    )
                                }
                                if ((settings.alertsEnabled ||
                                        settings.breakoutAlertsEnabled ||
                                        settings.scalpAlertsEnabled) &&
                                    !Alerts.hasPermission(context)
                                ) {
                                    Text(
                                        "Bildirim izni kapalı; telefon ayarlarından " +
                                            "uygulama bildirimlerini aç.",
                                        color = Red, fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    }
                    else -> {
                        item { SectionTitle("Geri test (günlük veriyle yaklaşık)") }
                        item {
                            CardBox {
                                Text(
                                    "Setup'ların geçmişte ne sıklıkla hedefe gittiğini tüm " +
                                        "coinlerin günlük geçmişinden hesaplar. Saatlik " +
                                        "setup'lar günlük mumla yaklaşık temsil edilir; " +
                                        "garanti değildir.",
                                    color = Muted, fontSize = 12.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        val stats = universe?.stats.orEmpty()
                                        if (stats.isNotEmpty() && !backtesting) {
                                            backtesting = true
                                            scope.launch(
                                                kotlinx.coroutines.Dispatchers.Default
                                            ) {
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
                                    Text(
                                        if (backtesting) "Hesaplanıyor…"
                                        else "Geri testi çalıştır"
                                    )
                                }
                                backtest?.forEach { result ->
                                    StatLine(
                                        result.setup,
                                        "%" + String.format(
                                            Locale.US, "%.1f", result.hitRatePct
                                        ) +
                                            " (" + result.hits + "/" + result.samples + ")" +
                                            if (result.samples < 30) " • düşük güven" else "",
                                        if (result.samples < 30) Accent else Color.White
                                    )
                                }
                            }
                        }
                    }
                }
                item { Spacer(Modifier.height(16.dp)) }
            }
        }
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
