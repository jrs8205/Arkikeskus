package org.jrs82.fsclock.mobile.map

import java.util.Locale

private val distances = intArrayOf(
    1, 2, 4, 10, 20, 50, 75, 100, 150, 200, 300, 500, 1000, 1500, 3000, 5000,
    10000, 20000, 30000, 50000, 100000, 200000, 300000, 400000, 500000, 600000,
    800000, 1000000, 2000000, 3000000, 4000000, 5000000, 6000000, 8000000, 10000000, 12000000, 15000000,
)

internal const val SCALE_MARGIN_DP = 8.0
internal const val SCALE_FRAME_DP = 2.0 // Musta kehys ja valkoinen ulkoreuna.
private const val LABEL_GAP_DP = 4.0

internal data class ScaleBarLayout(
    val meters: Int,
    val sections: Int,
    val startDp: Double,
    val lengthDp: Double,
    val showIntermediate: Boolean,
)

/** Taulukon jakorajat ovat kokonaisia tai puolikkaita metrejä tai kilometrejä. */
internal fun scaleBarLabel(meters: Double, locale: Locale): String {
    if (meters == 0.0) return "0"
    val km = meters >= 1000
    val number = (if (km) meters / 1000 else meters).toString().removeSuffix(".0")
    val localized = when (locale.language) {
        "fi", "sv" -> number.replace('.', ',')
        else -> number
    }
    return if (km) "$localized km" else "$localized m"
}

/** [labelWidth] antaa arvon koko leveyden reunuksineen dp-yksiköissä. Otsikot keskitetään jakorajoille. */
internal fun scaleBarLayout(
    metersPerDp: Double,
    widthDp: Double,
    labelWidth: (Double) -> Double,
): ScaleBarLayout? {
    if (!metersPerDp.isFinite() || metersPerDp <= 0 || !widthDp.isFinite() || widthDp <= 0) return null
    val zero = labelWidth(0.0) / 2
    val start = SCALE_MARGIN_DP + maxOf(zero, SCALE_FRAME_DP)
    for (index in distances.indices.reversed()) {
        val meters = distances[index]
        val length = meters / metersPerDp
        val end = start + length
        if (end + SCALE_FRAME_DP > widthDp / 2) continue
        val last = labelWidth(meters.toDouble()) / 2
        if (end + last > widthDp / 2 || length < zero + LABEL_GAP_DP + last) continue

        val sections = when (meters) {
            75, 300, 3000, 30000, 300000, 600000, 3000000, 6000000 -> 3
            else -> 2
        }
        val step = length / sections
        val first = labelWidth(meters.toDouble() / sections) / 2
        val second = if (sections == 3) labelWidth(meters * 2.0 / sections) / 2 else first
        val showIntermediate = step >= zero + LABEL_GAP_DP + first &&
            (sections == 2 || step >= first + LABEL_GAP_DP + second) &&
            step >= second + LABEL_GAP_DP + last
        return ScaleBarLayout(meters, sections, start, length, showIntermediate)
    }
    return null
}
