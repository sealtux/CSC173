package com.project.malsseum

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.view.MotionEvent
import android.view.View
import com.project.malsseum.MarkedWord
import com.project.malsseum.RegionResult
import com.project.malsseum.Ui
import kotlin.math.min
import kotlin.math.sin

/**
 * Step 5f: transparent full-screen layer over the reader app.
 *  - dashed yellow frame around text regions that contain difficult words
 *  - yellow marker on each difficult word, with a pulsing outline (= "tap me") and a level chip
 *  - a hint banner, and a meaning card when a word is tapped
 * While highlights are shown, OverlayService makes this layer catch touches, so the page stays still.
 */
class HighlightView(context: Context) : View(context) {

    /** Looks up a word's meaning (set by OverlayService; returns null if unknown). */
    var meaningOf: ((String) -> String?)? = null

    private var results: List<RegionResult> = emptyList()
    private var selected: MarkedWord? = null
    private var status: String? = null                        // message pill at the top
    private var statusUntil = 0L
    private val d = resources.displayMetrics.density
    private val comic = Ui.comicFont(context)

    // highlights
    private val regionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2.5f * d; color = Ui.YELLOW
        pathEffect = DashPathEffect(floatArrayOf(10 * d, 6 * d), 0f)
    }
    private val wordFill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.argb(90, 255, 201, 60)
    }
    private val wordFillSelected = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL; color = Color.argb(170, 255, 201, 60)
    }
    private val wordOutline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Ui.YELLOW
    }
    private val marker = Paint().apply { style = Paint.Style.FILL; color = Ui.YELLOW }
    private val tagBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Ui.YELLOW }
    private val tagStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = Ui.INK
    }
    private val tagText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.INK; textSize = 12 * d; typeface = comic
    }

    // hint banner
    private val hintBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Color.argb(240, 20, 20, 20) }
    private val hintStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 1.5f * d; color = Ui.YELLOW
    }
    private val hintText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.YELLOW; textSize = 14 * d; typeface = comic; textAlign = Paint.Align.CENTER
    }

    // meaning card
    private val cardBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Ui.CARD }
    private val cardBorder = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Ui.YELLOW
    }
    private val cardTitle = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.YELLOW; textSize = 26 * d; typeface = comic
    }
    private val chipText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.INK; textSize = 13 * d; typeface = comic }
    private val chipLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.MUTED; textSize = 12 * d }
    private val cardBody = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = Ui.TEXT; textSize = 15 * d }
    private val cardFoot = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.MUTED; textSize = 11 * d; letterSpacing = 0.08f
    }

    fun show(r: List<RegionResult>) { results = r; selected = null; invalidate() }
    fun clear() { results = emptyList(); selected = null; invalidate() }
    fun hasMarks() = results.any { it.marks.isNotEmpty() }

    /** Show a short message pill at the top of the screen (drawn by us, so Samsung can't hide it). */
    fun showStatus(msg: String, durationMs: Long = 3000) {
        status = msg
        statusUntil = SystemClock.uptimeMillis() + durationMs
        invalidate()
    }

    fun hideStatus() { status = null; invalidate() }

    // grey dashed frames for regions without difficult words (shows detection worked)
    private val plainRegionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Color.argb(200, 170, 170, 170)
        pathEffect = DashPathEffect(floatArrayOf(8 * d, 6 * d), 0f)
    }
    private val statusBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = Ui.YELLOW }
    private val statusStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 2 * d; color = Ui.INK
    }
    private val statusText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Ui.INK; textSize = 15 * d; typeface = comic; textAlign = Paint.Align.CENTER
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val x = e.rawX
            val y = e.rawY
            val pad = 10 * d                   // generous tap area
            val hit = results.asSequence().flatMap { it.marks.asSequence() }.firstOrNull { m ->
                x >= m.box.left - pad && x <= m.box.right + pad &&
                        y >= m.box.top - pad && y <= m.box.bottom + pad
            }
            selected = if (hit != null && hit != selected) hit else null
            invalidate()
        }
        return true                            // the page underneath stays still
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = SystemClock.uptimeMillis()
        val showStatus = status != null && now < statusUntil
        if (results.isEmpty() && !showStatus) return

        val loc = IntArray(2)
        getLocationOnScreen(loc)
        canvas.save()
        canvas.translate(-loc[0].toFloat(), -loc[1].toFloat())

        // regions without difficult words: thin grey dashed frame
        for (r in results) {
            if (r.marks.isNotEmpty()) continue
            val b = r.detection.box
            canvas.drawRoundRect(RectF(b.left - 4 * d, b.top - 4 * d, b.right + 4 * d, b.bottom + 4 * d),
                12 * d, 12 * d, plainRegionPaint)
        }

        val pulse = 0.5f + 0.5f * sin(now / 260.0).toFloat()   // 0..1
        drawMarks(canvas, pulse)
        val sel = selected
        if (sel != null) drawCard(canvas, sel) else if (hasMarks()) drawHint(canvas)
        if (showStatus) drawStatus(canvas, status!!)

        canvas.restore()
        if (hasMarks() || showStatus) postInvalidateDelayed(50)   // pulse + status timeout (~20 fps)
    }

    private fun drawStatus(canvas: Canvas, msg: String) {
        val screenW = resources.displayMetrics.widthPixels.toFloat()
        val w = statusText.measureText(msg) + 36 * d
        val h = 40 * d
        val left = (screenW - w) / 2
        val top = 56 * d                                    // below the status bar
        val rect = RectF(left, top, left + w, top + h)
        canvas.drawRoundRect(rect, h / 2, h / 2, statusBg)
        canvas.drawRoundRect(rect, h / 2, h / 2, statusStroke)
        val fm = statusText.fontMetrics
        canvas.drawText(msg, screenW / 2, top + h / 2 - (fm.ascent + fm.descent) / 2, statusText)
    }

    /** Also used by the test screen to draw onto a bitmap (no pulse, no banner). */
    fun drawMarks(canvas: Canvas, pulse: Float = 1f) {
        for (r in results) {
            if (r.marks.isEmpty()) continue
            val b = r.detection.box
            canvas.drawRoundRect(RectF(b.left - 4 * d, b.top - 4 * d, b.right + 4 * d, b.bottom + 4 * d),
                12 * d, 12 * d, regionPaint)
            for (m in r.marks) {
                val w = RectF(m.box.left - 3 * d, m.box.top - 2 * d, m.box.right + 3 * d, m.box.bottom + 2 * d)
                canvas.drawRoundRect(w, 4 * d, 4 * d, if (m == selected) wordFillSelected else wordFill)
                wordOutline.alpha = (110 + 145 * pulse).toInt()
                canvas.drawRoundRect(w, 4 * d, 4 * d, wordOutline)
                canvas.drawRect(w.left, w.bottom, w.right, w.bottom + 3 * d, marker)

                // level chip, like the "TOP" badge
                val tag = m.hit.level
                val tw = tagText.measureText(tag)
                val tagH = 16 * d
                val chip = RectF(w.left, w.top - tagH - 3 * d, w.left + tw + 10 * d, w.top - 3 * d)
                canvas.drawRoundRect(chip, 4 * d, 4 * d, tagBg)
                canvas.drawRoundRect(chip, 4 * d, 4 * d, tagStroke)
                canvas.drawText(tag, chip.left + 5 * d, chip.bottom - 4 * d, tagText)
            }
        }
    }

    private fun drawHint(canvas: Canvas) {
        val msg = "TAP A YELLOW WORD FOR ITS MEANING"
        val screenW = resources.displayMetrics.widthPixels.toFloat()
        val screenH = resources.displayMetrics.heightPixels.toFloat()
        val w = hintText.measureText(msg) + 36 * d
        val h = 38 * d
        val left = (screenW - w) / 2
        val top = screenH - 110 * d
        val rect = RectF(left, top, left + w, top + h)
        canvas.drawRoundRect(rect, h / 2, h / 2, hintBg)
        canvas.drawRoundRect(rect, h / 2, h / 2, hintStroke)
        val fm = hintText.fontMetrics
        canvas.drawText(msg, screenW / 2, top + h / 2 - (fm.ascent + fm.descent) / 2, hintText)
    }

    private fun layout(text: String, paint: TextPaint, width: Int): StaticLayout =
        StaticLayout.Builder.obtain(text, 0, text.length, paint, width).build()

    /** Dark card with yellow border: WORD, level chip, meaning. */
    private fun drawCard(canvas: Canvas, m: MarkedWord) {
        val screenW = resources.displayMetrics.widthPixels.toFloat()
        val screenH = resources.displayMetrics.heightPixels.toFloat()
        val margin = 16 * d
        val pad = 16 * d
        val cardW = min(screenW - 2 * margin, 330 * d)
        val textW = (cardW - 2 * pad).toInt()

        val titleL = layout(m.hit.word.uppercase(), cardTitle, textW)
        val meaning = meaningOf?.invoke(m.hit.word) ?: "No meaning found in the offline dictionary."
        val bodyL = layout(meaning, cardBody, textW)
        val footL = layout("TAP ANYWHERE TO CLOSE", cardFoot, textW)
        val chipH = 22 * d
        val cardH = pad + titleL.height + 8 * d + chipH + 12 * d + bodyL.height + 14 * d + footL.height + pad

        val left = m.box.left.coerceIn(margin, screenW - cardW - margin)
        var top = m.box.bottom + 12 * d
        if (top + cardH > screenH - margin) top = m.box.top - 26 * d - cardH
        top = top.coerceAtLeast(margin)

        val rect = RectF(left, top, left + cardW, top + cardH)
        canvas.drawRoundRect(rect, 16 * d, 16 * d, cardBg)
        canvas.drawRoundRect(rect, 16 * d, 16 * d, cardBorder)

        val x = left + pad
        var y = top + pad
        canvas.save(); canvas.translate(x, y); titleL.draw(canvas); canvas.restore()
        y += titleL.height + 8 * d

        // level chip + label
        val level = m.hit.level
        val chipW = chipText.measureText(level) + 16 * d
        val chip = RectF(x, y, x + chipW, y + chipH)
        canvas.drawRoundRect(chip, chipH / 2, chipH / 2, tagBg)
        canvas.drawText(level, x + 8 * d, y + chipH - 6.5f * d, chipText)
        val label = (Ui.LEVEL_NAMES[level] ?: "") + if (m.hit.ocrFixed) "  ·  OCR-corrected" else ""
        canvas.drawText(label, chip.right + 8 * d, y + chipH - 7 * d, chipLabel)
        y += chipH + 12 * d

        canvas.save(); canvas.translate(x, y); bodyL.draw(canvas); canvas.restore()
        y += bodyL.height + 14 * d
        canvas.save(); canvas.translate(x, y); footL.draw(canvas); canvas.restore()
    }
}