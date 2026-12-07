package com.vims.app.debug

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.util.Log
import com.vims.app.VimsApplication
import com.vims.app.data.Photo
import com.vims.app.data.SecStatus
import com.vims.app.demo.DemoSeed
import com.vims.app.report.ReportPdfGenerator
import com.vims.app.services.AuthResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.util.Random

/**
 * Debug builds only (src/debug): report PDF size benchmark. Builds a throwaway copy of a demo inspection with N camera-like
 * photos spread over its completed sections, generates the report and logs the size (tag VIMS-Bench):
 *   adb shell am broadcast -n com.vims.app/com.vims.app.debug.ReportBenchReceiver --ei n 200 [--ei px 4032] [--es depth high] [--es inspType Texas]
 *     [--ei dpi 200 --ei q 80 --ei coverDpi 220 --ei coverQ 85]   (photo resolution / JPEG quality; defaults = ReportPhotoQuality())
 *     [--ez full true|false]   (full-quality photos, data v1.30 reportDelivery.photos; default = the shared data)
 * The PDF is copied to Android/data/com.vims.app/files/bench/ for `adb pull`. Nothing is added to the inspection list: the
 * bundle only lives in memory; its files are under the signed-in user's inspections/bench/ folder.
 */
class ReportBenchReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as VimsApplication
        val n = intent.getIntExtra("n", 50)
        val px = intent.getIntExtra("px", 4032)
        val depth = intent.getStringExtra("depth") ?: "high"
        val inspType = intent.getStringExtra("inspType")
        val d = com.vims.app.report.ReportPhotoQuality()
        val quality = com.vims.app.report.ReportPhotoQuality(intent.getIntExtra("dpi", d.dpi), intent.getIntExtra("q", d.jpegQuality),
            intent.getIntExtra("coverDpi", d.coverDpi), intent.getIntExtra("coverQ", d.coverJpegQuality))
        // --ez full true|false: full-quality photos (data v1.30 reportDelivery.photos); missing = what the shared data says.
        val fullArg = if (intent.hasExtra("full")) intent.getBooleanExtra("full", false) else null
        scope.launch {
            try { run(app, n, px, depth, inspType, quality, fullArg) } catch (e: Throwable) { Log.e(TAG, "bench failed", e) }
        }
    }

    private suspend fun run(app: VimsApplication, n: Int, px: Int, depth: String, inspType: String?, q0: com.vims.app.report.ReportPhotoQuality, fullArg: Boolean?) {
        app.ready.first { it }
        val c = app.container
        val quality = q0.copy(full = fullArg ?: c.config.reportDelivery.fullQualityPhotos)
        val repo = c.repo
        if (repo.session.value == null) {
            val r = c.auth.signIn(DemoSeed.DEMO_EMAIL, DemoSeed.DEMO_PASSWORD)
            if (r is AuthResult.Success) repo.activate(r.session, persist = false)
        }
        val base = repo.inspections.value["demo-harrison"] ?: error("demo-harrison not found (sign in to the demo account)")
        val sections = base.inspection.leafSections.filter { base.status(it) == SecStatus.DONE && !base.isNotes(it) }
        val dir = File(repo.inspectionDir("bench"), "photos").apply { mkdirs() }
        val distinct = minOf(n, 24)
        val h = px * 3 / 4
        val sources = (0 until distinct).map { k ->
            File(dir, "src2-$px-$k.jpg").also { f -> if (!f.isFile || f.length() == 0L) synthPhoto(f, px, h, k) }
        }
        Log.i(TAG, "sources: ${sources.size} × ${px}×$h, avg ${sources.sumOf { it.length() } / sources.size / 1024} KB")
        val photos = (0 until n).map { i ->
            val flagged = i % 5 == 0
            Photo("bench-p$i", sections[i % sections.size], if (flagged) "Concerns" else "General",
                sources[i % distinct].relativeTo(app.filesDir).path, flag = if (flagged) 2 else 0,
                quickComment = if (flagged) "Recommend further evaluation by a qualified licensed contractor." else "")
        }
        val sel = base.inspection.selections.copy(depth = depth, inspType = inspType ?: base.inspection.selections.inspType)
        val bundle = base.copy(inspection = base.inspection.copy(id = "bench", selections = sel), photos = photos)
        val t0 = SystemClock.elapsedRealtime()
        val out = ReportPdfGenerator(app, c.config, repo, quality).generate(bundle, repo.company.value)
        val ms = SystemClock.elapsedRealtime() - t0
        val bytes = out.file.length()
        val copy = File(app.getExternalFilesDir("bench"), "bench-$n-${quality.dpi}-${quality.jpegQuality}-${sel.inspType.replace(Regex("[^A-Za-z0-9]+"), "")}-$depth.pdf")
        out.file.copyTo(copy, overwrite = true)
        Log.i(TAG, "RESULT n=$n px=$px depth=$depth type=${sel.inspType} pages=${out.pages} bytes=$bytes (${"%.2f".format(bytes / 1048576.0)} MB) " +
            "perPhoto=${bytes / maxOf(1, n) / 1024} KB ms=$ms $quality → ${copy.path}")
    }

    /**
     * A camera-like test photo: a house-like scene (sky, roof shingles, siding, windows, foliage, clutter) with multi-scale
     * texture and sensor noise, saved like a phone camera JPEG (quality 92). Deterministic per seed.
     */
    private fun synthPhoto(f: File, w: Int, h: Int, seed: Int) {
        val rnd = Random(seed * 7919L + 17)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        fun rc(base: Int, spread: Int) = Color.rgb(
            (Color.red(base) + rnd.nextInt(spread * 2 + 1) - spread).coerceIn(0, 255),
            (Color.green(base) + rnd.nextInt(spread * 2 + 1) - spread).coerceIn(0, 255),
            (Color.blue(base) + rnd.nextInt(spread * 2 + 1) - spread).coerceIn(0, 255))
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val horizon = h * (.25f + rnd.nextFloat() * .2f)
        p.shader = LinearGradient(0f, 0f, 0f, horizon, rc(Color.rgb(110, 150, 205), 25), rc(Color.rgb(205, 220, 235), 15), Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w.toFloat(), horizon, p); p.shader = null
        // ground / lawn
        p.color = rc(Color.rgb(95, 120, 70), 25); cv.drawRect(0f, horizon, w.toFloat(), h.toFloat(), p)
        // wall with siding
        val wl = w * (.1f + rnd.nextFloat() * .15f); val wr = w * (.75f + rnd.nextFloat() * .15f)
        val wt = horizon + h * .05f; val wb = h * (.8f + rnd.nextFloat() * .12f)
        p.color = rc(Color.rgb(190, 180, 160), 30); cv.drawRect(wl, wt, wr, wb, p)
        p.strokeWidth = 2.5f
        var yy = wt; val step = h / (110f + rnd.nextInt(60))
        while (yy < wb) { p.color = rc(Color.rgb(120, 112, 100), 20); cv.drawLine(wl, yy, wr, yy, p); yy += step }
        // roof with shingle rows
        val path = android.graphics.Path().apply { moveTo(wl - w * .05f, wt); lineTo((wl + wr) / 2, horizon - h * .2f); lineTo(wr + w * .05f, wt); close() }
        p.color = rc(Color.rgb(70, 65, 62), 15); cv.drawPath(path, p)
        cv.save(); cv.clipPath(path)
        var ry = horizon - h * .2f; var row = 0
        while (ry < wt) {
            var rx = wl - w * .05f + (if (row % 2 == 0) 0f else w * .012f)
            while (rx < wr + w * .05f) { p.color = rc(Color.rgb(78, 72, 68), 18); cv.drawRect(rx, ry, rx + w * .022f, ry + h * .018f, p); rx += w * .024f }
            ry += h * .02f; row++
        }
        cv.restore()
        // windows, door
        repeat(3 + rnd.nextInt(3)) {
            val x = wl + rnd.nextFloat() * (wr - wl - w * .1f); val y = wt + rnd.nextFloat() * (wb - wt - h * .2f)
            p.color = Color.WHITE; cv.drawRect(x - 12, y - 12, x + w * .09f + 12, y + h * .16f + 12, p)
            p.shader = LinearGradient(x, y, x + w * .09f, y + h * .16f, rc(Color.rgb(60, 80, 100), 20), rc(Color.rgb(150, 170, 190), 20), Shader.TileMode.CLAMP)
            cv.drawRect(x, y, x + w * .09f, y + h * .16f, p); p.shader = null
            p.color = Color.WHITE; p.strokeWidth = 8f
            cv.drawLine(x + w * .045f, y, x + w * .045f, y + h * .16f, p); cv.drawLine(x, y + h * .08f, x + w * .09f, y + h * .08f, p)
        }
        // foliage + clutter
        repeat(900) {
            p.color = rc(Color.rgb(60, 95, 50), 35)
            cv.drawCircle(rnd.nextFloat() * w, horizon + rnd.nextFloat() * (h - horizon) * .6f + (if (rnd.nextBoolean()) h * .35f else 0f), 8f + rnd.nextFloat() * w * .02f, p)
        }
        repeat(250) {
            p.color = rc(Color.rgb(128, 120, 110), 90); p.strokeWidth = 1f + rnd.nextFloat() * 6f
            val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h
            cv.drawLine(x, y, x + (rnd.nextFloat() - .5f) * w * .2f, y + (rnd.nextFloat() - .5f) * h * .2f, p)
        }
        p.color = Color.rgb(30, 30, 30); p.textSize = h * .03f
        cv.drawText("1428 RIDGELINE DR  ·  ELECTRICAL PANEL 200A", w * .05f, h * .95f, p)
        // multi-scale texture (value noise) + sensor noise
        val oct = listOf(160 to 22f, 40 to 12f, 9 to 9f, 3 to 6f)
        val grids = oct.map { (cell, _) -> val gw = w / cell + 2; val gh = h / cell + 2; FloatArray(gw * gh) { rnd.nextFloat() * 2f - 1f } to gw }
        val rowPx = IntArray(w)
        for (y in 0 until h) {
            bmp.getPixels(rowPx, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                var d = 0f
                for (o in oct.indices) {
                    val cell = oct[o].first; val (g, gw) = grids[o]
                    val gx = x.toFloat() / cell; val gy = y.toFloat() / cell
                    val ix = gx.toInt(); val iy = gy.toInt(); val fx = gx - ix; val fy = gy - iy
                    val a = g[iy * gw + ix]; val b = g[iy * gw + ix + 1]; val c0 = g[(iy + 1) * gw + ix]; val d0 = g[(iy + 1) * gw + ix + 1]
                    d += ((a + (b - a) * fx) * (1 - fy) + (c0 + (d0 - c0) * fx) * fy) * oct[o].second
                }
                d += (rnd.nextFloat() - .5f) * 7f
                val px = rowPx[x]
                val r = (Color.red(px) + d).toInt().coerceIn(0, 255)
                val gg = (Color.green(px) + d).toInt().coerceIn(0, 255)
                val bb = (Color.blue(px) + d * .9f).toInt().coerceIn(0, 255)
                rowPx[x] = Color.rgb(r, gg, bb)
            }
            bmp.setPixels(rowPx, 0, w, 0, y, w, 1)
        }
        // every 3rd photo carries markup like the app's flatten(): 4dp strokes ≈ 1% of the width, a bold "!" stamp
        if (seed % 3 == 0) {
            val m = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(230, 40, 40); style = Paint.Style.STROKE; strokeWidth = w * .01f; strokeCap = Paint.Cap.ROUND }
            cv.drawCircle(w * .5f, h * .55f, h * .14f, m)
            cv.drawLine(w * .2f, h * .2f, w * .42f, h * .45f, m)
            m.style = Paint.Style.FILL; m.textSize = w * .085f; m.typeface = android.graphics.Typeface.DEFAULT_BOLD
            cv.drawText("!", w * .75f, h * .3f, m)
            m.textSize = w * .035f; cv.drawText("Cracked", w * .62f, h * .42f, m)
        }
        f.parentFile?.mkdirs()
        FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
    }

    private companion object {
        const val TAG = "VIMS-Bench"
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    }
}
