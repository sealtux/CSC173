package com.project.malsseum

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import com.project.malsseum.AppSettings
import com.project.malsseum.Pipeline
import com.project.malsseum.RegionResult
import com.project.malsseum.StarburstView
import com.project.malsseum.Ui
import kotlin.concurrent.thread
import kotlin.math.abs

/**
 * Step 5e: keeps a floating "Scan" button over other apps and captures the screen when tapped.
 *   tap        → hide button, grab the current screen, run the pipeline, show highlights
 *                (the page is frozen while highlights are shown, so they stay on the right words)
 *   tap a highlighted word → meaning card (word, CEFR level, WordNet definition)
 *   tap again  → clear highlights and unfreeze the page
 *   drag       → move the button
 *   long-press → stop everything
 */
class OverlayService : Service() {

    companion object {
        const val EXTRA_RESULT_CODE = "resultCode"
        const val EXTRA_DATA = "data"
        private const val CHANNEL_ID = "scan"
        private const val NOTIF_ID = 1
        private const val TAG = "DifficultWord"
    }

    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())

    // screen capture
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private val frameLock = Any()
    private var latestFrame: Image? = null

    // overlays
    private var button: StarburstView? = null
    private var buttonParams: WindowManager.LayoutParams? = null
    private var highlights: HighlightView? = null
    private var highlightParams: WindowManager.LayoutParams? = null

    @Volatile private var pipeline: Pipeline? = null
    private var busy = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 14+: the service must be in the foreground BEFORE using the capture permission
        startAsForeground()

        if (projection != null) return START_NOT_STICKY        // already running

        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data: Intent? = if (Build.VERSION.SDK_INT >= 33) {
            intent?.getParcelableExtra(EXTRA_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION") intent?.getParcelableExtra(EXTRA_DATA)
        }
        if (code != Activity.RESULT_OK || data == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        startCapture(code, data)
        addOverlays()
        thread { ensurePipeline() }                            // load model + word lists early
        return START_NOT_STICKY
    }

    // ---------------------------------------------------------------- foreground notification

    private fun startAsForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Scanning", NotificationManager.IMPORTANCE_LOW))
        val n = Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("Malsseum Scan is on")
            .setContentText("Tap Scan to find difficult words; tap ✕ to clear. Long-press to stop.")
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    // ---------------------------------------------------------------- screen capture

    private fun startCapture(code: Int, data: Intent) {
        val dpi = resources.displayMetrics.densityDpi
        val w: Int
        val h: Int
        if (Build.VERSION.SDK_INT >= 30) {
            val bounds = wm.maximumWindowMetrics.bounds
            w = bounds.width(); h = bounds.height()
        } else {
            val m = android.util.DisplayMetrics()
            @Suppress("DEPRECATION") wm.defaultDisplay.getRealMetrics(m)
            w = m.widthPixels; h = m.heightPixels
        }

        val ct = HandlerThread("capture").also { it.start() }
        captureThread = ct
        val captureHandler = Handler(ct.looper)

        val mpm = getSystemService(MediaProjectionManager::class.java)
        val proj = mpm.getMediaProjection(code, data) ?: run {
            Log.e(TAG, "Could not get screen capture permission")
            stopSelf()
            return
        }
        // Android 14+: a callback must be registered before creating the virtual display
        proj.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { main.post { stopSelf() } }   // user stopped sharing
        }, main)

        // Keep only the newest frame; older ones are closed right away
        val reader = ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3)
        reader.setOnImageAvailableListener({ r ->
            val img = try { r.acquireLatestImage() } catch (e: Exception) { null }
            if (img != null) synchronized(frameLock) { latestFrame?.close(); latestFrame = img }
        }, captureHandler)

        virtualDisplay = proj.createVirtualDisplay(
            "difficult-word-scan", w, h, dpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface, null, captureHandler)
        projection = proj
        imageReader = reader
    }

    /** Copy the newest screen frame into a Bitmap (null if none has arrived yet). */
    private fun grabFrame(): Bitmap? = synchronized(frameLock) {
        val img = latestFrame ?: return null
        val plane = img.planes[0]
        val rowPixels = plane.rowStride / plane.pixelStride     // rows may have padding at the end
        val bmp = Bitmap.createBitmap(rowPixels, img.height, Bitmap.Config.ARGB_8888)
        val buf = plane.buffer
        buf.rewind()
        val needed = rowPixels * img.height * 4
        if (buf.remaining() >= needed) {
            bmp.copyPixelsFromBuffer(buf)
        } else {
            // some devices leave out the padding after the last row → buffer is a bit short;
            // copy into a full-size buffer (missing bytes stay 0, they're cropped off anyway)
            val full = java.nio.ByteBuffer.allocateDirect(needed)
            full.put(buf)
            full.rewind()
            bmp.copyPixelsFromBuffer(full)
        }
        if (rowPixels == img.width) bmp else Bitmap.createBitmap(bmp, 0, 0, img.width, img.height)
    }

    // ---------------------------------------------------------------- overlays

    @SuppressLint("ClickableViewAccessibility", "SetTextI18n")
    private fun addOverlays() {
        val d = resources.displayMetrics.density

        // full-screen highlight layer (doesn't take touches)
        val hv = HighlightView(this)
        val hp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT)
        hp.gravity = Gravity.TOP or Gravity.START
        hp.alpha = 0.8f   // Android 12+ only lets touches pass through overlays at ≤ 80% opacity
        if (Build.VERSION.SDK_INT >= 28) {
            hp.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        hv.meaningOf = { word -> pipeline?.dictionary?.meaning(word) }   // meaning card text
        wm.addView(hv, hp)
        highlights = hv
        highlightParams = hp

        // floating yellow "SCAN" burst (pulses gently so it's obviously tappable)
        val size = (84 * d).toInt()
        val btn = StarburstView(this).apply {
            textSizePx = 17 * d
            spikes = 14
            contentDescription = "Scan for difficult words"
        }
        val bp = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,      // (no LAYOUT_NO_LIMITS: stay on screen)
            PixelFormat.TRANSLUCENT)
        bp.gravity = Gravity.TOP or Gravity.START
        bp.x = (16 * d).toInt()
        bp.y = (300 * d).toInt()

        val dragSlop = 16 * d          // finger must move this far (≈16dp) before it counts as a drag
        btn.setOnTouchListener(object : View.OnTouchListener {
            var startX = 0; var startY = 0
            var touchX = 0f; var touchY = 0f
            var moved = false; var downAt = 0L
            override fun onTouch(v: View, e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        startX = bp.x; startY = bp.y; touchX = e.rawX; touchY = e.rawY
                        moved = false; downAt = SystemClock.uptimeMillis()
                        btn.stopPulse(); v.scaleX = 0.88f; v.scaleY = 0.88f   // pressed: shrink
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = e.rawX - touchX
                        val dy = e.rawY - touchY
                        if (!moved && (abs(dx) > dragSlop || abs(dy) > dragSlop)) moved = true
                        if (moved) {
                            // keep the whole bubble inside the screen while dragging
                            val (maxX, maxY) = maxButtonPos(size)
                            bp.x = (startX + dx.toInt()).coerceIn(0, maxX)
                            bp.y = (startY + dy.toInt()).coerceIn(0, maxY)
                            wm.updateViewLayout(v, bp)
                        }
                    }
                    MotionEvent.ACTION_UP -> {
                        v.scaleX = 1f; v.scaleY = 1f
                        if (!moved) {
                            val held = SystemClock.uptimeMillis() - downAt
                            Log.i(TAG, "Button tap (held $held ms)")
                            if (held > 1200) stopSelf() else onButtonTap()
                        } else {
                            snapToEdge(v, bp, size)                  // glide to the nearest side
                            if (buttonState == State.IDLE) btn.startPulse()
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        v.scaleX = 1f; v.scaleY = 1f
                        if (buttonState == State.IDLE) btn.startPulse()
                    }
                }
                return true
            }
        })
        wm.addView(btn, bp)
        button = btn
        buttonParams = bp
        setButtonState(State.IDLE)
    }

    /** Largest x / y that still keeps the whole bubble on screen. */
    private fun maxButtonPos(size: Int): Pair<Int, Int> {
        val w: Int
        val h: Int
        if (Build.VERSION.SDK_INT >= 30) {
            val b = wm.currentWindowMetrics.bounds
            w = b.width(); h = b.height()
        } else {
            w = resources.displayMetrics.widthPixels; h = resources.displayMetrics.heightPixels
        }
        return Pair((w - size).coerceAtLeast(0), (h - size).coerceAtLeast(0))
    }

    /** After a drag, slide the bubble to the closer left/right edge (like chat heads). */
    private fun snapToEdge(v: View, bp: WindowManager.LayoutParams, size: Int) {
        val (maxX, maxY) = maxButtonPos(size)
        val margin = (8 * resources.displayMetrics.density).toInt()
        val targetX = if (bp.x + size / 2 < (maxX + size) / 2) margin else maxX - margin
        bp.y = bp.y.coerceIn(margin, maxY - margin)
        android.animation.ValueAnimator.ofInt(bp.x, targetX).apply {
            duration = 180
            addUpdateListener {
                bp.x = it.animatedValue as Int
                runCatching { wm.updateViewLayout(v, bp) }
            }
            start()
        }
    }

    private enum class State { IDLE, BUSY, SHOWING }
    private var buttonState = State.IDLE

    /** IDLE: yellow pulsing SCAN · BUSY: "..." · SHOWING: black burst with yellow ✕ */
    private fun setButtonState(s: State) {
        val b = button ?: return
        buttonState = s
        when (s) {
            State.IDLE -> {
                b.text = "SCAN"; b.fillColor = Ui.YELLOW; b.textColor = Ui.INK; b.outlineColor = Ui.INK
                b.startPulse()
            }
            State.BUSY -> { b.text = "..."; b.stopPulse() }
            State.SHOWING -> {
                b.text = "✕"; b.fillColor = Ui.INK; b.textColor = Ui.YELLOW; b.outlineColor = Ui.YELLOW
                b.stopPulse()
            }
        }
    }

    // ---------------------------------------------------------------- scanning

    private fun onButtonTap() {
        if (busy) return
        val hv = highlights ?: return
        val btn = button ?: return

        if (buttonState == State.SHOWING || hv.hasMarks()) {   // second tap clears the highlights
            hv.clear(); hv.hideStatus()
            setButtonState(State.IDLE)
            setPageFrozen(false)                // let the page scroll again
            return
        }

        busy = true
        hv.clear(); hv.hideStatus()             // nothing of ours may end up in the screenshot
        setButtonState(State.BUSY)
        btn.visibility = View.INVISIBLE
        captureWithRetry(0)
    }

    /** Grab the screen. If no fresh frame has arrived yet, retry a few times before giving up. */
    private fun captureWithRetry(attempt: Int) {
        main.postDelayed({
            val page = runCatching { grabFrame() }.getOrNull()
            if (page == null && attempt < 4) {
                captureWithRetry(attempt + 1)
                return@postDelayed
            }
            button?.visibility = View.VISIBLE
            if (page == null) finishScan("NO SCREEN IMAGE, TRY AGAIN") else runScan(page)
        }, if (attempt == 0) 250L else 150L)
    }

    private fun runScan(page: Bitmap) {
        val hv = highlights ?: return
        setPageFrozen(true)                     // stop scrolling while we scan, so results stay aligned
        val level = AppSettings.readerLevel(this)
        thread {
            var res: List<RegionResult> = emptyList()
            var err: Throwable? = null
            try {
                val t0 = SystemClock.elapsedRealtime()
                res = ensurePipeline().analyze(page, level)
                Log.i(TAG, "Scan: ${res.size} regions in ${SystemClock.elapsedRealtime() - t0} ms")
            } catch (t: Throwable) {            // catch everything, so the button never gets stuck
                err = t
                Log.e(TAG, "Scan failed", t)
            }
            val results = res
            val error = err
            val words = results.flatMap { it.difficult }.distinctBy { it.word }
            main.post {
                when {
                    error != null -> finishScan("SCAN FAILED, TRY AGAIN")
                    results.isEmpty() -> finishScan("NO TEXT FOUND ON SCREEN")
                    words.isEmpty() -> {
                        hv.show(results)        // grey frames show what was detected
                        finishScan("${results.size} TEXT REGIONS · NO DIFFICULT WORDS")
                        main.postDelayed({
                            if (buttonState == State.IDLE && !hv.hasMarks()) hv.clear()
                        }, 3000)
                    }
                    else -> {
                        hv.show(results)
                        val s = if (words.size == 1) "" else "S"
                        hv.showStatus("${results.size} TEXT REGIONS · ${words.size} DIFFICULT WORD$s")
                        setButtonState(State.SHOWING)
                        busy = false
                    }
                }
            }
        }
    }

    /** End a scan that has nothing to highlight: show a message, unfreeze, reset the button. */
    private fun finishScan(msg: String) {
        highlights?.showStatus(msg)
        setPageFrozen(false)
        setButtonState(State.IDLE)
        busy = false
    }

    /**
     * Frozen: the highlight layer catches every touch, so the page underneath can't scroll
     * (and tapping a highlighted word shows its level). Unfrozen: touches pass through as normal.
     */
    private fun setPageFrozen(frozen: Boolean) {
        val hv = highlights ?: return
        val hp = highlightParams ?: return
        hp.flags = if (frozen) hp.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        else hp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        hp.alpha = if (frozen) 1f else 0.8f   // pass-through only works at ≤ 80% opacity
        runCatching { wm.updateViewLayout(hv, hp) }
    }

    private fun ensurePipeline(): Pipeline =
        pipeline ?: synchronized(this) { pipeline ?: Pipeline(this).also { pipeline = it } }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    // ---------------------------------------------------------------- cleanup

    override fun onDestroy() {
        button?.let { runCatching { wm.removeView(it) } }
        highlights?.let { runCatching { wm.removeView(it) } }
        virtualDisplay?.release()
        imageReader?.close()
        synchronized(frameLock) { latestFrame?.close(); latestFrame = null }
        val p = projection
        projection = null
        runCatching { p?.stop() }
        captureThread?.quitSafely()
        pipeline?.close()
        super.onDestroy()
    }
}