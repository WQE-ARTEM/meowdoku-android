package com.meowdoku.autosolver

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import java.io.File

class MainActivity : AppCompatActivity() {

    private var statusDot: View? = null
    private var statusLabel: TextView? = null
    private var statusHint: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Ui.BG
        window.navigationBarColor = Ui.BG

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@MainActivity, 18)
            setPadding(p, Ui.dp(this@MainActivity, 36), p, p)
        }

        root.addView(headerCard())
        root.addView(statusCard())
        root.addView(settingsCard())
        root.addView(howToCard())
        root.addView(diagnosticsCard())

        setContentView(ScrollView(this).apply {
            setBackgroundColor(Ui.BG)
            isFillViewport = true
            addView(root)
        })
    }

    override fun onResume() {
        super.onResume()
        val enabled = (Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .contains(packageName)
        (statusDot?.background as? GradientDrawable)?.setColor(if (enabled) Ui.GREEN else Ui.RED)
        statusLabel?.text = if (enabled) "Служба включена" else "Служба выключена"
        statusHint?.text = if (enabled) "Открой игру — поверх неё появится панель с кнопкой «Решить»."
        else "Включи «Meowdoku Экранный Решатель» в специальных возможностях."
    }

    // ---------- блоки ----------

    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = Ui.dp(this@MainActivity, 16)
        setPadding(p, p, p, p)
        background = Ui.round(this@MainActivity, Ui.CARD, 22f, Ui.STROKE, 1f)
        layoutParams = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = Ui.dp(this@MainActivity, 14)
        }
    }

    private fun title(s: String) = Ui.text(this, s, 16f, Ui.TEXT, true).apply {
        setPadding(0, 0, 0, Ui.dp(this@MainActivity, 10))
    }

    private fun headerCard(): View {
        val c = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = Ui.dp(this@MainActivity, 22)
            setPadding(p, p, p, p)
            background = Ui.gradient(this@MainActivity, Ui.VIOLET, Ui.PINK, 26f)
            layoutParams = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = Ui.dp(this@MainActivity, 14)
            }
        }
        c.addView(Ui.text(this, "🐱", 38f, Color.WHITE))
        c.addView(Ui.text(this, "Meowdoku AutoSolver", 25f, Color.WHITE, true))
        c.addView(Ui.text(this, "Находит поле, решает и расставляет котов за долю секунды", 13f, 0xCCFFFFFF.toInt()).apply {
            setPadding(0, Ui.dp(this@MainActivity, 4), 0, 0)
        })
        return c
    }

    private fun statusCard(): View {
        val c = card()
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Ui.RED) }
            layoutParams = Ui.lp(Ui.dp(this@MainActivity, 12), Ui.dp(this@MainActivity, 12)).apply {
                rightMargin = Ui.dp(this@MainActivity, 10)
            }
        }
        statusDot = dot
        statusLabel = Ui.text(this, "Служба выключена", 16f, Ui.TEXT, true)
        row.addView(dot)
        row.addView(statusLabel)
        c.addView(row)

        statusHint = Ui.text(this, "", 13f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(this@MainActivity, 6), 0, Ui.dp(this@MainActivity, 12))
        }
        c.addView(statusHint)

        c.addView(TextView(this).apply {
            text = "Открыть специальные возможности"
            textSize = 14f
            gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
            background = Ui.gradient(this@MainActivity, Ui.VIOLET, Ui.PINK, 14f)
            layoutParams = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, Ui.dp(this@MainActivity, 46))
            setOnClickListener {
                try { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) } catch (_: Exception) {}
            }
        })
        return c
    }

    private fun settingsCard(): View {
        val c = card()
        c.addView(title("⚙️ Настройки"))

        c.addView(Ui.text(this, "Тапов на одного кота", 14f, Ui.TEXT, true))
        c.addView(Ui.text(this, "В некоторых версиях игры первый тап ставит ✕, а кот появляется со второго. Выбери, сколько раз бот нажимает на клетку.", 12f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(this@MainActivity, 2), 0, Ui.dp(this@MainActivity, 10))
        })
        c.addView(segmented(listOf(1, 2, 3), Prefs.taps(this)) { Prefs.setTaps(this, it) })

        c.addView(View(this).apply {
            setBackgroundColor(Ui.STROKE)
            layoutParams = Ui.lp(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = Ui.dp(this@MainActivity, 16)
                bottomMargin = Ui.dp(this@MainActivity, 14)
            }
        })

        val gridRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(Ui.text(this, "Сетка поверх игры", 14f, Ui.TEXT, true))
        texts.addView(Ui.text(this, "Рамка и линии, по которым бот видит поле", 12f, Ui.MUTED))
        gridRow.addView(texts, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        gridRow.addView(Switch(this).apply {
            isChecked = Prefs.grid(this@MainActivity)
            setOnCheckedChangeListener { _, checked -> Prefs.setGrid(this@MainActivity, checked) }
        })
        c.addView(gridRow)

        c.addView(Ui.text(this, "Эти же настройки есть на плавающей панели в игре.", 11f, Ui.MUTED).apply {
            setPadding(0, Ui.dp(this@MainActivity, 14), 0, 0)
        })
        return c
    }

    private fun segmented(values: List<Int>, selected: Int, onPick: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = Ui.round(this@MainActivity, Ui.CARD2, 14f, Ui.STROKE, 1f)
            val pad = Ui.dp(this@MainActivity, 4)
            setPadding(pad, pad, pad, pad)
        }
        val items = ArrayList<Pair<Int, TextView>>()
        fun paint(sel: Int) {
            for ((v, tv) in items) {
                if (v == sel) {
                    tv.background = Ui.gradient(this, Ui.VIOLET, Ui.PINK, 11f)
                    tv.setTextColor(Color.WHITE)
                } else {
                    tv.background = null
                    tv.setTextColor(Ui.MUTED)
                }
            }
        }
        for (v in values) {
            val tv = TextView(this).apply {
                text = if (v == 1) "1 тап" else "$v тапа"
                textSize = 14f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = Ui.lp(0, Ui.dp(this@MainActivity, 40), 1f)
                setOnClickListener { paint(v); onPick(v) }
            }
            items.add(v to tv)
            box.addView(tv)
        }
        paint(selected)
        return box
    }

    private fun howToCard(): View {
        val c = card()
        c.addView(title("🚀 Как пользоваться"))
        val steps = listOf(
            "Включи службу (кнопка выше).",
            "Открой Meowdoku и нужный уровень.",
            "Нажми «⚡ Решить» на плавающей панели — бот сам найдёт поле и расставит котов.",
            "Не угадал размер? Нажми «N авто» и выбери вручную."
        )
        for ((i, s) in steps.withIndex()) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, Ui.dp(this@MainActivity, 4), 0, Ui.dp(this@MainActivity, 4))
            }
            row.addView(TextView(this).apply {
                text = "${i + 1}"
                textSize = 12f
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.WHITE)
                background = Ui.gradient(this@MainActivity, Ui.VIOLET, Ui.PINK, 10f)
                layoutParams = Ui.lp(Ui.dp(this@MainActivity, 22), Ui.dp(this@MainActivity, 22)).apply {
                    rightMargin = Ui.dp(this@MainActivity, 10)
                }
            })
            row.addView(Ui.text(this, s, 13f, Ui.TEXT), Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            c.addView(row)
        }
        return c
    }

    private fun diagnosticsCard(): View {
        val c = card()
        c.addView(title("🔎 Диагностика"))
        val dir = getExternalFilesDir(null)
        val crash = File(dir, "crash.txt")
        val log = File(dir, "last_log.txt")
        val body = buildString {
            if (crash.exists()) append("СБОЙ:\n").append(crash.readText().take(1500)).append("\n\n")
            if (log.exists()) append(log.readText().take(2500))
            else append("Пока пусто. Нажми «Решить» в игре — здесь появится разбор последнего поля.")
        }
        c.addView(Ui.text(this, body, 11f, Ui.MUTED).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        })
        return c
    }
}
