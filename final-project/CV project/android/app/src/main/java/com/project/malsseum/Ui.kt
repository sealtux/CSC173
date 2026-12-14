package com.project.malsseum

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** Shared look: dark background, yellow accent, comic headings. */
object Ui {
    val BG = Color.rgb(16, 16, 16)
    val CARD = Color.rgb(30, 30, 30)
    val CARD_LIGHT = Color.rgb(46, 46, 46)
    val YELLOW = Color.rgb(255, 201, 60)
    val INK = Color.rgb(17, 17, 17)
    val TEXT = Color.WHITE
    val MUTED = Color.rgb(165, 165, 165)

    val LEVELS = listOf("A1", "A2", "B1", "B2", "C1", "C2")
    val LEVEL_NAMES = mapOf(
        "A1" to "beginner", "A2" to "elementary", "B1" to "intermediate",
        "B2" to "upper intermediate", "C1" to "advanced", "C2" to "near-native")

    @Volatile private var comic: Typeface? = null

    /**
     * Comic heading font. Put a font file at app/src/main/assets/fonts/Bangers-Regular.ttf
     * to use it; without the file, a heavy bold system font is used instead.
     */
    fun comicFont(ctx: Context): Typeface = comic ?: run {
        val tf = try {
            Typeface.createFromAsset(ctx.assets, "fonts/Bangers-Regular.ttf")
        } catch (e: Exception) {
            Typeface.create("sans-serif-black", Typeface.NORMAL)
        }
        comic = tf
        tf
    }

    fun dp(ctx: Context, v: Float) = v * ctx.resources.displayMetrics.density

    fun rounded(fill: Int, radiusPx: Float, strokeColor: Int? = null, strokePx: Int = 0) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx
            if (strokeColor != null) setStroke(strokePx, strokeColor)
        }
}

/** Saved settings (survive app restarts). */
object AppSettings {
    private const val PREFS = "settings"
    fun readerLevel(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("level", "B1") ?: "B1"
    fun setReaderLevel(ctx: Context, level: String) =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("level", level).apply()
}

/** Jagged comic "burst" button with text in the middle (like a manga sound-effect balloon). */
class StarburstView(context: Context) : View(context) {

    var text = "SCAN"
        set(v) { field = v; invalidate() }
    var fillColor = Ui.YELLOW
        set(v) { field = v; fillPaint.color = v; invalidate() }
    var textColor = Ui.INK
        set(v) { field = v; textPaint.color = v; invalidate() }
    var outlineColor = Ui.INK
        set(v) { field = v; strokePaint.color = v; invalidate() }
    var spikes = 14
        set(v) { field = v; buildPath(width, height); invalidate() }
    var textSizePx = Ui.dp(context, 18f)
        set(v) { field = v; textPaint.textSize = v; invalidate() }

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL; color = fillColor }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = Ui.dp(context, 3f)
        strokeJoin = Paint.Join.ROUND; color = outlineColor
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = textColor; textAlign = Paint.Align.CENTER
        typeface = Ui.comicFont(context); textSize = textSizePx
    }
    private val path = Path()
    private var pulse: ObjectAnimator? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = buildPath(w, h)

    private fun buildPath(w: Int, h: Int) {
        path.reset()
        if (w == 0 || h == 0) return
        val cx = w / 2f
        val cy = h / 2f
        val margin = strokePaint.strokeWidth + w * 0.06f      // room for the pulse animation
        val rx = w / 2f - margin
        val ry = h / 2f - margin
        val points = spikes * 2
        for (i in 0 until points) {
            val a = Math.PI * i / spikes - Math.PI / 2
            val k = if (i % 2 == 0) 1f else 0.80f                // outer tip / inner notch
            val x = cx + (rx * k * cos(a)).toFloat()
            val y = cy + (ry * k * sin(a)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPath(path, fillPaint)
        canvas.drawPath(path, strokePaint)
        val fm = textPaint.fontMetrics
        canvas.drawText(text, width / 2f, height / 2f - (fm.ascent + fm.descent) / 2, textPaint)
    }

    override fun setPressed(pressed: Boolean) {             // press feedback for normal buttons
        super.setPressed(pressed)
        alpha = if (pressed) 0.75f else 1f
    }

    /** Gentle "breathing" so it's obvious the burst can be tapped. */
    fun startPulse() {
        if (pulse != null) return
        pulse = ObjectAnimator.ofPropertyValuesHolder(
            this,
            PropertyValuesHolder.ofFloat(SCALE_X, 1f, 1.07f),
            PropertyValuesHolder.ofFloat(SCALE_Y, 1f, 1.07f),
        ).apply {
            duration = 700
            repeatCount = ValueAnimator.INFINITE
            repeatMode = ValueAnimator.REVERSE
            interpolator = AccelerateDecelerateInterpolator()
            start()
        }
    }

    fun stopPulse() {
        pulse?.cancel()
        pulse = null
        scaleX = 1f
        scaleY = 1f
    }
}

/** Dark manga "speed lines" background. */
class SpeedLinesView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(32, 32, 32); style = Paint.Style.FILL }
    private val rnd = Random(7)
    // each ray: angle (degrees), width (degrees), where it starts (fraction of the radius)
    private val rays = List(80) { Triple(rnd.nextFloat() * 360f, 0.3f + rnd.nextFloat() * 1.4f, 0.15f + rnd.nextFloat() * 0.25f) }
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val cy = height * 0.4f
        val far = hypot(width.toFloat(), height.toFloat())
        for ((angle, w, start) in rays) {
            val a = Math.toRadians(angle.toDouble())
            val a1 = Math.toRadians((angle - w / 2).toDouble())
            val a2 = Math.toRadians((angle + w / 2).toDouble())
            val r0 = far * start
            path.reset()
            path.moveTo(cx + (r0 * cos(a)).toFloat(), cy + (r0 * sin(a)).toFloat())
            path.lineTo(cx + (far * cos(a1)).toFloat(), cy + (far * sin(a1)).toFloat())
            path.lineTo(cx + (far * cos(a2)).toFloat(), cy + (far * sin(a2)).toFloat())
            path.close()
            canvas.drawPath(path, paint)
        }
    }
}