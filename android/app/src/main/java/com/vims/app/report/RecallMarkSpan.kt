package com.vims.app.report

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ReplacementSpan
import com.vims.app.util.RecallMark

/**
 * Client Dec 2 (shared v1.29.0 `warnOptions`): the recall warning mark in the report's text, after a recalled panel brand. Drawn as
 * vector shapes from [RecallMark] (white triangle, red outline, red lightning bolt), the same mark as the app's option buttons,
 * about the height of the text's capitals, centered on the line.
 */
class RecallMarkSpan : ReplacementSpan() {
    override fun getSize(paint: Paint, text: CharSequence?, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int {
        fm?.let { paint.getFontMetricsInt(it) }
        return Math.ceil(paint.textSize * 1.15).toInt()
    }

    override fun draw(canvas: Canvas, text: CharSequence?, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, paint: Paint) {
        val side = paint.textSize * 1.1f
        val s = side / RecallMark.SIZE
        val fm = paint.fontMetrics
        val t = y + (fm.ascent + fm.descent) / 2f - side / 2f
        canvas.save()
        canvas.translate(x + (paint.textSize * 1.15f - side) / 2f, t)
        canvas.scale(s, s)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val tri = polygon(RecallMark.triangle)
        p.style = Paint.Style.FILL; p.color = RecallMark.INSIDE
        canvas.drawPath(tri, p)
        p.style = Paint.Style.STROKE; p.color = RecallMark.RED; p.strokeWidth = RecallMark.STROKE
        p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND
        canvas.drawPath(tri, p)
        p.style = Paint.Style.FILL
        canvas.drawPath(polygon(RecallMark.bolt), p)
        canvas.restore()
    }

    private fun polygon(pts: FloatArray) = Path().apply {
        moveTo(pts[0], pts[1])
        for (i in 2 until pts.size step 2) lineTo(pts[i], pts[i + 1])
        close()
    }

    companion object {
        /** Appends a no-break space and the mark (over U+FFFC) to [sb]. */
        fun append(sb: SpannableStringBuilder) {
            sb.append(' ')
            val st = sb.length
            sb.append('￼')
            sb.setSpan(RecallMarkSpan(), st, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }
}
