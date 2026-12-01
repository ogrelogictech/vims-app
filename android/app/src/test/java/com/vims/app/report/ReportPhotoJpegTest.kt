package com.vims.app.report

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.Deflater

/** v0.41.2 (client Dec 1): report photos go into the PDF as print-size JPEGs so a 200-photo report fits a Gmail attachment. */
class ReportPhotoJpegTest {

    @Test fun placeholderCarriesItsSlotId() {
        listOf(1, 2, 255, 256, 70_000, Int.MAX_VALUE).forEach { id ->
            val rgb = PdfJpegSwap.placeholderRgb(id)
            assertEquals(PdfJpegSwap.W * PdfJpegSwap.H * 3, rgb.size)
            assertEquals(id, PdfJpegSwap.placeholderId(rgb))
        }
        val other = PdfJpegSwap.placeholderRgb(7).also { it[40] = (it[40] + 1).toByte() }
        assertNull(PdfJpegSwap.placeholderId(other))
        assertNull(PdfJpegSwap.placeholderId(ByteArray(PdfJpegSwap.W * PdfJpegSwap.H * 3)))
    }

    @Test fun photoBoxSizesAtPrintResolution() {
        // Standard section photo box: 3.69 × 2.46 in → 738 × 492 px at 200 dpi from a 2048 × 1536 stored photo (center-cropped to 3:2).
        val c = PhotoScale.crop(2048, 1536, 3.69f / 2.46f)
        assertArrayEquals(intArrayOf(0, 85, 2048, 1365), c)
        assertEquals(738 to 492, PhotoScale.target(3.69f, 2.46f, c[2], c[3], 200))
        assertEquals(2, PhotoScale.sampleSize(c[2], c[3], 738, 492))
        // 4032 × 3024 camera original: decode at 1/4 (1008 px wide), still ≥ the box.
        val c2 = PhotoScale.crop(4032, 3024, 1.5f)
        assertEquals(4, PhotoScale.sampleSize(c2[2], c2[3], 738, 492))
        // Portrait photo into a landscape box: full width, middle band.
        assertArrayEquals(intArrayOf(0, 1024 - 512, 1536, 1024), PhotoScale.crop(1536, 2048, 1.5f))
    }

    @Test fun smallPhotosAreNeverUpscaled() {
        assertEquals(600 to 400, PhotoScale.target(3.69f, 2.46f, 600, 400, 200))
        assertEquals(1, PhotoScale.sampleSize(600, 400, 600, 400))
        val (w, h) = PhotoScale.target(6f, 3f, 900, 450, 220)
        assertEquals(900, w); assertEquals(450, h)
    }

    private fun deflate(b: ByteArray): ByteArray {
        val d = Deflater(); d.setInput(b); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(4096)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        return out.toByteArray()
    }

    /** A small PDF laid out like Skia's (m128): `N 0 obj` lines, `>> stream`, direct lengths, classic xref. */
    private fun skiaLikePdf(objects: List<ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        out.write("%PDF-1.4\n%Óëéá\n".toByteArray(Charsets.ISO_8859_1))
        val offs = mutableListOf<Int>()
        objects.forEachIndexed { i, o -> offs += out.size(); out.write("${i + 1} 0 obj\n".toByteArray()); out.write(o); out.write("\nendobj\n".toByteArray()) }
        val xref = out.size()
        out.write("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n".toByteArray())
        offs.forEach { out.write(String.format("%010d 00000 n \n", it).toByteArray()) }
        out.write("trailer\n<</Size ${objects.size + 1}\n/Root 1 0 R>>\nstartxref\n$xref\n%%EOF\n".toByteArray())
        return out.toByteArray()
    }

    private fun stream(dict: String, data: ByteArray) =
        "<<$dict\n/Length ${data.size}>> stream\n".toByteArray(Charsets.ISO_8859_1) + data + "\nendstream".toByteArray()

    private fun image(data: ByteArray, flate: Boolean, w: Int = PdfJpegSwap.W, h: Int = PdfJpegSwap.H) =
        stream("/Type /XObject\n/Subtype /Image\n/Width $w\n/Height $h\n/ColorSpace /DeviceRGB\n/BitsPerComponent 8" +
            (if (flate) "\n/Filter /FlateDecode" else ""), if (flate) deflate(data) else data)

    @Test fun placeholdersAreSwappedForJpegsAndXrefRebuilt() {
        val jpeg = File.createTempFile("photo", ".jpg").apply { writeBytes(byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3, 0x0A, 4, 0xFF.toByte(), 0xD9.toByte())) }
        val content = "q 1 0 0 1 0 0 cm /X1 Do Q\nBT (stream endobj) Tj ET".toByteArray()
        val other = ByteArray(PdfJpegSwap.W * PdfJpegSwap.H * 3) { (it * 13).toByte() }
        val pdf = skiaLikePdf(listOf(
            "<</Type /Catalog\n/Pages 2 0 R>>".toByteArray(),
            stream("/Filter /FlateDecode", deflate(content)),
            image(PdfJpegSwap.placeholderRgb(5), flate = true),
            image(PdfJpegSwap.placeholderRgb(9), flate = false),
            image(other, flate = true),                       // a 16×2 image that isn't a placeholder: untouched
            image(ByteArray(30 * 20 * 3) { 7 }, flate = true, w = 30, h = 20),
        ))
        val out = ByteArrayOutputStream()
        val done = PdfJpegSwap.rewrite(pdf.inputStream(), out) { id -> if (id == 5 || id == 9) JpegImage(jpeg, 738, 492) else null }
        assertEquals(setOf(5, 9), done)
        val bytes = out.toByteArray(); val text = String(bytes, Charsets.ISO_8859_1)
        assertEquals(2, Regex("/Filter /DCTDecode").findAll(text).count())
        assertEquals(2, Regex("/Width 738\n/Height 492").findAll(text).count())
        assertTrue(text.contains(String(deflate(content), Charsets.ISO_8859_1)))
        assertTrue(text.contains(String(deflate(other), Charsets.ISO_8859_1)))
        // every xref entry points at its object, startxref at the table
        val xrefAt = text.substringAfterLast("startxref\n").substringBefore("\n").toInt()
        assertTrue(text.startsWith("xref\n0 7\n", xrefAt))
        val entries = text.substring(xrefAt).lines().drop(3).take(6)
        entries.forEachIndexed { i, e -> assertTrue(text.startsWith("${i + 1} 0 obj\n", e.substring(0, 10).toInt())) }
        assertTrue(text.endsWith("%%EOF\n"))
        jpeg.delete()
    }

    @Test fun unexpectedLayoutIsRejected() {
        val pdf = skiaLikePdf(listOf("<</Length 3 0 R>> stream\nabc\nendstream".toByteArray(), "3".toByteArray()))
        val failed = runCatching { PdfJpegSwap.rewrite(pdf.inputStream(), ByteArrayOutputStream()) { null } }.isFailure
        assertTrue(failed)
        // a placeholder with no JPEG for its slot is an error too (the generator then draws photos directly)
        val pdf2 = skiaLikePdf(listOf(image(PdfJpegSwap.placeholderRgb(3), flate = true)))
        assertFalse(runCatching { PdfJpegSwap.rewrite(pdf2.inputStream(), ByteArrayOutputStream()) { null } }.isSuccess)
    }
}
