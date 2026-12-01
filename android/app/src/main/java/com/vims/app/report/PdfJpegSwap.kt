package com.vims.app.report

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.Inflater

/** A JPEG file to put in the PDF in place of a placeholder image. */
data class JpegImage(val file: File, val width: Int, val height: Int)

/**
 * Client Dec 1 (report too big to email): android.graphics.pdf.PdfDocument (Skia) stores every drawn bitmap losslessly
 * (Flate), about 1.2 MB per report photo. So the generator draws a tiny placeholder bitmap ([W]×[H] pixels whose bytes
 * carry a magic tag and a slot id) in each photo's box, and [rewrite] swaps each placeholder image object in Skia's output
 * for the photo's JPEG (DCTDecode) at print resolution. Images map to the unit square in PDF, so the JPEG lands in exactly
 * the placeholder's box, under the same clip. Text, lines and every other object are copied byte for byte; only the xref
 * offsets are rewritten. Pure JVM (unit tested). Anything unexpected throws [PdfFormatException]; the generator then falls
 * back to drawing the photos directly.
 */
object PdfJpegSwap {
    const val W = 16
    const val H = 2
    private val MAGIC = "VIMSJPG1".toByteArray(Charsets.ISO_8859_1)

    class PdfFormatException(msg: String) : IOException(msg)

    /** RGB bytes (W × H × 3) of the placeholder for slot [id]: magic, id (big-endian), then a checksum pattern. */
    fun placeholderRgb(id: Int): ByteArray {
        val b = ByteArray(W * H * 3)
        MAGIC.copyInto(b)
        b[8] = (id ushr 24).toByte(); b[9] = (id ushr 16).toByte(); b[10] = (id ushr 8).toByte(); b[11] = id.toByte()
        for (i in 12 until b.size) b[i] = ((id * 31 + i * 7) and 0xFF).toByte()
        return b
    }

    /** The slot id carried by placeholder pixels, or null when the bytes aren't a placeholder. */
    fun placeholderId(rgb: ByteArray): Int? {
        if (rgb.size != W * H * 3) return null
        for (i in MAGIC.indices) if (rgb[i] != MAGIC[i]) return null
        val id = ((rgb[8].toInt() and 0xFF) shl 24) or ((rgb[9].toInt() and 0xFF) shl 16) or ((rgb[10].toInt() and 0xFF) shl 8) or (rgb[11].toInt() and 0xFF)
        return if (placeholderRgb(id).contentEquals(rgb)) id else null
    }

    private val OBJ = Regex("""(\d+) (\d+) obj""")
    private val LENGTH = Regex("""/Length (\d+)(\s+\d+\s+R)?""")
    private fun intKey(dict: String, key: String): Int? = Regex("""/$key (\d+)""").find(dict)?.groupValues?.get(1)?.toInt()

    /**
     * Copies the PDF from [src] to [dst], replacing placeholder images with the JPEGs [images] returns for their ids.
     * Expects Skia's layout: `N 0 obj` lines, direct stream lengths, a classic xref table. Returns the ids replaced.
     */
    fun rewrite(src: InputStream, dst: OutputStream, images: (Int) -> JpegImage?): Set<Int> {
        val inp = src.buffered(1 shl 16)
        val out = Counting(dst.buffered(1 shl 16))
        val offsets = HashMap<Int, Long>()
        val replaced = LinkedHashSet<Int>()
        while (true) {
            val line = readLine(inp) ?: throw PdfFormatException("no xref table")
            val s = line.latin1()
            val m = OBJ.matchEntire(s)
            when {
                m != null -> {
                    val num = m.groupValues[1].toInt()
                    if (m.groupValues[2] != "0") throw PdfFormatException("generation ${m.groupValues[2]}")
                    if (offsets.put(num, out.count) != null) throw PdfFormatException("object $num twice")
                    copyObject(num, line, inp, out, images, replaced)
                }
                s == "xref" -> { writeXrefAndTrailer(inp, out, offsets); break }
                s.startsWith("%") || s.isEmpty() -> out.line(line)
                else -> throw PdfFormatException("unexpected top-level line")
            }
        }
        out.flush()
        return replaced
    }

