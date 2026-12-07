package com.vims.app.report

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import java.io.File
import java.io.FileOutputStream

/**
 * Resolution and JPEG quality of the photo copies in the report PDF (client Dec 1: a 200-photo High Detail report must
 * email as a normal Gmail attachment, under 25 MB). The photos stored on the device are never changed.
 */
data class ReportPhotoQuality(
    /** Report photo boxes (section photo pages, Texas / 4-Point picture pages). */
    val dpi: Int = 200,
    /** 75 (not 80): 14.6 MB instead of 16.6 MB for 200 test photos, headroom for busy real photos (foliage, gravel). */
    val jpegQuality: Int = 75,
    /** The one cover photo gets a little more. */
    val coverDpi: Int = 220,
    val coverJpegQuality: Int = 85,
    /**
     * Client Dec 7 (data v1.30 `reportDelivery.photos` = "full"): photos go in as they did before 0.41.2, decoded to at
     * least [ReportPhotos.bitmapFor]'s `fullMaxPx` on the long side and stored losslessly by Skia. The fields above are
     * then unused. Large reports are sent as a Gmail Drive link instead of an attachment.
     */
    val full: Boolean = false,
)

/**
 * Report-sized copies of the inspection photos, for one report. Each photo is center-cropped to its box and scaled to the
 * box's size at [ReportPhotoQuality] dpi (never upscaled), saved as a JPEG in the app cache, and represented on the page by
 * a [PdfJpegSwap] placeholder ([placeholder]); [PdfJpegSwap.rewrite] puts the JPEGs into the finished PDF. [direct] mode
 * returns the scaled bitmap itself instead (fallback when the rewrite can't be done). [close] deletes the cache folder.
 */
internal class ReportPhotos(cacheDir: File, private val quality: ReportPhotoQuality) {
    private val dir = File(cacheDir, "report-photos/${System.nanoTime()}").apply {
        mkdirs()
        // left behind by a report that didn't finish (app killed mid-build)
        val stale = System.currentTimeMillis() - 30 * 60_000L
        parentFile?.listFiles()?.filter { it != this && it.lastModified() < stale }?.forEach { it.deleteRecursively() }
    }
    private val encoded = HashMap<String, JpegImage>()
    private val slots = HashMap<Int, JpegImage>()
    private var nextId = 1
    /** Slot ids drawn since the last [beginPass] (the pass that is written out). */
    val drawn = LinkedHashSet<Int>()
    var direct = false

    fun beginPass() { drawn.clear() }

    fun image(id: Int): JpegImage? = slots[id]

    /**
     * What to draw (with `drawBitmap(bmp, null, box, …)`) for the photo [file] in a box of [boxWIn]×[boxHIn] inches:
     * a placeholder bitmap, or in [direct] mode the scaled photo. Null when the photo can't be read. The caller recycles it.
     */
    fun bitmapFor(file: File, boxWIn: Float, boxHIn: Float, cover: Boolean = false, fullMaxPx: Int = 900): Bitmap? {
        if (quality.full) return original(file, boxWIn / boxHIn, if (cover) 1400 else fullMaxPx)
        val dpi = if (cover) quality.coverDpi else quality.dpi
        if (direct) return scaled(file, boxWIn, boxHIn, dpi)
        val q = if (cover) quality.coverJpegQuality else quality.jpegQuality
        val key = "${file.path}|${file.lastModified()}|${file.length()}|$boxWIn|$boxHIn|$dpi|$q"
        val img = encoded[key] ?: run {
            val bmp = scaled(file, boxWIn, boxHIn, dpi) ?: return null
            val f = File(dir, "p${encoded.size}.jpg")
            FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, q, it) }
            JpegImage(f, bmp.width, bmp.height).also { bmp.recycle(); encoded[key] = it }
        }
        val id = nextId++
        slots[id] = img
        drawn += id
        val rgb = PdfJpegSwap.placeholderRgb(id)
        val px = IntArray(PdfJpegSwap.W * PdfJpegSwap.H) { i ->
            (0xFF shl 24) or ((rgb[i * 3].toInt() and 0xFF) shl 16) or ((rgb[i * 3 + 1].toInt() and 0xFF) shl 8) or (rgb[i * 3 + 2].toInt() and 0xFF)
        }
        return Bitmap.createBitmap(px, PdfJpegSwap.W, PdfJpegSwap.H, Bitmap.Config.ARGB_8888).apply { setHasAlpha(false) }
    }

    /** The photo center-cropped to the box's aspect and scaled to the box at [dpi] (no upscaling). */
    private fun scaled(file: File, boxWIn: Float, boxHIn: Float, dpi: Int): Bitmap? {
        if (!file.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        val c = PhotoScale.crop(o.outWidth, o.outHeight, boxWIn / boxHIn)
        val (tw, th) = PhotoScale.target(boxWIn, boxHIn, c[2], c[3], dpi)
        val s = PhotoScale.sampleSize(c[2], c[3], tw, th)
        val src = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        // the decoder may round the subsampled size; map the crop into the decoded bitmap's pixels
        val fx = src.width.toFloat() / o.outWidth; val fy = src.height.toFloat() / o.outHeight
        val r = Rect((c[0] * fx).toInt(), (c[1] * fy).toInt(), ((c[0] + c[2]) * fx).toInt().coerceAtMost(src.width), ((c[1] + c[3]) * fy).toInt().coerceAtMost(src.height))
        val out = Bitmap.createBitmap(tw, th, Bitmap.Config.ARGB_8888)
        Canvas(out).drawBitmap(src, r, Rect(0, 0, tw, th), Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG))
        src.recycle()
        return out
    }

    /**
     * Full quality (as before 0.41.2): decoded with the largest power-of-two subsample that keeps the long side at or above
     * [maxPx], then center-cropped to the box's aspect [boxAspect] (width / height) without rescaling.
     */
    private fun original(file: File, boxAspect: Float, maxPx: Int): Bitmap? {
        if (!file.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var s = 1
        while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= maxPx) s *= 2
        val src = BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
        val c = PhotoScale.crop(src.width, src.height, boxAspect)
        if (c[0] == 0 && c[1] == 0 && c[2] == src.width && c[3] == src.height) return src
        return Bitmap.createBitmap(src, c[0], c[1], c[2].coerceAtLeast(1), c[3].coerceAtLeast(1)).also { if (it !== src) src.recycle() }
    }

    fun close() { dir.deleteRecursively() }
}
