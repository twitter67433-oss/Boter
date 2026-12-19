package com.onur.pumpdump

data class Candle(
    val openTime: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val quoteVolume: Double
)

data class Ticker(
    val symbol: String,
    val lastPrice: Double,
    val change24hPct: Double,
    val quoteVolume24h: Double
)

data class PumpEvent(
    val startTime: Long,
    val peakTime: Long,
    val startPrice: Double,
    val peakPrice: Double,
    val gainPct: Double,
    val daysToPeak: Int,
    /** Days from peak until close <= peak * 0.70, null if not happened yet. */
    val dumpDays: Int?,
    /** Worst drop from peak within 60 days after peak, percent (negative). */
    val maxDropPct: Double
)

data class CoinStats(
    val symbol: String,
    val ticker: Ticker?,
    val daily: List<Candle>,
    val pumps: List<PumpEvent>,
    val avgGainPct: Double,
    val avgDumpDays: Double?,
    val cycleDays: Double?,
    val sweepCount: Int,
    val lastSweepTime: Long?,
    /** Available daily history in days (<365 for newly listed coins). */
    val historyDays: Int = daily.size
)

data class CrashedCoin(
    val symbol: String,
    val highPrice: Double,
    val highTime: Long,
    val currentPrice: Double,
    val dropPct: Double,
    val runUpMultiple: Double,
    val daysSincePeak: Int,
    val historyDays: Int = 365
)

data class EarlyCandidate(
    val symbol: String,
    val price: Double,
    val change8hPct: Double,
    val greenRatio: Double,
    val volumeRatio: Double,
    val riseStartTime: Long,
    val nightStart: Boolean,
    val target15Price: Double,
    val invalidationPrice: Double,
    val score: Int
)

data class ShortCandidate(
    val symbol: String,
    val price: Double,
    val change24hPct: Double,
    val rsi1h: Double,
    val ema7: Double,
    val ema25: Double,
    val ema25DistancePct: Double,
    val fundingPct: Double?,
    val oiChange24hPct: Double?,
    val exhaustionTrigger: Boolean,
    val score: Int
)

data class DipCandidate(
    val symbol: String,
    val price: Double,
    val dropFromHighPct: Double,
    val range14dPct: Double,
    val sweptLowRecently: Boolean,
    val score: Int
)

data class WickCandidate(
    val symbol: String,
    val rangePrice: Double,
    val wickHigh: Double,
    val wickPct: Double,
    val repeatCount: Int,
    val lastWickTime: Long,
    /** Position size in USD so that stop above wick high risks 10 USD. */
    val positionFor10UsdRisk: Double
)

data class TfSummary(
    val label: String,
    val trend: String,
    val rsi: Double,
    val ema7: Double,
    val ema25: Double,
    val ema99: Double
)

data class ProPanel(
    val symbol: String,
    val price: Double,
    val timeframes: List<TfSummary>,
    val fundingPct: Double?,
    val oiChange24hPct: Double?,
    val longShortRatio: Double?,
    val high1y: Double?,
    val low1y: Double?,
    val liqZones: List<LiqZone> = emptyList(),
    val whales: List<WhaleTrade> = emptyList(),
    val whaleBuyQuote1h: Double = 0.0,
    val whaleSellQuote1h: Double = 0.0
)

/** Estimated stop/liquidation zone. NOT a real liquidation map. */
data class LiqZone(
    val price: Double,
    val above: Boolean,
    val distancePct: Double,
    val reason: String,
    val strength: Int
)

data class WhaleTrade(
    val symbol: String,
    val price: Double,
    val quoteValue: Double,
    val buy: Boolean,
    val timeMs: Long
)

data class PriceAlarm(
    val id: Long,
    val symbol: String,
    val targetPrice: Double,
    val above: Boolean,
    val createdAtMs: Long,
    val active: Boolean = true
)

data class TradeEntry(
    val id: Long,
    val dateMs: Long,
    val symbol: String,
    val isLong: Boolean,
    val entryPrice: Double,
    val exitPrice: Double,
    val positionUsd: Double,
    val commissionUsd: Double
) {
    val netPnlUsd: Double
        get() {
            if (entryPrice <= 0) return -commissionUsd
            val move = (exitPrice / entryPrice - 1.0) * if (isLong) 1.0 else -1.0
            return positionUsd * move - commissionUsd
        }
}

data class NewListing(
    val symbol: String,
    val firstSeenMs: Long
)

