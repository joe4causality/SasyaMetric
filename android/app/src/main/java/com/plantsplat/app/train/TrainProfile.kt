package com.plantsplat.app.train

import kotlinx.coroutines.flow.MutableStateFlow

/**
 * On-phone training profiles (calibrated on a Pixel 9 / Mali-G715, see docs/ARCHITECTURE.md §5).
 * Densification (growth) stops at 60 % of the steps so the model can settle before export.
 */
enum class TrainProfile(
    val label: String,
    val steps: Int,
    val maxRes: Int,
    val shDegree: Int,
    val maxSplats: Int,
    val estimate: String,
    val note: String,
) {
    QUICK("Quick", 3_000, 640, 1, 100_000, "≈10 min", "Fast preview"),
    STANDARD("Standard", 6_000, 800, 1, 200_000, "≈27 min", "Recommended for measurements"),
    HIGH("High", 10_000, 960, 3, 350_000, "1.5 h+", "Most detail – keep the phone on the charger");

    val growthStop: Int get() = steps * 6 / 10
}

/** Live state of the current/last training run, shared by [TrainingService] and the UI. */
data class TrainStatus(
    val scanId: String,
    val profile: TrainProfile,
    val phase: String,
    val iter: Int,
    val total: Int,
    val trainSeconds: Double,
    val stepsPerSecond: Double,
    val etaSeconds: Double,
    val splats: Int,
    val message: String,
    val startedAtMs: Long,
) {
    val active: Boolean get() = phase == "starting" || phase == "loading" || phase == "training"
    val fraction: Float get() = if (total > 0) (iter.toFloat() / total).coerceIn(0f, 1f) else 0f
}

object TrainingRepository {
    val status = MutableStateFlow<TrainStatus?>(null)
}
