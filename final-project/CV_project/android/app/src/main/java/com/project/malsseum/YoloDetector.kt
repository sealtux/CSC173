package com.project.malsseum

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import java.io.File
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** One text region found on the page (coordinates in the original screenshot's pixels). */
data class Detection(val cls: Int, val name: String, val score: Float, val box: RectF)

/**
 * Runs best.tflite on a bitmap and turns the raw (1, 10, 8400) output into clean boxes.
 * Same logic as prototype.py: threshold → skip sfx/title → remove duplicates → drop nested boxes.
 */
class YoloDetector(context: Context, modelAsset: String = "best.tflite") {

    companion object {   // Kotlin's version of Java "static" constants
        const val INPUT = 640
        val NAMES = listOf("panel_text", "sfx_sound", "speech_bubble",
            "system_box", "thinking_bubble", "title_text")
        val KEEP = setOf(0, 2, 3, 4)            // skip 1 sfx_sound and 5 title_text
        const val BASE_CONF = 0.25f
        val CLASS_CONF = mapOf(0 to 0.50f)      // stricter for panel_text
        const val NMS_IOU = 0.7f                // overlap that counts as a duplicate
        const val NESTED = 0.8f                 // drop a box ≥80% inside a bigger one
    }

    private val model: CompiledModel
    private val inputBuffers by lazy { model.createInputBuffers() }
    private val outputBuffers by lazy { model.createOutputBuffers() }

    init {
        model = CompiledModel.create(modelFile(context, modelAsset).absolutePath,
            CompiledModel.Options(Accelerator.CPU))
    }

    /**
     * LiteRT loads models from a file path, so copy the model out of the APK's assets.
     * The copy is named after the app's install/update time, so a new best.tflite in a new
     * build replaces the old copy (the cache survives app updates).
     */
    private fun modelFile(context: Context, asset: String): File {
        val stamp = context.packageManager.getPackageInfo(context.packageName, 0).lastUpdateTime
        val name = "${asset.substringBeforeLast('.')}-$stamp.tflite"
        val file = File(context.cacheDir, name)
        synchronized(YoloDetector::class.java) {             // two pipelines may load at once
            if (!file.exists()) {
                // remove copies from older builds
                context.cacheDir.listFiles()?.forEach {
                    if (it.name.startsWith(asset.substringBeforeLast('.')) && it.name.endsWith(".tflite")) it.delete()
                }
                // write to a temp file first, so a crash mid-copy never leaves a broken model
                val tmp = File(context.cacheDir, "$name.tmp")
                context.assets.open(asset).use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output) }
                }
                tmp.renameTo(file)
            }
        }
        return file
    }

    /** Free the native model memory. */
    fun close() {
        runCatching { inputBuffers.forEach { it.close() } }
        runCatching { outputBuffers.forEach { it.close() } }
        model.close()
    }

    fun detect(page: Bitmap): List<Detection> {
        // ---- 1. Letterbox: shrink the page to fit 640×640, pad the rest with grey (like YOLO) ----
        val scale = min(INPUT.toFloat() / page.width, INPUT.toFloat() / page.height)
        val newW = (page.width * scale).roundToInt()
        val newH = (page.height * scale).roundToInt()
        val padX = (INPUT - newW) / 2f
        val padY = (INPUT - newH) / 2f

        val boxed = Bitmap.createBitmap(INPUT, INPUT, Bitmap.Config.ARGB_8888)
        Canvas(boxed).apply {
            drawColor(Color.rgb(114, 114, 114))
            drawBitmap(page, null, RectF(padX, padY, padX + newW, padY + newH),
                Paint(Paint.FILTER_BITMAP_FLAG))
        }

        // ---- 2. Pixels → floats 0..1 in channel-first order (all R, then all G, then all B) ----
        val area = INPUT * INPUT
        val pixels = IntArray(area)
        boxed.getPixels(pixels, 0, INPUT, 0, 0, INPUT, INPUT)
        val input = FloatArray(3 * area)
        for (i in 0 until area) {
            val c = pixels[i]
            input[i] = ((c shr 16) and 0xFF) / 255f            // red
            input[area + i] = ((c shr 8) and 0xFF) / 255f      // green
            input[2 * area + i] = (c and 0xFF) / 255f          // blue
        }

        // ---- 3. Run the model ----
        inputBuffers[0].writeFloat(input)
        model.run(inputBuffers, outputBuffers)
        val out = outputBuffers[0].readFloat()                 // 10 × 8400 numbers
        val n = out.size / 10                                  // 8400 guesses

        // Some exports give box values in pixels (0..640), others as fractions (0..1).
        var maxCoord = 0f
        for (i in 0 until 4 * n) maxCoord = max(maxCoord, out[i])
        val k = if (maxCoord <= 2f) INPUT.toFloat() else 1f

        // ---- 4. Best class per guess + threshold ----
        // Value j of guess i sits at out[j * n + i]: rows 0-3 = cx, cy, w, h; rows 4-9 = class scores.
        val candidates = ArrayList<Detection>()
        for (i in 0 until n) {
            var best = -1
            var bestScore = 0f
            for (c in 0 until 6) {
                val s = out[(4 + c) * n + i]
                if (s > bestScore) { bestScore = s; best = c }
            }
            if (best !in KEEP) continue
            if (bestScore < (CLASS_CONF[best] ?: BASE_CONF)) continue

            val cx = out[i] * k
            val cy = out[n + i] * k
            val w = out[2 * n + i] * k
            val h = out[3 * n + i] * k
            // undo the letterbox: back to original screenshot pixels
            val box = RectF(
                ((cx - w / 2 - padX) / scale).coerceIn(0f, page.width.toFloat()),
                ((cy - h / 2 - padY) / scale).coerceIn(0f, page.height.toFloat()),
                ((cx + w / 2 - padX) / scale).coerceIn(0f, page.width.toFloat()),
                ((cy + h / 2 - padY) / scale).coerceIn(0f, page.height.toFloat()),
            )
            candidates.add(Detection(best, NAMES[best], bestScore, box))
        }

        // ---- 5. Remove duplicates (NMS): keep the most confident box per object, per class ----
        val kept = ArrayList<Detection>()
        for (d in candidates.sortedByDescending { it.score }) {
            if (kept.none { it.cls == d.cls && iou(it.box, d.box) > NMS_IOU }) kept.add(d)
        }

        // ---- 6. Drop boxes nested inside bigger ones (e.g. text lines inside a system box) ----
        val final = ArrayList<Detection>()
        for (d in kept.sortedByDescending { area(it.box) }) {
            if (final.none { insideRatio(d.box, it.box) >= NESTED }) final.add(d)
        }

        // reading order: top to bottom, then left to right
        return final.sortedWith(compareBy({ it.box.top }, { it.box.left }))
    }

    private fun area(r: RectF) = max(0f, r.width()) * max(0f, r.height())

    private fun intersection(a: RectF, b: RectF): Float {
        val w = min(a.right, b.right) - max(a.left, b.left)
        val h = min(a.bottom, b.bottom) - max(a.top, b.top)
        return if (w > 0 && h > 0) w * h else 0f
    }

    private fun iou(a: RectF, b: RectF): Float {
        val inter = intersection(a, b)
        val union = area(a) + area(b) - inter
        return if (union > 0) inter / union else 0f
    }

    private fun insideRatio(inner: RectF, outer: RectF): Float {
        val a = area(inner)
        return if (a > 0) intersection(inner, outer) / a else 0f
    }
}