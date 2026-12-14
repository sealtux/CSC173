package com.project.malsseum

import android.graphics.Bitmap
import android.graphics.RectF
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.math.max
import kotlin.math.min

/** One word ML Kit read, with its box in the ORIGINAL page's pixels (useful for word highlights later). */
data class Word(val text: String, val box: RectF)

/** Everything read inside one detected region. */
data class RegionText(val text: String, val words: List<Word>)

/**
 * Step 5c: reads the text inside each YOLO box with ML Kit (bundled model, works offline).
 * Same idea as prototype.py: pad the box a little, enlarge it 2×, then OCR.
 */
class TextReader {

    companion object {
        const val PAD = 6f          // extra pixels around each box so letters aren't cut off
        const val SCALE = 2f        // enlarge crops before OCR — helps with small text
    }

    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    /** Must be called from a background thread (it waits for ML Kit to finish). */
    fun read(page: Bitmap, region: RectF): RegionText {
        // 1. crop the region (with padding, kept inside the page)
        val x0 = max(0f, region.left - PAD).toInt()
        val y0 = max(0f, region.top - PAD).toInt()
        val x1 = min(page.width.toFloat(), region.right + PAD).toInt()
        val y1 = min(page.height.toFloat(), region.bottom + PAD).toInt()
        if (x1 - x0 < 4 || y1 - y0 < 4) return RegionText("", emptyList())

        val crop = Bitmap.createBitmap(page, x0, y0, x1 - x0, y1 - y0)
        val big = Bitmap.createScaledBitmap(
            crop, ((x1 - x0) * SCALE).toInt(), ((y1 - y0) * SCALE).toInt(), true)

        // 2. run ML Kit and wait for the result
        val result = Tasks.await(recognizer.process(InputImage.fromBitmap(big, 0)))

        // 3. join lines in reading order, and keep each word's box (mapped back to page pixels)
        val lines = ArrayList<String>()
        val words = ArrayList<Word>()
        for (block in result.textBlocks) {
            for (line in block.lines) {
                lines.add(line.text)
                for (element in line.elements) {           // an "element" is one word
                    val b = element.boundingBox ?: continue
                    words.add(Word(element.text, RectF(
                        x0 + b.left / SCALE, y0 + b.top / SCALE,
                        x0 + b.right / SCALE, y0 + b.bottom / SCALE)))
                }
            }
        }
        return RegionText(lines.joinToString(" "), words)
    }

    fun close() = recognizer.close()
}