    private fun copyObject(num: Int, header: ByteArray, inp: InputStream, out: Counting, images: (Int) -> JpegImage?, replaced: MutableSet<Int>) {
        val dict = ByteArrayOutputStream()
        while (true) {
            val line = readLine(inp) ?: throw PdfFormatException("object $num not closed")
            val s = line.latin1()
            if (s == "endobj") { out.line(header); out.write(dict.toByteArray()); out.line(line); return }
            dict.write(line); dict.write('\n'.code)
            if (s.endsWith("stream") && !s.endsWith("endstream")) break
        }
        val dictText = dict.toByteArray().latin1()
        val lm = LENGTH.findAll(dictText).toList()
        if (lm.size != 1 || lm[0].groupValues[2].isNotEmpty()) throw PdfFormatException("object $num: stream length not direct")
        val len = lm[0].groupValues[1].toLong()
        val isPlaceholder = "/Subtype /Image" in dictText && len < 4096 && intKey(dictText, "Width") == W && intKey(dictText, "Height") == H
        if (isPlaceholder) {
            val data = readExactly(inp, len.toInt())
            val raw = when {
                "/Filter /FlateDecode" in dictText -> inflate(data)
                "/Filter" !in dictText -> data
                else -> null
            }
            val id = raw?.let { placeholderId(it) }
            expectStreamEnd(num, inp)
            if (id != null) {
                val img = images(id) ?: throw PdfFormatException("no JPEG for slot $id")
                val head = "<</Type /XObject\n/Subtype /Image\n/Width ${img.width}\n/Height ${img.height}\n/ColorSpace /DeviceRGB\n" +
                    "/BitsPerComponent 8\n/Filter /DCTDecode\n/Length ${img.file.length()}>> stream\n"
                out.line(header); out.write(head.toByteArray(Charsets.ISO_8859_1))
                img.file.inputStream().use { it.copyTo(out, 1 shl 16) }
                out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
                replaced += id
            } else {
                out.line(header); out.write(dict.toByteArray()); out.write(data); out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
            }
            return
        }
        out.line(header); out.write(dict.toByteArray())
        copyExactly(inp, out, len)
        expectStreamEnd(num, inp)
        out.write("\nendstream\nendobj\n".toByteArray(Charsets.ISO_8859_1))
    }

    /** After the stream data: `\nendstream\nendobj\n`. */
    private fun expectStreamEnd(num: Int, inp: InputStream) {
        val a = readLine(inp)?.latin1(); val b = readLine(inp)?.latin1(); val c = readLine(inp)?.latin1()
        if (a != "" || b != "endstream" || c != "endobj") throw PdfFormatException("object $num: stream end not where /Length says")
    }

    private fun writeXrefAndTrailer(inp: InputStream, out: Counting, offsets: Map<Int, Long>) {
        val xrefAt = out.count
        val sub = readLine(inp)?.latin1()?.split(" ") ?: throw PdfFormatException("xref")
        if (sub.size != 2 || sub[0] != "0") throw PdfFormatException("xref subsection")
        val size = sub[1].toInt()
        val sb = StringBuilder("xref\n0 $size\n0000000000 65535 f \n")
        for (i in 1 until size) {
            val o = offsets[i] ?: throw PdfFormatException("object $i missing")
            sb.append(String.format(java.util.Locale.US, "%010d 00000 n \n", o))
        }
        if (offsets.keys.any { it >= size }) throw PdfFormatException("object outside xref")
        out.write(sb.toString().toByteArray(Charsets.ISO_8859_1))
        // skip the old entries, copy the trailer dictionary, then a new startxref
        while (true) {
            val s = readLine(inp)?.latin1() ?: throw PdfFormatException("no trailer")
            if (s == "trailer") { out.line(s.toByteArray(Charsets.ISO_8859_1)); break }
        }
        while (true) {
            val line = readLine(inp) ?: throw PdfFormatException("no startxref")
            if (line.latin1() == "startxref") break
            out.line(line)
        }
        out.write("startxref\n$xrefAt\n%%EOF\n".toByteArray(Charsets.ISO_8859_1))
    }

