package com.project.malsseum

import android.content.Context
import android.graphics.Bitmap
import android.graphics.RectF
import com.project.malsseum.Dictionary

/** One difficult word on the page: where it is + what it is. */
data class MarkedWord(val box: RectF, val hit: WordHit)

/** Everything found in one text region. */
data class RegionResult(
    val detection: Detection,
    val text: String,
    val difficult: List<WordHit>,      // each difficult word once
    val marks: List<MarkedWord>,       // every place a difficult word appears (for highlights)
)

/**
 * The full pipeline in one place, shared by the test screen and the floating-button service:
 *   YOLO finds regions → ML Kit reads them → WordChecker flags words above the reader's level.
 * Create it on a background thread (loading the model and word lists takes a moment).
 */
class Pipeline(context: Context) {
    val detector = YoloDetector(context)
    val reader = TextReader()
    val checker = WordChecker(context)
    val dictionary = Dictionary(context)     // offline meanings (definitions.csv)

    fun analyze(page: Bitmap, readerLevel: String): List<RegionResult> =
        detector.detect(page).map { det -> checkRegion(det, reader.read(page, det.box), readerLevel) }

    private fun checkRegion(det: Detection, text: RegionText, readerLevel: String): RegionResult {
        val difficult = ArrayList<WordHit>()
        val seen = HashSet<String>()
        val marks = ArrayList<MarkedWord>()
        for (w in text.words) {
            // an ML Kit "word" can include punctuation ("FOOL!"), so split it into clean words
            for (token in checker.words(w.text)) {
                val hit = checker.lookup(token) ?: continue
                if (!checker.isDifficult(hit, readerLevel)) continue
                marks.add(MarkedWord(w.box, hit))
                if (seen.add(hit.word)) difficult.add(hit)
            }
        }
        return RegionResult(det, text.text, difficult, marks)
    }

    fun close() {
        reader.close()
        detector.close()
    }
}