package com.vims.app.util

/**
 * Client Dec 2 (shared v1.29.0 `warnOptions`): the recall warning mark, an electrical-hazard style triangle (white inside, red
 * outline, red lightning bolt), drawn from these points in code: [com.vims.app.ui.theme.VIcons.recallWarning] in the app and
 * [com.vims.app.report.RecallMarkSpan] in the report PDF. No image asset (the client's sample picture is not licensed).
 * Coordinates are on a 24 × 24 box.
 */
object RecallMark {
    const val SIZE = 24f
    /** Triangle corners (apex, bottom right, bottom left); stroked with round joins so the corners read as rounded. */
    val triangle = floatArrayOf(12f, 2.6f, 22.6f, 21f, 1.4f, 21f)
    const val STROKE = 1.9f
    /** Lightning bolt, filled. */
    val bolt = floatArrayOf(13.2f, 8f, 8.9f, 14.3f, 11.7f, 14.3f, 10.7f, 18.7f, 15.1f, 12.4f, 12.3f, 12.4f)
    /** Red #D32F2F (5:1 on white), and the white inside so the mark also reads on a selected (blue) option button. */
    const val RED = 0xFFD32F2F.toInt()
    const val INSIDE = 0xFFFFFFFF.toInt()
    const val DESCRIPTION = "Recall warning"

    /** SVG path data of a closed polygon ("M12,2.6L22.6,21L1.4,21Z"). */
    fun pathData(points: FloatArray): String = buildString {
        for (i in points.indices step 2) append(if (i == 0) "M" else "L").append(points[i]).append(',').append(points[i + 1])
        append('Z')
    }
}
