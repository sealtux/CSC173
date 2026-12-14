package com.project.malsseum

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.project.malsseum.AppSettings
import com.project.malsseum.Pipeline
import com.project.malsseum.RegionResult
import com.project.malsseum.SpeedLinesView
import com.project.malsseum.StarburstView
import com.project.malsseum.Ui
import kotlin.concurrent.thread

/**
 * MALSSEUM SCAN start screen (dark + yellow manga style):
 *   reading-level chips · how it works · START SCANNING burst · RUN TEST IMAGE
 */
class MainActivity : AppCompatActivity() {

    private val readerLevels = listOf("A1", "A2", "B1", "B2", "C1")   // C2 readers: nothing is difficult

    private lateinit var status: TextView
    private lateinit var image: ImageView
    private lateinit var levelInfo: TextView
    private val chips = LinkedHashMap<String, TextView>()

    private val captureLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
            val data = res.data
            if (res.resultCode == RESULT_OK && data != null) {
                val intent = Intent(this, OverlayService::class.java)
                    .putExtra(OverlayService.EXTRA_RESULT_CODE, res.resultCode)
                    .putExtra(OverlayService.EXTRA_DATA, data)
                ContextCompat.startForegroundService(this, intent)
                showStatus("Scanner is on. Open your manhwa and tap the yellow SCAN burst.\nLong-press it to stop.")
                moveTaskToBack(true)
            } else {
                showStatus("Screen capture was not allowed.")
            }
        }

    private val notificationLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildUi())
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        refreshLevel()
    }

    // ------------------------------------------------------------------ layout (built in code)

    private fun dp(v: Float) = Ui.dp(this, v)
    private fun dpi(v: Float) = dp(v).toInt()

    private fun buildUi(): View {
        val comic = Ui.comicFont(this)
        val root = FrameLayout(this).apply { setBackgroundColor(Ui.BG) }
        root.addView(SpeedLinesView(this), FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        val scroll = ScrollView(this).apply { fitsSystemWindows = true; isFillViewport = true }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dpi(20f), dpi(28f), dpi(20f), dpi(36f))
        }
        scroll.addView(col)
        root.addView(scroll, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // title
        col.addView(TextView(this).apply {
            text = "MALSSEUM\nSCAN"
            typeface = comic; textSize = 38f; setTextColor(Ui.YELLOW)
            setLineSpacing(0f, 0.9f); letterSpacing = 0.02f
        })
        col.addView(TextView(this).apply {
            text = "말씀 (malsseum) · \"words\". Spot difficult words in every panel. Works offline."
            setTextColor(Ui.MUTED); textSize = 14f
            setPadding(0, dpi(6f), 0, dpi(24f))
        })

        // reading level chips
        col.addView(sectionTitle("YOUR READING LEVEL"))
        val chipRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (lv in readerLevels) {
            val chip = TextView(this).apply {
                text = lv; typeface = comic; textSize = 18f; gravity = Gravity.CENTER
                setPadding(0, dpi(9f), 0, dpi(9f))
                setOnClickListener { AppSettings.setReaderLevel(this@MainActivity, lv); refreshLevel() }
            }
            chipRow.addView(chip, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                if (lv != readerLevels.last()) marginEnd = dpi(8f)
            })
            chips[lv] = chip
        }
        col.addView(chipRow)
        levelInfo = TextView(this).apply {
            setTextColor(Ui.MUTED); textSize = 13f
            setPadding(0, dpi(10f), 0, dpi(22f))
        }
        col.addView(levelInfo)

        // how it works
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.rounded(Ui.CARD, dp(16f))
            setPadding(dpi(18f), dpi(16f), dpi(18f), dpi(8f))
        }
        card.addView(sectionTitle("HOW IT WORKS"))
        listOf(
            "Tap START SCANNING and allow screen capture (choose \"Entire screen\").",
            "Open your manhwa and tap the yellow SCAN burst.",
            "Tap a yellow word to see its meaning. Tap ✕ when you're done.",
        ).forEachIndexed { i, s -> card.addView(step(i + 1, s)) }
        col.addView(card)

        // big pulsing burst button
        val start = StarburstView(this).apply {
            text = "START SCANNING  →"; textSizePx = dp(22f); spikes = 20
            contentDescription = "Start scanning"
            setOnClickListener { startFloatingButton() }
        }
        col.addView(start, LinearLayout.LayoutParams(dpi(310f), dpi(124f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = dpi(22f)
        })
        start.post { start.startPulse() }

        // outlined secondary button
        col.addView(TextView(this).apply {
            text = "RUN TEST IMAGE"; typeface = comic; textSize = 17f
            setTextColor(Ui.YELLOW); gravity = Gravity.CENTER
            background = Ui.rounded(Color.TRANSPARENT, dp(24f), Ui.YELLOW, dpi(2f))
            setPadding(dpi(26f), dpi(10f), dpi(26f), dpi(10f))
            setOnClickListener { runTestImage() }
        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL; topMargin = dpi(6f)
        })

        status = TextView(this).apply {
            setTextColor(Ui.TEXT); textSize = 13f; typeface = Typeface.MONOSPACE
            background = Ui.rounded(Ui.CARD, dp(12f))
            setPadding(dpi(14f), dpi(12f), dpi(14f), dpi(12f))
            visibility = View.GONE
        }
        col.addView(status, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dpi(20f) })

        image = ImageView(this).apply { adjustViewBounds = true }
        col.addView(image, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dpi(12f) })
        return root
    }

    private fun sectionTitle(t: String) = TextView(this).apply {
        text = t; typeface = Ui.comicFont(this@MainActivity); textSize = 20f
        setTextColor(Ui.TEXT); setPadding(0, 0, 0, dpi(10f))
    }

    private fun step(n: Int, s: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 0, 0, dpi(10f))
        addView(TextView(this@MainActivity).apply {
            text = "$n"; typeface = Ui.comicFont(this@MainActivity); textSize = 14f
            setTextColor(Ui.INK); gravity = Gravity.CENTER
            background = Ui.rounded(Ui.YELLOW, dp(12f))
        }, LinearLayout.LayoutParams(dpi(24f), dpi(24f)).apply { marginEnd = dpi(12f) })
        addView(TextView(this@MainActivity).apply {
            text = s; setTextColor(Ui.TEXT); textSize = 14f
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
    }

    private fun refreshLevel() {
        val lv = AppSettings.readerLevel(this)
        for ((k, chip) in chips) {
            if (k == lv) {
                chip.background = Ui.rounded(Ui.YELLOW, dp(10f)); chip.setTextColor(Ui.INK)
            } else {
                chip.background = Ui.rounded(Ui.CARD_LIGHT, dp(10f)); chip.setTextColor(Ui.TEXT)
            }
        }
        val next = Ui.LEVELS.getOrNull(Ui.LEVELS.indexOf(lv) + 1) ?: "C2"
        levelInfo.text = "$lv · ${Ui.LEVEL_NAMES[lv]}: words at $next and above get highlighted."
    }

    private fun showStatus(msg: String) {
        status.text = msg
        status.visibility = View.VISIBLE
    }

    // ------------------------------------------------------------------ actions

    private fun startFloatingButton() {
        if (!Settings.canDrawOverlays(this)) {
            showStatus("Turn on \"Allow display over other apps\" for this app, then come back and tap START again.")
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        captureLauncher.launch(mpm.createScreenCaptureIntent())
    }

    // one pipeline for the test screen, reused between taps and freed in onDestroy
    @Volatile private var testPipeline: Pipeline? = null
    private var testRunning = false               // only touched on the main thread

    override fun onDestroy() {
        // a running test is still using the pipeline; it closes it itself when it finishes
        if (!testRunning) { testPipeline?.close(); testPipeline = null }
        super.onDestroy()
    }

    private fun runTestImage() {
        if (testRunning) return                   // ignore taps while a test is running
        testRunning = true
        showStatus("Running test image…")
        val level = AppSettings.readerLevel(this)
        thread {
            try {
                val pipeline = testPipeline ?: Pipeline(this).also {
                    it.detector.detect(Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888))  // warm-up run
                    testPipeline = it
                }
                val page = assets.open("test3.jpg").use { BitmapFactory.decodeStream(it) }

                val t0 = SystemClock.elapsedRealtime()
                val results = pipeline.analyze(page, level)
                val ms = SystemClock.elapsedRealtime() - t0

                val summary = buildString {
                    appendLine("Level $level · ${results.size} text regions · $ms ms")
                    appendLine()
                    results.forEachIndexed { i, r ->
                        appendLine("[${i + 1}] ${r.detection.name}  ${"%.2f".format(r.detection.score)}")
                        appendLine("    ${r.text.ifBlank { "(no text read)" }}")
                        val list = if (r.difficult.isEmpty()) "none" else r.difficult.joinToString(", ") { h ->
                            "${h.word} (${h.level})" + if (h.ocrFixed) " [OCR-fixed]" else ""
                        }
                        appendLine("    difficult: $list")
                    }
                }
                Log.i("DifficultWord", summary)
                runOnUiThread {
                    testRunning = false
                    if (isDestroyed) { pipeline.close(); return@runOnUiThread }
                    image.setImageBitmap(drawResult(page, results))   // views belong on the main thread
                    showStatus(summary.trimEnd())
                }
            } catch (e: Exception) {
                Log.e("DifficultWord", "Test failed", e)
                runOnUiThread {
                    testRunning = false
                    if (isDestroyed) testPipeline?.close()
                    showStatus("Error: ${e.message}")
                }
            }
        }
    }

    /** Same look as the live overlay, drawn onto a copy of the test image. */
    private fun drawResult(src: Bitmap, results: List<RegionResult>): Bitmap {
        val bmp = src.copy(Bitmap.Config.ARGB_8888, true)
        val hv = HighlightView(this)
        hv.show(results)
        hv.drawMarks(Canvas(bmp))
        return bmp
    }
}