package com.meowdoku.autosolver

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

class SolverAccessibilityService : AccessibilityService() {

    private var windowManager: WindowManager? = null
    private var controlPanel: LinearLayout? = null
    private var boardOverlay: BoardOverlayView? = null
    private var stealthButton: View? = null

    private var statusText: TextView? = null
    private var nButton: Button? = null
    private var forcedN = 0 // 0 = автоопределение
    private var currentDisplayGridSize = 9
    private var isStealthMode = false
    private var activeMode = "bot" // "bot" или "ai"

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    @Volatile private var busy = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(Context.WINDOW_SERVICE) as WindowManager
        setupOverlays()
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

        val panelParams = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = 30
        }

        controlPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(245, 18, 18, 26))
            setPadding(12, 10, 12, 10)

            statusText = TextView(context).apply {
                text = "Режим: 🤖 Бот Meowdoku"
                setTextColor(Color.WHITE)
                textSize = 11f
                setPadding(8, 2, 8, 4)
            }

            val bottomRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, 4, 0, 0)
            }

            fun smallButton(label: String, color: Int, onClick: () -> Unit): Button = Button(context).apply {
                text = label
                textSize = 12f
                minWidth = 0
                minimumWidth = 0
                setPadding(6, 0, 6, 0)
                setBackgroundColor(color)
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnClickListener { onClick() }
            }

            val botTabBtn = smallButton("🤖 Бот", Color.rgb(22, 163, 74)) {
                activeMode = "bot"
                statusText?.text = "Режим: 🤖 Бот Meowdoku"
            }
            val aiTabBtn = smallButton("🧠 ИИ", Color.rgb(37, 99, 235)) {
                activeMode = "ai"
                statusText?.text = "Режим: 🧠 ИИ-Агент"
            }
            val nBtn = smallButton("N:авто", Color.rgb(124, 58, 237)) {
                forcedN = when {
                    forcedN == 0 -> 5
                    forcedN >= Vision.MAX_N -> 0
                    else -> forcedN + 1
                }
                nButton?.text = if (forcedN == 0) "N:авто" else "N:$forcedN"
                statusText?.text = if (forcedN == 0) "Размер поля: определять автоматически" else "Размер поля задан: ${forcedN}x$forcedN"
            }
            nBtn.setOnLongClickListener {
                forcedN = 0
                nButton?.text = "N:авто"
                statusText?.text = "Размер поля: определять автоматически"
                true
            }
            nButton = nBtn
            val actionBtn = smallButton("⚡ ПУСК", Color.rgb(220, 38, 38)) {
                if (activeMode == "bot") captureAndSolveBot() else captureAndRunAi()
            }
            val stealthBtn = smallButton("👻", Color.rgb(55, 65, 81)) { enterStealthMode() }
            val closeBtn = smallButton("✕", Color.rgb(100, 100, 100)) { disableSelf() }

            bottomRow.addView(botTabBtn)
            bottomRow.addView(aiTabBtn)
            bottomRow.addView(nBtn)
            bottomRow.addView(actionBtn)
            bottomRow.addView(stealthBtn)
            bottomRow.addView(closeBtn)

            addView(statusText)
            addView(bottomRow)
        }

        windowManager?.addView(controlPanel, panelParams)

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
            setOnClickListener {
                if (activeMode == "bot") captureAndSolveBot() else captureAndRunAi()
            }
            setOnLongClickListener {
                exitStealthMode()
                true
            }
        }

        windowManager?.addView(stealthButton, stealthParams)
    }

    // ---------- общее ----------

    private fun setUiVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.INVISIBLE
        boardOverlay?.visibility = if (isStealthMode && visible) View.GONE else v
        controlPanel?.visibility = if (isStealthMode && visible) View.GONE else v
    }

    private fun status(text: String) {
        mainHandler.post { statusText?.text = text }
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

    private fun finishRun() {
        busy = false
        mainHandler.post { setUiVisible(true) }
    }

    // ---------- бот ----------

    private fun captureAndSolveBot() {
        if (busy) return
        val overlay = boardOverlay ?: return
        busy = true
        val viewW = if (overlay.width > 0) overlay.width.toFloat() else resources.displayMetrics.widthPixels.toFloat()
        val viewH = if (overlay.height > 0) overlay.height.toFloat() else resources.displayMetrics.heightPixels.toFloat()
        val rect = RectF(overlay.boardRect)
        val forced = forcedN
        setUiVisible(false)

        mainHandler.postDelayed({
            shoot { bmp ->
                mainHandler.post { setUiVisible(true) }
                if (bmp == null) {
                    status("⚠️ Не удалось сделать скриншот")
                    busy = false
                    return@shoot
                }
                val t0 = System.currentTimeMillis()
                val w = bmp.width
                val h = bmp.height
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)

                val scaleX = w / viewW
                val scaleY = h / viewH
                val fallback = floatArrayOf(rect.left * scaleX, rect.top * scaleY, rect.right * scaleX, rect.bottom * scaleY)

                val analysis = try {
                    Vision.analyze(px, w, h, fallback, forced)
                } catch (e: Exception) {
                    saveDebug(bmp, "Ошибка анализа: ${e.message}")
                    bmp.recycle()
                    status("⚠️ Ошибка распознавания (см. last_log.txt)")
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
                            it.boardRect.set(analysis.left / scaleX, analysis.top / scaleY, analysis.right / scaleX, analysis.bottom / scaleY)
                            it.solvedCats = emptyList()
                            currentDisplayGridSize = analysis.n
                            it.invalidate()
                        }
                        statusText?.text = "⚠️ Не распознал поле (N=${analysis.n}). Попробуй выбрать N кнопкой"
                    }
                    busy = false
                    return@shoot
                }

                // координаты скриншота -> координаты экрана для жестов
                val k = resources.displayMetrics.widthPixels.toFloat() / w
                val cell = (analysis.right - analysis.left) / analysis.n
                val toTap = solution.filter { !analysis.existing.contains(it) }
                val points = toTap.map { (r, c) ->
                    Pair((analysis.left + (c + 0.5f) * cell) * k, (analysis.top + (r + 0.5f) * cell) * k)
                }

                mainHandler.post {
                    boardOverlay?.let {
                        it.boardRect.set(analysis.left / scaleX, analysis.top / scaleY, analysis.right / scaleX, analysis.bottom / scaleY)
                        it.solvedCats = solution
                        currentDisplayGridSize = analysis.n
                        it.invalidate()
                    }
                    statusText?.text = "Бот решил ${analysis.n}x${analysis.n} за $ms мс, ставлю ${points.size} котов"
                    tapChain(points, 0, 0)
                }
            }
        }, 90L)
    }

    /** Тапы по очереди: следующий — только после завершения предыдущего. */
    private fun tapChain(points: List<Pair<Float, Float>>, index: Int, retry: Int) {
        if (index >= points.size) {
            statusText?.text = "Готово ✅"
            busy = false
            return
        }
        val (x, y) = points[index]
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 35L))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                mainHandler.postDelayed({ tapChain(points, index + 1, 0) }, 30L)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                if (retry < 2) mainHandler.postDelayed({ tapChain(points, index, retry + 1) }, 80L)
                else mainHandler.postDelayed({ tapChain(points, index + 1, 0) }, 30L)
            }
        }, null)
        if (!accepted) {
            if (retry < 2) mainHandler.postDelayed({ tapChain(points, index, retry + 1) }, 100L)
            else mainHandler.postDelayed({ tapChain(points, index + 1, 0) }, 30L)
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

    // ---------- ИИ-режим ----------

    private fun captureAndRunAi() {
        if (busy) return
        val apiKey = EmbeddedAiBrain.getApiKey(this)
        if (apiKey.isBlank()) {
            statusText?.text = "⚠️ Введите ключ в приложении!"
            Toast.makeText(this, "Укажите API ключ в главном меню приложения", Toast.LENGTH_LONG).show()
            return
        }
        busy = true
        statusText?.text = "🧠 ИИ думает..."
        setUiVisible(false)
        mainHandler.postDelayed({
            shoot { bmp ->
                mainHandler.post { setUiVisible(true) }
                if (bmp == null) {
                    status("⚠️ Не удалось сделать скриншот")
                    busy = false
                    return@shoot
                }
                val actions = EmbeddedAiBrain.analyzeAndGetAction(this@SolverAccessibilityService, bmp)
                bmp.recycle()
                if (actions.isEmpty()) {
                    status("ИИ не нашел действий")
                    busy = false
                    return@shoot
                }
                val screenW = resources.displayMetrics.widthPixels.toFloat()
                val screenH = resources.displayMetrics.heightPixels.toFloat()
                val points = actions.map { Pair(it.x * screenW, it.y * screenH) }
                mainHandler.post {
                    statusText?.text = "🧠 ИИ сделал ход!"
                    tapChain(points, 0, 0)
                }
            }
        }, 90L)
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
            color = Color.argb(220, 34, 197, 94)
            style = Paint.Style.STROKE
            strokeWidth = 5f
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(130, 34, 197, 94)
            style = Paint.Style.STROKE
            strokeWidth = 2f
        }
        private val catTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textAlign = Paint.Align.CENTER
            textSize = 44f
        }
        private val markerBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(180, 22, 163, 74)
            style = Paint.Style.FILL
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (isStealthMode) return
            canvas.drawRect(boardRect, borderPaint)
            val n = currentDisplayGridSize.coerceIn(Vision.MIN_N, Vision.MAX_N)
            val cellW = boardRect.width() / n.toFloat()
            val cellH = boardRect.height() / n.toFloat()

            for (i in 1 until n) {
                val x = boardRect.left + i * cellW
                val y = boardRect.top + i * cellH
                canvas.drawLine(x, boardRect.top, x, boardRect.bottom, gridPaint)
                canvas.drawLine(boardRect.left, y, boardRect.right, y, gridPaint)
            }

            catTextPaint.textSize = (cellW * 0.52f).coerceIn(16f, 60f)
            for ((r, c) in solvedCats) {
                val cx = boardRect.left + (c + 0.5f) * cellW
                val cy = boardRect.top + (r + 0.5f) * cellH
                canvas.drawCircle(cx, cy, cellW * 0.30f, markerBgPaint)
                canvas.drawText("🐱", cx, cy + catTextPaint.textSize * 0.35f, catTextPaint)
            }
        }
    }
}
