package com.meowdoku.autosolver

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.LinearLayout
import android.widget.TextView

/** Общие цвета и мелкие помощники для оформления (всё рисуем кодом, без XML-макетов). */
object Ui {
    val BG = 0xFF0E0E16.toInt()
    val CARD = 0xFF171724.toInt()
    val CARD2 = 0xFF222236.toInt()
    val STROKE = 0xFF31314A.toInt()
    val TEXT = 0xFFF4F4FA.toInt()
    val MUTED = 0xFF9A9AB5.toInt()
    val VIOLET = 0xFF8B5CF6.toInt()
    val PINK = 0xFFEC4899.toInt()
    val GREEN = 0xFF22C55E.toInt()
    val RED = 0xFFEF4444.toInt()

    fun dp(ctx: Context, v: Float): Int = (v * ctx.resources.displayMetrics.density + 0.5f).toInt()
    fun dp(ctx: Context, v: Int): Int = dp(ctx, v.toFloat())

    fun round(ctx: Context, fill: Int, radiusDp: Float, strokeColor: Int = 0, strokeDp: Float = 0f): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(ctx, radiusDp).toFloat()
            setColor(fill)
            if (strokeDp > 0f) setStroke(dp(ctx, strokeDp), strokeColor)
        }

    fun gradient(ctx: Context, c1: Int, c2: Int, radiusDp: Float): GradientDrawable =
        GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT, intArrayOf(c1, c2)).apply {
            cornerRadius = dp(ctx, radiusDp).toFloat()
        }

    fun text(ctx: Context, s: String, sp: Float, color: Int, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            text = s
            textSize = sp
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    fun lp(w: Int, h: Int, weight: Float = 0f): LinearLayout.LayoutParams = LinearLayout.LayoutParams(w, h, weight)
}

/** Настройки, общие для приложения и плавающей панели. */
object Prefs {
    private const val FILE = "meowdoku_prefs"

    fun get(ctx: Context) = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun taps(ctx: Context): Int = get(ctx).getInt("taps", 1).coerceIn(1, 3)
    fun setTaps(ctx: Context, v: Int) = get(ctx).edit().putInt("taps", v.coerceIn(1, 3)).apply()

    fun grid(ctx: Context): Boolean = get(ctx).getBoolean("grid", true)
    fun setGrid(ctx: Context, v: Boolean) = get(ctx).edit().putBoolean("grid", v).apply()
}