/** One real liquidation print from a public exchange feed. */
data class LiquidationEvent(
    val exchange: String,
    val symbol: String,
    /** True if a long position was liquidated. */
    val longLiquidated: Boolean,
    val price: Double,
    /** Approximate USD value (OKX uses contract value from instruments). */
    val quoteValue: Double,
    val timeMs: Long
)

data class FundingExtreme(
    val symbol: String,
    val fundingPct: Double,
    val change24hPct: Double
)

data class VolumeSpike(
    val symbol: String,
    val price: Double,
    val ratio: Double,
    val change1hPct: Double
)

data class MarketMood(
    val btcDominancePct: Double?,
    val fearGreed: Int?,
    val fearGreedLabel: String?,
    val btcChange24hPct: Double?
)

data class BacktestResult(
    val setup: String,
    val samples: Int,
    val hits: Int
) {
    val hitRatePct: Double
        get() = if (samples == 0) 0.0 else hits * 100.0 / samples
}

data class SqueezeCandidate(
    val symbol: String,
    val price: Double,
    val bandwidthPercentile: Double,
    val trend: String,
    val volumeRatio: Double
)

data class DepthWalls(
    val symbol: String,
    val bidWallPrice: Double?,
    val bidWallUsd: Double,
    val bidDistancePct: Double?,
    val askWallPrice: Double?,
    val askWallUsd: Double,
    val askDistancePct: Double?
)

data class LsExtreme(
    val symbol: String,
    val ratio: Double,
    val change24hPct: Double
)

// ---------- confluence top picks ----------

/** Direction of a confluence pick: dip long vs overextended-top short. */
enum class PickDirection { DIP_LONG, TEPE_SHORT }

/**
 * One transparent scoring component. [passed] = null means "veri yok"
 * (no data): the component earns 0 and its [maxPoints] is excluded from
 * the normalization denominator.
 */
data class ScoreComponent(
    val label: String,
    val passed: Boolean?,
    val valueText: String,
    val points: Double,
    val maxPoints: Double
)

/**
 * Strongest combined-signal candidate. [score] is a confidence score
 * (güven skoru) out of 100, never a guarantee. Entry/stop/target are
 * levels derived from base/wick structure; [positionFor10UsdRisk] is the
 * USD position size so that hitting the stop risks 10 USD.
 */
data class TopPick(
    val symbol: String,
    val direction: PickDirection,
    val score: Int,
    val price: Double,
    val change24hPct: Double,
    val entryLow: Double,
    val entryHigh: Double,
    val stopPrice: Double,
    val targetPrice: Double,
    val positionFor10UsdRisk: Double,
    val triggerText: String,
    val components: List<ScoreComponent>,
    /** True when the entry trigger is already active (not just watch). */
    val triggerActive: Boolean = false
)

/**
 * Ranked confluence picks. Only picks with score >= [threshold] are
 * listed (top 5 per direction). [bestDipScore]/[bestShortScore] are the
 * best raw scores even below threshold (0 if none rankable), so the UI
 * can honestly say "şu an güçlü aday yok, bekle".
 */
data class TopPicks(
    val dipLongs: List<TopPick>,
    val tepeShorts: List<TopPick>,
    val threshold: Int,
    val scannedCount: Int,
    val computedAtMs: Long,
    val bestDipScore: Int,
    val bestShortScore: Int
)

// ---------- scalp (5m direction, 1m entry) ----------

/**
 * One plain scalp verdict. Only produced when 5m direction and the 1m
 * entry trigger align and the combined score passes the threshold.
 * [score] is a confidence score, never a guarantee.
 */
data class ScalpSignal(
    val symbol: String,
    val isLong: Boolean,
    val score: Int,
    val entryPrice: Double,
    val stopPrice: Double,
    val targetPrice: Double,
    /** USD position size so that hitting the stop risks 10 USD. */
    val positionFor10UsdRisk: Double,
    /** One short Turkish line, no technical dump. */
    val reason: String
)

/** Closest coin that did not pass, with the one thing missing. */
data class ScalpNearMiss(
    val symbol: String,
    val isLong: Boolean,
    val score: Int,
    val missingText: String
)

data class ScalpResult(
    val signals: List<ScalpSignal>,
    val nearMiss: ScalpNearMiss?,
    val scannedCount: Int,
    val computedAtMs: Long,
    val threshold: Int
)
