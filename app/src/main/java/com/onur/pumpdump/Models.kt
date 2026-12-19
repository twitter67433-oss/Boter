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
    val lastSweepTime: Long?
)

data class CrashedCoin(
    val symbol: String,
    val highPrice: Double,
    val highTime: Long,
    val currentPrice: Double,
    val dropPct: Double,
    val runUpMultiple: Double,
    val daysSincePeak: Int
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
    val low1y: Double?
)
