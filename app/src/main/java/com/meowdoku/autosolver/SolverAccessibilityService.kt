package com.meowdoku.autosolver

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

class SolverAccessibilityService : AccessibilityService() {

    private class Tap(val x: Float, val y: Float, val gapAfterMs: Long)

    private var windowManager: WindowManager? = null
    private var controlPanel: LinearLayout? = null
    private var panelParams: WindowManager.LayoutParams? = null
    private var boardOverlay: BoardOverlayView? = null
    private var stealthButton: View? = null

    private var statusText: TextView? = null
    private var nChip: TextView? = null
    private var tapsChip: TextView? = null
    private var gridChip: TextView? = null

    private var forcedN = 0 // 0 = автоопределение
    private var showGrid = true
    private var currentDisplayGridSize = 9
    private var isStealthMode = false

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false

    // автоподгонка сетки
    private var scanning = false
    private var lastShotAt = 0L
    private var boardFound = false
    private var lastRegions = ""
    private val autoScan = object : Runnable {
        override fun run() {
            scanBoard()
            mainHandler.postDelayed(this, 1500L)
        }
    }

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        mainHandler.post { refreshChips() }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        Prefs.get(this).registerOnSharedPreferenceChangeListener(prefsListener)
        showGrid = Prefs.grid(this)
        setupOverlays()
        refreshChips()
        mainHandler.post(autoScan)
    }

    // ---------- автоподгонка сетки ----------

    /** Находит поле на экране и переставляет сетку. На время снимка сетка на миг скрывается. */
    private fun scanBoard() {
        val overlay = boardOverlay ?: return
        if (busy || scanning || isStealthMode || !showGrid || overlay.width == 0) return
        scanning = true
        val forced = forcedN

        // панель управления не скрываем (чтобы не мигала), а закрашиваем на снимке
        val panel = Rect()
        controlPanel?.let {
            val p = IntArray(2)
            it.getLocationOnScreen(p)
            panel.set(p[0], p[1], p[0] + it.width, p[1] + it.height)
        }

        overlay.visibility = View.INVISIBLE
        mainHandler.postDelayed({
            lastShotAt = SystemClock.uptimeMillis()
            shoot { bmp ->
                mainHandler.post { if (!isStealthMode && !busy) overlay.visibility = View.VISIBLE }
                var found: Analysis? = null
                if (bmp != null) {
                    try {
                        val w = bmp.width
                        val h = bmp.height
                        val px = IntArray(w * h)
                        bmp.getPixels(px, 0, w, 0, 0, w, h)
                        if (panel.intersect(0, 0, w, h)) {
                            val bg = Vision.estimateBg(px, w, h)
                            for (y in panel.top until panel.bottom) px.fill(bg, y * w + panel.left, y * w + panel.right)
                        }
                        found = Vision.analyze(px, w, h, null, forced).takeIf { it.solution != null }
                    } catch (_: Exception) {
                    }
                    bmp.recycle()
                }
                mainHandler.post {
                    scanning = false
                    // пока снимали, могли нажать «Решить» — тогда этот результат не нужен
                    if (bmp != null && !busy) showBoard(found)
                }
            }
        }, 90L)
    }

    private fun showBoard(a: Analysis?) {
        val overlay = boardOverlay ?: return
        boardFound = a != null
        if (a != null) {
            val regions = a.regions.joinToString(";") { it.joinToString(",") }
            if (regions != lastRegions) overlay.solvedCats = emptyList() // другое поле
            lastRegions = regions
            placeBoard(a)
        }
        overlay.invalidate()
    }

    /** Координаты снимка = координаты экрана; переводим их в координаты окна с сеткой (учёт выреза). */
    private fun placeBoard(a: Analysis) {
        val overlay = boardOverlay ?: return
        val loc = IntArray(2)
        overlay.getLocationOnScreen(loc)
        overlay.boardRect.set(a.left - loc[0], a.top - loc[1], a.right - loc[0], a.bottom - loc[1])
        currentDisplayGridSize = a.n
    }

    // ---------- оформление ----------

    private fun chip(label: String, onClick: () -> Unit): TextView = TextView(this).apply {
        text = label
        textSize = 12f
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Ui.TEXT)
        maxLines = 1
        val h = Ui.dp(this@SolverAccessibilityService, 6)
        val v = Ui.dp(this@SolverAccessibilityService, 10)
        setPadding(h, v, h, v)
        background = Ui.round(this@SolverAccessibilityService, Ui.CARD2, 12f, Ui.STROKE, 1f)
        layoutParams = Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            val m = Ui.dp(this@SolverAccessibilityService, 3)
            setMargins(m, 0, m, 0)
        }
        setOnClickListener { onClick() }
    }

    private fun styleChip(tv: TextView?, on: Boolean) {
        tv ?: return
        tv.background = if (on) Ui.round(this, 0x338B5CF6, 12f, Ui.VIOLET, 1.5f)
        else Ui.round(this, Ui.CARD2, 12f, Ui.STROKE, 1f)
        tv.setTextColor(if (on) Ui.TEXT else Ui.MUTED)
    }

    private fun refreshChips() {
        showGrid = Prefs.grid(this)
        nChip?.text = if (forcedN == 0) "N авто" else "N ${forcedN}×$forcedN"
        styleChip(nChip, forcedN != 0)
        tapsChip?.text = "👆 ×${Prefs.taps(this)}"
        styleChip(tapsChip, Prefs.taps(this) > 1)
        gridChip?.text = if (showGrid) "▦ Сетка" else "▢ Сетка"
        styleChip(gridChip, showGrid)
        boardOverlay?.invalidate()
    }

    private fun setupOverlays() {
        val metrics = resources.displayMetrics
        val screenW = metrics.widthPixels
        val screenH = metrics.heightPixels
        val density = metrics.density

        boardOverlay = BoardOverlayView(this).apply {
            val side = (screenW * 0.92f).toInt()
            val left = (screenW - side) / 2f
            val top = (screenH * 0.34f)
            boardRect.set(left, top, left + side, top + side)
        }

        val boardParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        windowManager?.addView(boardOverlay, boardParams)

        val panelW = screenW - Ui.dp(this, 24)
        val lp = WindowManager.LayoutParams(
            panelW,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = Ui.dp(this@SolverAccessibilityService, 28)
        }
        panelParams = lp

        // заголовок: название + «ручка» для перетаскивания панели по вертикали
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, Ui.dp(this@SolverAccessibilityService, 4))
            addView(Ui.text(this@SolverAccessibilityService, "🐱 Meowdoku", 15f, Ui.TEXT, true), Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(Ui.text(this@SolverAccessibilityService, "⠿ тяни", 11f, Ui.MUTED))
        }
        var downY = 0f
        var startY = 0
        header.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { downY = e.rawY; startY = lp.y }
                MotionEvent.ACTION_MOVE -> {
                    lp.y = (startY + (e.rawY - downY).toInt()).coerceIn(0, screenH - Ui.dp(this, 120))
                    try { windowManager?.updateViewLayout(controlPanel, lp) } catch (_: Exception) {}
                }
            }
            true
        }

        statusText = Ui.text(this, "Готов. Открой поле и жми «Решить»", 12f, Ui.MUTED).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, 0, 0, Ui.dp(this@SolverAccessibilityService, 8))
        }

        val chipsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            val nc = chip("N авто") { cycleN() }
            nc.setOnLongClickListener { forcedN = 0; refreshChips(); setStatus("Размер поля: определять автоматически"); true }
            nChip = nc
            val tc = chip("👆 ×1") {
                val next = if (Prefs.taps(this@SolverAccessibilityService) >= 3) 1 else Prefs.taps(this@SolverAccessibilityService) + 1
                Prefs.setTaps(this@SolverAccessibilityService, next)
                refreshChips()
                setStatus("Тапов на одного кота: $next")
            }
            tapsChip = tc
            val gc = chip("▦ Сетка") {
                Prefs.setGrid(this@SolverAccessibilityService, !Prefs.grid(this@SolverAccessibilityService))
                refreshChips()
            }
            gridChip = gc
            val sc = chip("👻") { enterStealthMode() }
            val cc = chip("✕") { disableSelf() }
            addView(nc); addView(tc); addView(gc); addView(sc); addView(cc)
        }

        val solveBtn = TextView(this).apply {
            text = "⚡  РЕШИТЬ"
            textSize = 16f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = Ui.gradient(this@SolverAccessibilityService, Ui.VIOLET, Ui.PINK, 14f)
            layoutParams = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this@SolverAccessibilityService, 48)).apply {
                topMargin = Ui.dp(this@SolverAccessibilityService, 10)
            }
            setOnClickListener { captureAndSolveBot() }
        }

        controlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@SolverAccessibilityService, 14)
            setPadding(p, p, p, p)
            background = Ui.round(this@SolverAccessibilityService, 0xF2171724.toInt(), 22f, Ui.STROKE, 1f)
            addView(header)
            addView(statusText)
            addView(chipsRow)
            addView(solveBtn)
        }
        windowManager?.addView(controlPanel, lp)

        val stealthSize = (110 * density).toInt()
        val stealthParams = WindowManager.LayoutParams(
            stealthSize,
            stealthSize,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = 0
            y = 0
        }

        stealthButton = View(this).apply {
            setBackgroundColor(Color.TRANSPARENT)
            visibility = View.GONE
            isLongClickable = true
            setOnClickListener { captureAndSolveBot() }
            setOnLongClickListener {
                exitStealthMode()
                true
            }
        }
        windowManager?.addView(stealthButton, stealthParams)
    }

    private fun cycleN() {
        forcedN = when {
            forcedN == 0 -> 5
            forcedN >= Vision.MAX_N -> 0
            else -> forcedN + 1
        }
        refreshChips()
        setStatus(if (forcedN == 0) "Размер поля: определять автоматически" else "Размер поля задан: ${forcedN}×$forcedN")
    }

    // ---------- общее ----------

    private fun setStatus(text: String) {
        if (Looper.myLooper() == Looper.getMainLooper()) statusText?.text = text
        else mainHandler.post { statusText?.text = text }
    }

    private fun setUiVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.INVISIBLE
        boardOverlay?.visibility = if (isStealthMode && visible) View.GONE else v
        controlPanel?.visibility = if (isStealthMode && visible) View.GONE else v
    }

    /** Скриншот в фоновом потоке. Колбэк вызывается с мягким ARGB_8888-битмапом или null. */
    private fun shoot(onResult: (Bitmap?) -> Unit) {
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, worker, object : TakeScreenshotCallback {
                override fun onSuccess(screenshotResult: ScreenshotResult) {
                    var soft: Bitmap? = null
                    try {
                        val hw = Bitmap.wrapHardwareBuffer(screenshotResult.hardwareBuffer, screenshotResult.colorSpace)
                        soft = hw?.copy(Bitmap.Config.ARGB_8888, false)
                        hw?.recycle()
                    } catch (_: Exception) {
                    } finally {
                        try { screenshotResult.hardwareBuffer.close() } catch (_: Exception) {}
                    }
                    onResult(soft)
                }

                override fun onFailure(errorCode: Int) {
                    onResult(null)
                }
            })
        } catch (e: Exception) {
            onResult(null)
        }
    }

    // ---------- бот ----------

    private fun captureAndSolveBot() {
        if (busy) return
        val overlay = boardOverlay ?: return
        // дождаться конца фонового снимка: система не даёт делать скриншоты слишком часто
        if (scanning || SystemClock.uptimeMillis() - lastShotAt < 400L) {
            mainHandler.postDelayed({ captureAndSolveBot() }, 150L)
            return
        }
        busy = true
        val loc = IntArray(2)
        overlay.getLocationOnScreen(loc)
        val rect = RectF(overlay.boardRect).apply { offset(loc[0].toFloat(), loc[1].toFloat()) }
        val forced = forcedN
        val tapsPerCat = Prefs.taps(this)
        setStatus("📸 Смотрю на поле…")
        setUiVisible(false)

        mainHandler.postDelayed({
            shoot { bmp ->
                mainHandler.post { setUiVisible(true) }
                if (bmp == null) {
                    setStatus("⚠️ Не удалось сделать скриншот")
                    busy = false
                    return@shoot
                }
                val t0 = System.currentTimeMillis()
                val w = bmp.width
                val h = bmp.height
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)

                val fallback = floatArrayOf(rect.left, rect.top, rect.right, rect.bottom)

                val analysis = try {
                    Vision.analyze(px, w, h, fallback, forced)
                } catch (e: Exception) {
                    saveDebug(bmp, "Ошибка анализа: ${e.message}")
                    bmp.recycle()
                    setStatus("⚠️ Ошибка распознавания (см. диагностику в приложении)")
                    busy = false
                    return@shoot
                }
                val ms = System.currentTimeMillis() - t0
                saveDebug(bmp, analysis.log + "время: $ms мс\n")
                bmp.recycle()

                val solution = analysis.solution
                if (solution == null) {
                    mainHandler.post {
                        boardOverlay?.let {
                            placeBoard(analysis)
                            boardFound = true
                            it.solvedCats = emptyList()
                            it.invalidate()
                        }
                        statusText?.text = "⚠️ Не распознал поле (N=${analysis.n}). Выбери N кнопкой и повтори"
                    }
                    busy = false
                    return@shoot
                }

                // координаты скриншота и жестов совпадают
                val cell = (analysis.right - analysis.left) / analysis.n
                val toTap = solution.filter { !analysis.existing.contains(it) }
                val taps = ArrayList<Tap>()
                for ((r, c) in toTap) {
                    val x = (analysis.left + (c + 0.5f) * cell)
                    val y = (analysis.top + (r + 0.5f) * cell)
                    for (i in 0 until tapsPerCat) taps.add(Tap(x, y, if (i < tapsPerCat - 1) 90L else 30L))
                }

                mainHandler.post {
                    boardOverlay?.let {
                        placeBoard(analysis)
                        boardFound = true
                        lastRegions = analysis.regions.joinToString(";") { it.joinToString(",") }
                        it.solvedCats = solution
                        it.invalidate()
                    }
                    statusText?.text = "✅ Решил ${analysis.n}×${analysis.n} за $ms мс · ставлю ${toTap.size} котов" +
                        if (tapsPerCat > 1) " (по $tapsPerCat тапа)" else ""
                    tapChain(taps, 0, 0)
                }
            }
        }, 90L)
    }

    /** Тапы по очереди: следующий — только после завершения предыдущего. */
    private fun tapChain(taps: List<Tap>, index: Int, retry: Int) {
        if (index >= taps.size) {
            statusText?.text = "🎉 Готово! Жми ещё раз на новом поле"
            busy = false
            return
        }
        val t = taps[index]
        val path = Path().apply { moveTo(t.x, t.y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 35L))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                mainHandler.postDelayed({ tapChain(taps, index + 1, 0) }, t.gapAfterMs)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (retry < 2) mainHandler.postDelayed({ tapChain(taps, index, retry + 1) }, 80L)
                else mainHandler.postDelayed({ tapChain(taps, index + 1, 0) }, t.gapAfterMs)
            }
        }, null)
        if (!accepted) {
            if (retry < 2) mainHandler.postDelayed({ tapChain(taps, index, retry + 1) }, 100L)
            else mainHandler.postDelayed({ tapChain(taps, index + 1, 0) }, t.gapAfterMs)
        }
    }

    private fun saveDebug(bmp: Bitmap, log: String) {
        try {
            val dir = getExternalFilesDir(null) ?: return
            File(dir, "last_log.txt").writeText(log)
            File(dir, "last_shot.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 90, it) }
        } catch (_: Exception) {
        }
    }

    // ---------- скрытый режим ----------

    private fun enterStealthMode() {
        isStealthMode = true
        controlPanel?.visibility = View.GONE
        boardOverlay?.visibility = View.GONE
        stealthButton?.visibility = View.VISIBLE
    }

    private fun exitStealthMode() {
        isStealthMode = false
        stealthButton?.visibility = View.GONE
        controlPanel?.visibility = View.VISIBLE
        boardOverlay?.visibility = View.VISIBLE
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        try { Prefs.get(this).unregisterOnSharedPreferenceChangeListener(prefsListener) } catch (_: Exception) {}
        try {
            boardOverlay?.let { windowManager?.removeView(it) }
            controlPanel?.let { windowManager?.removeView(it) }
            stealthButton?.let { windowManager?.removeView(it) }
        } catch (_: Exception) {
        }
        worker.shutdown()
    }

    inner class BoardOverlayView(context: Context) : View(context) {
        val boardRect = RectF()
        var solvedCats: List<Pair<Int, Int>> = emptyList()

        private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 139, 92, 246)
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(120, 236, 72, 153)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val catTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 44f
        }
        private val markerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(200, 139, 92, 246)
            style = Paint.Style.FILL
        }
        private val markerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(230, 255, 255, 255)
            style = Paint.Style.STROKE
            strokeWidth = 3f
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (isStealthMode || !boardFound) return
            val n = currentDisplayGridSize.coerceIn(Vision.MIN_N, Vision.MAX_N)
            val cellW = boardRect.width() / n.toFloat()
            val cellH = boardRect.height() / n.toFloat()

            if (showGrid) {
                canvas.drawRoundRect(boardRect, 12f, 12f, borderPaint)
                for (i in 1 until n) {
                    val x = boardRect.left + i * cellW
                    val y = boardRect.top + i * cellH
                    canvas.drawLine(x, boardRect.top, x, boardRect.bottom, gridPaint)
                    canvas.drawLine(boardRect.left, y, boardRect.right, y, gridPaint)
                }
            }

            catTextPaint.textSize = (cellW * 0.52f).coerceIn(16f, 60f)
            for ((r, c) in solvedCats) {
                val cx = boardRect.left + (c + 0.5f) * cellW
                val cy = boardRect.top + (r + 0.5f) * cellH
                canvas.drawCircle(cx, cy, cellW * 0.32f, markerBgPaint)
                canvas.drawCircle(cx, cy, cellW * 0.32f, markerRingPaint)
                canvas.drawText("🐱", cx, cy + catTextPaint.textSize * 0.35f, catTextPaint)
            }
        }
    }
}
