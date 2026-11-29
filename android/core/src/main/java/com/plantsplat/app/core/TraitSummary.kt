package com.plantsplat.app.core

import kotlin.math.max
import kotlin.math.min

/** Traits of one segment in cm, cm2 and cm3 (as in traits.json). Null hull = could not be computed. */
data class SegmentTraits(
    val name: String,
    val category: String,
    val heightCm: Double,
    val volumeCm3: Double,
    val areaCm2: Double,
    val hullVolumeCm3: Double?,
    val hullAreaCm2: Double?,
    val leafAreaOneSideCm2: Double,
)

/**
 * Traits of one category: height as mean (and range) over its segments, the other traits as totals.
 * Hull totals are sums of each segment's own convex hull (not the hull around all of them).
 */
data class CategoryTraits(
    val category: String,
    val segments: Int,
    val heightMeanCm: Double,
    val heightMinCm: Double,
    val heightMaxCm: Double,
    val volumeCm3: Double,
    val areaCm2: Double,
    val hullVolumeCm3: Double,
    val hullAreaCm2: Double,
    val leafAreaOneSideCm2: Double,
) {
    fun toMap(): Map<String, Any> = linkedMapOf(
        "category" to category, "segments" to segments,
        "height_mean_cm" to r(heightMeanCm), "height_min_cm" to r(heightMinCm), "height_max_cm" to r(heightMaxCm),
        "volume_total_cm3" to r(volumeCm3), "surface_area_total_cm2" to r(areaCm2),
        "hull_volume_total_cm3" to r(hullVolumeCm3), "hull_area_total_cm2" to r(hullAreaCm2),
        "leaf_area_one_side_total_cm2" to r(leafAreaOneSideCm2),
    )

    private fun r(v: Double) = Math.round(v * 1000) / 1000.0

    companion object {
        val CSV_COLUMNS = listOf(
            "category", "segments", "height_mean_cm", "height_min_cm", "height_max_cm", "volume_total_cm3",
            "surface_area_total_cm2", "hull_volume_total_cm3", "hull_area_total_cm2", "leaf_area_one_side_total_cm2",
        )
    }
}

object TraitSummary {
    /** One summary per category, in the order the categories first appear. */
    fun byCategory(rows: List<SegmentTraits>): List<CategoryTraits> =
        rows.groupBy { it.category }.map { (cat, list) ->
            var lo = Double.MAX_VALUE; var hi = -Double.MAX_VALUE
            for (s in list) { lo = min(lo, s.heightCm); hi = max(hi, s.heightCm) }
            CategoryTraits(
                category = cat,
                segments = list.size,
                heightMeanCm = list.sumOf { it.heightCm } / list.size,
                heightMinCm = lo,
                heightMaxCm = hi,
                volumeCm3 = list.sumOf { it.volumeCm3 },
                areaCm2 = list.sumOf { it.areaCm2 },
                hullVolumeCm3 = list.sumOf { it.hullVolumeCm3 ?: 0.0 },
                hullAreaCm2 = list.sumOf { it.hullAreaCm2 ?: 0.0 },
                leafAreaOneSideCm2 = list.sumOf { it.leafAreaOneSideCm2 },
            )
        }
}