    private fun inflate(data: ByteArray): ByteArray? = try {
        val inf = Inflater()
        inf.setInput(data)
        val buf = ByteArray(W * H * 3 + 1)
        var n = 0
        while (!inf.finished() && n < buf.size) { val r = inf.inflate(buf, n, buf.size - n); if (r == 0 && (inf.needsInput() || inf.needsDictionary())) break; n += r }
        inf.end()
        if (n == W * H * 3) buf.copyOf(n) else null
    } catch (_: Exception) { null }

    private fun ByteArray.latin1() = String(this, Charsets.ISO_8859_1)

    /** Bytes up to (not including) the next '\n'; null at end of input. */
    private fun readLine(inp: InputStream): ByteArray? {
        val b = ByteArrayOutputStream(128)
        while (true) {
            val c = inp.read()
            if (c < 0) return if (b.size() == 0) null else b.toByteArray()
            if (c == '\n'.code) return b.toByteArray()
            b.write(c)
        }
    }

    private fun readExactly(inp: InputStream, n: Int): ByteArray {
        val b = ByteArray(n); var off = 0
        while (off < n) { val r = inp.read(b, off, n - off); if (r < 0) throw PdfFormatException("truncated stream"); off += r }
        return b
    }

    private fun copyExactly(inp: InputStream, out: OutputStream, n: Long) {
        val buf = ByteArray(1 shl 16); var left = n
        while (left > 0) {
            val r = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
            if (r < 0) throw PdfFormatException("truncated stream")
            out.write(buf, 0, r); left -= r
        }
    }

    private class Counting(o: OutputStream) : FilterOutputStream(o) {
        var count = 0L; private set
        override fun write(b: Int) { out.write(b); count++ }
        override fun write(b: ByteArray, off: Int, len: Int) { out.write(b, off, len); count += len }
        fun line(b: ByteArray) { write(b, 0, b.size); write('\n'.code) }
    }
}

/** Print-size math for report photos (pure; unit tested). */
object PhotoScale {
    /** Center crop (`object-fit: cover`) of a [srcW]×[srcH] image for a box with aspect [boxAspect] (w / h): left, top, width, height. */
    fun crop(srcW: Int, srcH: Int, boxAspect: Float): IntArray {
        val sa = srcW.toFloat() / srcH
        return if (sa > boxAspect) {
            val w = (srcH * boxAspect).toInt().coerceIn(1, srcW); intArrayOf((srcW - w) / 2, 0, w, srcH)
        } else {
            val h = (srcW / boxAspect).toInt().coerceIn(1, srcH); intArrayOf(0, (srcH - h) / 2, srcW, h)
        }
    }

    /** Pixel size for a box of [boxWIn]×[boxHIn] inches at [dpi], never more than the [cropW]×[cropH] source pixels (no upscaling). */
    fun target(boxWIn: Float, boxHIn: Float, cropW: Int, cropH: Int, dpi: Int): Pair<Int, Int> {
        val tw = Math.round(boxWIn * dpi).coerceAtLeast(1); val th = Math.round(boxHIn * dpi).coerceAtLeast(1)
        val f = minOf(1f, cropW.toFloat() / tw, cropH.toFloat() / th)
        return Math.round(tw * f).coerceAtLeast(1) to Math.round(th * f).coerceAtLeast(1)
    }

    /** Largest power-of-two decode subsample that still leaves at least [tw]×[th] pixels of the [cropW]×[cropH] crop. */
    fun sampleSize(cropW: Int, cropH: Int, tw: Int, th: Int): Int {
        var s = 1
        while (cropW / (s * 2) >= tw && cropH / (s * 2) >= th) s *= 2
        return s
    }
}
