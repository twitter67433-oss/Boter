package com.onur.pumpdump

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.Locale

// ---------- plain verdict badge (shared: Scalp, Özet, Yakala) ----------

/**
 * The one-word answer the user asked for: GİR (green long / red short)
 * or GİRME — bekle (muted). Score/detail stays behind tap.
 */
@Composable
fun VerdictBadge(gir: Boolean, isLong: Boolean, big: Boolean = false) {
    val bg = when {
        !gir -> BorderColor
        isLong -> Green
        else -> Red
    }
    val fg = if (gir) Color.Black else Muted
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(bg)
            .padding(
                horizontal = if (big) 14.dp else 8.dp,
                vertical = if (big) 6.dp else 3.dp
            )
    ) {
        Text(
            when {
                gir && isLong -> "GİR LONG"
                gir -> "GİR SHORT"
                big -> "GİRME — bekle"
                else -> "GİRME"
            },
            color = fg,
            fontWeight = FontWeight.Bold,
            fontSize = if (big) 18.sp else 11.sp,
            maxLines = 1
        )
    }
}

/** TopPick verdict: score over threshold AND trigger already active. */
fun TopPick.girMi(threshold: Int): Boolean =
    score >= threshold && triggerActive

/** One short reason line for a TopPick verdict. */
fun TopPick.verdictReason(threshold: Int): String = when {
    girMi(threshold) -> triggerText.substringBefore(";")
    score < threshold -> "Skor yetersiz ($score/$threshold), bekle"
    else -> triggerText.substringBefore(";")
}

// ---------- Scalp tab: 5m direction, 1m entry, plain verdict ----------

@Composable
fun ScalpScreen(
    universe: Repository.Universe,
    scanner: Repository.Scanner?,
    topPicks: TopPicks?,
    settings: AppSettings,
    onCoin: (String) -> Unit
) {
    val context = LocalContext.current
    var result by remember { mutableStateOf<ScalpResult?>(null) }
    var loading by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var countdown by remember { mutableIntStateOf(30) }
    var reloadTick by remember { mutableIntStateOf(0) }
    val seenSignals = remember { mutableSetOf<String>() }

    val symbols = remember(universe, scanner) {
        Repository.scalpSymbols(universe.watchlistSymbols, scanner, universe)
    }
    val confluenceScores = remember(topPicks) {
        val map = mutableMapOf<String, Int>()
        topPicks?.let { picks ->
            (picks.dipLongs + picks.tepeShorts).forEach {
                map[it.symbol] = it.score
            }
        }
        map
    }

    LaunchedEffect(symbols, reloadTick) {
        while (true) {
            loading = true
            try {
                val fresh = Repository.loadScalp(
                    symbols, confluenceScores, force = reloadTick > 0
                )
                result = fresh
                error = null
                // Sound/vibration only for a GİR that just appeared.
                val currentKeys = fresh.signals
                    .map { it.symbol + if (it.isLong) "_L" else "_S" }
                    .toSet()
                val newOnes = currentKeys - seenSignals
                if (newOnes.isNotEmpty() && settings.scalpSoundEnabled) {
                    alertFeedback(context)
                }
                seenSignals.clear()
                seenSignals.addAll(currentKeys)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = "Scalp taraması yapılamadı: ${e.message}"
            } finally {
                loading = false
            }
            countdown = 30
            while (countdown > 0) {
                delay(1000)
                countdown--
            }
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Scalp",
                        fontSize = 20.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    if (loading) {
                        CircularProgressIndicator(
                            color = Accent,
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(Modifier.width(8.dp))
                    }
                    Button(onClick = { reloadTick++ }) {
                        Text("Şimdi tara", fontSize = 13.sp)
                    }
                }
                Text(
                    "5dk yön, 1dk giriş. Sadece net fırsat varsa GİR der." +
                        (result?.let {
                            " ${it.scannedCount} coin tarandı • " +
                                fmtDateTime(it.computedAtMs)
                        } ?: "") +
                        " • sonraki tarama ${countdown}sn",
                    color = Muted, fontSize = 12.sp
                )
                Text(
                    "Fren: 10\$ risk • günlük -50\$ stop • +50\$'de dur — " +
                        "istatistik, garanti değil",
                    color = Amber, fontSize = 11.sp
                )
            }
        }

        val r = result
        when {
            r == null && error != null -> item {
                CardBox {
                    Text("Veri alınamadı", color = Red, fontWeight = FontWeight.Bold)
                    Text(error ?: "", color = Muted, fontSize = 13.sp)
                }
            }
            r == null -> item {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(
                        color = Accent,
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.width(10.dp))
                    Text(
                        "5dk yön + 1dk giriş taranıyor…",
                        color = Muted, fontSize = 14.sp
                    )
                }
            }
            r.signals.isEmpty() -> item {
                CardBox {
                    VerdictBadge(gir = false, isLong = true, big = true)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Şu an girme — fırsat yok.",
                        fontWeight = FontWeight.Bold, fontSize = 16.sp
                    )
                    r.nearMiss?.let { miss ->
                        Text(
                            "En yakın: " + baseName(miss.symbol) +
                                (if (miss.isLong) " (long)" else " (short)") +
                                " — " + miss.missingText + ".",
                            color = Muted, fontSize = 13.sp
                        )
                    }
                }
            }
            else -> items(
                r.signals,
                key = { it.symbol + if (it.isLong) "_L" else "_S" }
            ) { signal ->
                ScalpSignalCard(signal) { onCoin(signal.symbol) }
            }
        }
        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun ScalpSignalCard(signal: ScalpSignal, onClick: () -> Unit) {
    val color = if (signal.isLong) Green else Red
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(CardBg)
            .border(2.dp, color, RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(14.dp)
    ) {
        Column {
            Row(verticalAlignment = Alignment.CenterVertically) {
                VerdictBadge(gir = true, isLong = signal.isLong, big = true)
                Spacer(Modifier.width(10.dp))
                Text(
                    baseName(signal.symbol),
                    fontWeight = FontWeight.Bold, fontSize = 22.sp,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "skor " + signal.score,
                    color = Muted, fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(8.dp))
            Row {
                Text("Giriş ", color = Muted, fontSize = 14.sp)
                Text(
                    fmtPrice(signal.entryPrice),
                    fontWeight = FontWeight.Bold, fontSize = 14.sp
                )
                Text("  •  Stop ", color = Muted, fontSize = 14.sp)
                Text(fmtPrice(signal.stopPrice), color = Red, fontSize = 14.sp)
                Text("  •  Hedef ", color = Muted, fontSize = 14.sp)
                Text(fmtPrice(signal.targetPrice), color = Green, fontSize = 14.sp)
            }
            Text(
                "10\$ riskle pozisyon " +
                    String.format(Locale.US, "%,.0f\$", signal.positionFor10UsdRisk),
                color = Muted, fontSize = 13.sp
            )
            Text(signal.reason, color = color, fontSize = 13.sp)
            Text(
                "Detay için dokun",
                color = Accent, fontSize = 12.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

private fun alertFeedback(context: Context) {
    try {
        val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE)
            as? Vibrator
        if (vibrator != null && vibrator.hasVibrator()) {
            if (Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(
                    VibrationEffect.createWaveform(longArrayOf(0, 200, 100, 200), -1)
                )
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(longArrayOf(0, 200, 100, 200), -1)
            }
        }
    } catch (e: Exception) {
        // Vibration is best-effort.
    }
    try {
        val tone = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 80)
        tone.startTone(ToneGenerator.TONE_PROP_BEEP, 250)
    } catch (e: Exception) {
        // Sound is best-effort.
    }
}
