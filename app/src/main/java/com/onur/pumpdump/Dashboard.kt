package com.onur.pumpdump

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.util.Locale

// ---------- Özet (dashboard) ----------

@Composable
fun DashboardScreen(
    universe: Repository.Universe,
    scanner: Repository.Scanner?,
    scanning: Boolean,
    topPicks: TopPicks?,
    picksLoading: Boolean,
    picksError: String?,
    newListings: List<NewListing>,
    statusFlags: List<String>,
    nextRefreshSec: () -> Int?,
    onCoin: (String) -> Unit
) {
    val watchStats = remember(universe) {
        val bySymbol = universe.stats.associateBy { it.symbol }
        universe.watchlistSymbols.mapNotNull { bySymbol[it] }
    }
    val heatTop = remember(universe.stats) {
        universe.stats
            .sortedByDescending { it.ticker?.quoteVolume24h ?: 0.0 }
            .take(64)
    }
    val threshold = topPicks?.threshold ?: Confluence.MIN_SCORE

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Piyasa özeti",
                        fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    if (scanning || picksLoading) {
                        CircularProgressIndicator(
                            color = Accent,
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
                Text(
                    if (scanner != null) {
                        "${scanner.scannedCount} coin tarandı, " +
                            "${scanner.detailedCount} coin detaylı • " +
                            fmtDateTime(scanner.loadedAtMs) +
                            (nextRefreshSec()?.let { " • sonraki yenileme ${it}sn" } ?: "")
                    } else {
                        "Tarama bekleniyor…"
                    },
                    color = Muted, fontSize = 12.sp
                )
            }
        }

        item { MoodStrip(scanner?.mood) }

        item {
            Text(
                "Skorlar güven skorudur, garanti değil. " +
                    "Eşik $threshold üstü adaylar listelenir" +
                    (topPicks?.let {
                        " • ${it.scannedCount} coin skorlandı • " +
                            fmtDateTime(it.computedAtMs)
                    } ?: "") + ".",
                color = Muted, fontSize = 12.sp
            )
        }

        item {
            PickHeroCard(
                direction = PickDirection.DIP_LONG,
                topPicks = topPicks,
                picksLoading = picksLoading,
                picksError = picksError,
                onCoin = onCoin
            )
        }
        item {
            PickHeroCard(
                direction = PickDirection.TEPE_SHORT,
                topPicks = topPicks,
                picksLoading = picksLoading,
                picksError = picksError,
                onCoin = onCoin
            )
        }

        item { SectionTitle("Takip listem") }
        if (watchStats.isEmpty()) {
            item { EmptyText("Takip listesi boş. Takip sekmesinden coin ekle.") }
        } else {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(watchStats, key = { it.symbol }) { coin ->
                        val change = coin.ticker?.change24hPct ?: 0.0
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(16.dp))
                                .background(CardBg)
                                .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
                                .clickable { onCoin(coin.symbol) }
                                .padding(horizontal = 12.dp, vertical = 10.dp)
                        ) {
                            Column {
                                Text(
                                    baseName(coin.symbol),
                                    fontWeight = FontWeight.Bold, fontSize = 14.sp
                                )
                                Text(
                                    fmtPct(change) + " / 24s",
                                    color = if (change >= 0) Green else Red,
                                    fontWeight = FontWeight.Bold, fontSize = 13.sp
                                )
                                Text(
                                    fmtPrice(coin.ticker?.lastPrice ?: 0.0),
                                    color = Muted, fontSize = 11.sp
                                )
                            }
                        }
                    }
                }
            }
        }

        item { SectionTitle("Isı haritası (hacme göre ilk 64, 24s %)") }
        item { HeatMap(heatTop) { coin -> onCoin(coin.symbol) } }

        item { LiquidationPreview(onCoin) }

        if (newListings.isNotEmpty() || statusFlags.isNotEmpty()) {
            item {
                CardBox {
                    Text(
                        "Yeni listelenenler / durum değişimi",
                        fontWeight = FontWeight.Bold, fontSize = 16.sp
                    )
                    Text(
                        "exchangeInfo karşılaştırmasından tespit edildi, resmi duyuru değil.",
                        color = Muted, fontSize = 12.sp
                    )
                    newListings.forEach { listing ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onCoin(listing.symbol) }
                                .padding(vertical = 4.dp)
                        ) {
                            Text(
                                baseName(listing.symbol),
                                fontWeight = FontWeight.Bold, fontSize = 14.sp,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                "YENİ • " + fmtDateTime(listing.firstSeenMs),
                                color = Green, fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                    statusFlags.forEach { flag ->
                        Text(flag, color = Red, fontSize = 12.sp)
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

// ---------- market mood ----------

@Composable
private fun MoodStrip(mood: MarketMood?) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MoodCard(
            label = "BTC dominansı",
            value = mood?.btcDominancePct?.let {
                String.format(Locale.US, "%%%.1f", it)
            } ?: "veri yok",
            valueColor = Color.White,
            sub = "CoinGecko",
            modifier = Modifier.weight(1f)
        )
        MoodCard(
            label = "Korku/Açgözlülük",
            value = mood?.fearGreed?.toString() ?: "veri yok",
            valueColor = when {
                mood?.fearGreed == null -> Color.White
                mood.fearGreed >= 75 -> Red
                mood.fearGreed <= 25 -> Green
                else -> Amber
            },
            sub = mood?.fearGreedLabel ?: "alternative.me",
            modifier = Modifier.weight(1f)
        )
        MoodCard(
            label = "BTC 24s",
            value = mood?.btcChange24hPct?.let { fmtPct(it) } ?: "veri yok",
            valueColor = if ((mood?.btcChange24hPct ?: 0.0) >= 0) Green else Red,
            sub = "Binance",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun MoodCard(
    label: String,
    value: String,
    valueColor: Color,
    sub: String,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(CardBg)
            .border(1.dp, BorderColor, RoundedCornerShape(16.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp)
    ) {
        Column {
            Text(label, color = Muted, fontSize = 11.sp, maxLines = 1)
            Text(
                value, color = valueColor,
                fontWeight = FontWeight.Bold, fontSize = 16.sp, maxLines = 1
            )
            Text(sub, color = Muted, fontSize = 11.sp, maxLines = 1)
        }
    }
}

// ---------- top picks hero cards ----------

@Composable
private fun PickHeroCard(
    direction: PickDirection,
    topPicks: TopPicks?,
    picksLoading: Boolean,
    picksError: String?,
    onCoin: (String) -> Unit
) {
    val isLong = direction == PickDirection.DIP_LONG
    val color = if (isLong) Green else Red
    val title = if (isLong) {
        "En Güçlü Dip Long Adayları"
    } else {
        "En Güçlü Tepe Short Adayları"
    }
    val picks = if (isLong) {
        topPicks?.dipLongs.orEmpty()
    } else {
        topPicks?.tepeShorts.orEmpty()
    }
    val bestScore = if (isLong) {
        topPicks?.bestDipScore ?: 0
    } else {
        topPicks?.bestShortScore ?: 0
    }
    val threshold = topPicks?.threshold ?: Confluence.MIN_SCORE

    var showAll by rememberSaveable(direction) { mutableStateOf(false) }
    var expandedSymbol by remember(direction) { mutableStateOf<String?>(null) }

    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(10.dp)
                    .clip(CircleShape)
                    .background(color)
            )
            Spacer(Modifier.width(8.dp))
            Text(
                title, fontWeight = FontWeight.Bold, fontSize = 16.sp,
                modifier = Modifier.weight(1f)
            )
            if (picksLoading) {
                CircularProgressIndicator(
                    color = Accent,
                    modifier = Modifier.size(14.dp),
                    strokeWidth = 2.dp
                )
                Spacer(Modifier.width(6.dp))
            }
            Text("eşik $threshold", color = Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.height(6.dp))

        when {
            picks.isEmpty() && picksLoading && topPicks == null -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = Accent,
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(8.dp))
                    Text("Skorlar hesaplanıyor…", color = Muted, fontSize = 13.sp)
                }
            }
            picks.isEmpty() && topPicks == null && picksError != null -> {
                Text(picksError, color = Red, fontSize = 13.sp)
            }
            picks.isEmpty() && topPicks == null -> {
                Text("Tarama bekleniyor…", color = Muted, fontSize = 13.sp)
            }
            picks.isEmpty() -> {
                VerdictBadge(gir = false, isLong = isLong, big = true)
                Spacer(Modifier.height(6.dp))
                Text(
                    "Şu an güçlü aday yok, bekle.",
                    color = Amber, fontWeight = FontWeight.Bold, fontSize = 14.sp
                )
                Text(
                    "En iyi skor $bestScore / eşik $threshold",
                    color = Muted, fontSize = 12.sp
                )
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(
                    progress = { (bestScore / 100f).coerceIn(0f, 1f) },
                    color = Amber,
                    trackColor = BorderColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(5.dp)
                        .clip(RoundedCornerShape(percent = 50))
                )
            }
            else -> {
                val visible = if (showAll) picks.take(5) else picks.take(3)
                visible.forEachIndexed { index, pick ->
                    if (index > 0) {
                        Spacer(Modifier.height(8.dp))
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(BorderColor)
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    PickRow(
                        pick = pick,
                        color = color,
                        threshold = threshold,
                        expanded = expandedSymbol == pick.symbol,
                        onToggleDetail = {
                            expandedSymbol =
                                if (expandedSymbol == pick.symbol) null else pick.symbol
                        },
                        onCoin = { onCoin(pick.symbol) }
                    )
                }
                if (picks.size > 3) {
                    TextButton(onClick = { showAll = !showAll }) {
                        Text(
                            if (showAll) {
                                "Daha az göster"
                            } else {
                                "Tümünü gör (${minOf(5, picks.size)})"
                            },
                            color = Accent, fontSize = 13.sp
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PickRow(
    pick: TopPick,
    color: Color,
    threshold: Int,
    expanded: Boolean,
    onToggleDetail: () -> Unit,
    onCoin: () -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            VerdictBadge(
                gir = pick.girMi(threshold),
                isLong = pick.direction == PickDirection.DIP_LONG,
                big = true
            )
            Spacer(Modifier.width(8.dp))
            Text(
                pick.verdictReason(threshold),
                color = if (pick.girMi(threshold)) color else Amber,
                fontSize = 12.sp,
                modifier = Modifier.weight(1f)
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(8.dp))
                .clickable { onCoin() }
                .padding(vertical = 2.dp)
        ) {
            ScoreBadge(pick.score, color)
            Spacer(Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        baseName(pick.symbol),
                        fontWeight = FontWeight.Bold, fontSize = 15.sp,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        fmtPct(pick.change24hPct) + " / 24s",
                        color = if (pick.change24hPct >= 0) Green else Red,
                        fontWeight = FontWeight.Bold, fontSize = 13.sp
                    )
                }
                Text(
                    fmtPrice(pick.price) + " • giriş " +
                        fmtPrice(pick.entryLow) + "–" + fmtPrice(pick.entryHigh),
                    color = Muted, fontSize = 12.sp
                )
                Row {
                    Text("Stop ", color = Muted, fontSize = 12.sp)
                    Text(fmtPrice(pick.stopPrice), color = Red, fontSize = 12.sp)
                    Text(" • Hedef ", color = Muted, fontSize = 12.sp)
                    Text(fmtPrice(pick.targetPrice), color = Green, fontSize = 12.sp)
                }
                if (pick.triggerText.isNotBlank()) {
                    Text(
                        "Tetik: " + pick.triggerText,
                        color = Amber, fontSize = 12.sp
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        LinearProgressIndicator(
            progress = { (pick.score / 100f).coerceIn(0f, 1f) },
            color = color,
            trackColor = BorderColor,
            modifier = Modifier
                .fillMaxWidth()
                .height(5.dp)
                .clip(RoundedCornerShape(percent = 50))
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Text(
                if (expanded) "Skor detayı ▴" else "Skor detayı ▾",
                color = Accent, fontSize = 12.sp,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onToggleDetail() }
                    .padding(horizontal = 6.dp, vertical = 4.dp)
            )
        }
        if (expanded) {
            StatLine(
                "10\$ riskle pozisyon",
                String.format(Locale.US, "%,.0f\$", pick.positionFor10UsdRisk)
            )
            ComponentChecklist(pick.components)
        }
    }
}

// ---------- liquidation preview ----------

@Composable
private fun LiquidationPreview(onCoin: (String) -> Unit) {
    // Recompute aggregates only when a new (1s-throttled) snapshot lands.
    val snapshot = LiquidationFeed.events
    val tops = remember(snapshot) { LiquidationFeed.topSymbols() }
    val events = remember(snapshot) { LiquidationFeed.recent(5) }
    CardBox {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Likidasyon akışı",
                fontWeight = FontWeight.Bold, fontSize = 16.sp,
                modifier = Modifier.weight(1f)
            )
            Text(LiquidationFeed.status, color = Muted, fontSize = 11.sp)
        }
        Text(
            "Binance/Bybit/OKX herkese açık akışı",
            color = Muted, fontSize = 12.sp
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
        if (events.isEmpty()) {
            Text(
                "Henüz likidasyon baskısı gelmedi veya akış bağlanamadı.",
                color = Muted, fontSize = 13.sp
            )
        } else {
            events.forEach { event ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .clickable { onCoin(event.symbol) }
                        .padding(vertical = 3.dp)
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            baseName(event.symbol),
                            fontWeight = FontWeight.Bold, fontSize = 13.sp
                        )
                        Text(
                            (if (event.longLiquidated) "LONG likide" else "SHORT likide") +
                                " • " + event.exchange + " • " +
                                fmtDateTime(event.timeMs),
                            color = Muted, fontSize = 11.sp
                        )
                    }
                    Text(
                        String.format(Locale.US, "%,.0f\$", event.quoteValue),
                        color = if (event.longLiquidated) Red else Green,
                        fontWeight = FontWeight.Bold, fontSize = 13.sp
                    )
                }
            }
        }
    }
}
