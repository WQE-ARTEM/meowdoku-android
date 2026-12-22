package com.meowdoku.autosolver

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Результат анализа скриншота. Координаты поля — в пикселях скриншота. */
class Analysis(
    val left: Float, val top: Float, val right: Float, val bottom: Float,
    val n: Int,
    val regions: Array<IntArray>,
    val existing: List<Pair<Int, Int>>,
    val solution: List<Pair<Int, Int>>?,
    val ignoredExisting: Boolean,
    val log: String
)

/**
 * Распознавание поля Meowdoku по скриншоту (без Android-классов, чтобы можно было тестировать на JVM).
 *
 * 1. Фон = самый частый цвет у левого края. «Плитка» = всё, что заметно отличается от фона.
 * 2. Поле = самая квадратная область из плиток.
 * 3. Размер N определяем по периодичности границ клеток (профиль перепадов цвета по X и Y):
 *    для верного N границы ложатся на пики, а середины клеток — во впадины.
 * 4. Каждый кандидат N проверяем по цветам: областей должно быть ровно N, и решатель обязан найти решение.
 */
object Vision {

    private fun red(p: Int) = (p shr 16) and 255
    private fun grn(p: Int) = (p shr 8) and 255
    private fun blu(p: Int) = p and 255
    private fun dist(a: Int, b: Int) = abs(red(a) - red(b)) + abs(grn(a) - grn(b)) + abs(blu(a) - blu(b))
    private fun lum(p: Int) = (red(p) + grn(p) + blu(p)) / 3

    const val MIN_N = 4
    const val MAX_N = 16

    fun analyze(px: IntArray, w: Int, h: Int, fallback: FloatArray?, forcedN: Int = 0): Analysis {
        val sb = StringBuilder()
        val bg = estimateBg(px, w, h)
        val lightBg = lum(bg) > 150
        sb.append("bg=#%06X light=%b size=%dx%d\n".format(bg and 0xFFFFFF, lightBg, w, h))

        // главный способ: ищем сами квадратные клетки и по ним восстанавливаем сетку
        val lat = findLattice(px, w, h)
        if (lat != null && (forcedN !in MIN_N..MAX_N || forcedN == lat.n)) {
            val n = lat.n
            val side = lat.side
            sb.append("по клеткам: N=$n, %.0f,%.0f сторона %.0f\n".format(lat.left, lat.top, side))
            val res = tryN(px, w, h, lat.left, lat.top, side, n, bg, lightBg, sb, false)
            if (res != null) {
                return Analysis(lat.left, lat.top, lat.left + side, lat.top + side, n, res.first, res.second,
                    res.third.cats, res.third.ignoredExisting, sb.toString())
            }
            val grid = forceRegions(px, w, h, lat.left, lat.top, side, n, bg, lightBg, sb)
            val existing = detectExisting(px, w, h, lat.left, lat.top, side, n, lightBg, grid)
            val sol = if (grid != null) MeowSolver.solve(grid, existing) else null
            return Analysis(lat.left, lat.top, lat.left + side, lat.top + side, n, grid ?: Array(n) { IntArray(n) },
                existing, sol?.cats, sol?.ignoredExisting ?: false, sb.toString())
        }

        val cands = findBoards(px, w, h, bg)
        val boxes: List<FloatArray> = if (cands.isNotEmpty()) cands
        else listOf(fallback ?: floatArrayOf(w * 0.04f, h * 0.30f, w * 0.96f, h * 0.30f + w * 0.92f))
        sb.append("кандидатов поля: ${cands.size}${if (cands.isEmpty()) " (берём запасное)" else ""}\n")

        // все окна по убыванию лучшей оценки сетки; каждое проверяем полным разбором
        val geos = boxes.map { makeGeo(px, w, h, trimFrame(px, w, h, it)) }
            .map { g -> val sc = scoresFor(g); Triple(g, sc, if (forcedN in MIN_N..MAX_N) sc.getValue(forcedN) else sc.values.max()) }
            .sortedByDescending { it.third }

        for (strict in booleanArrayOf(true, false)) {
            if (!strict) sb.append("— строгая проверка не прошла, ослабляем —\n")
            for ((gi, tr) in geos.withIndex()) {
                val geo = tr.first; val scores = tr.second
                val left = geo.left; val top = geo.top; val side = geo.side
                if (strict) sb.append("окно ${gi + 1}: %.0f,%.0f сторона %.0f оценка %.2f\n".format(left, top, side, tr.third))
                val sizes: List<Int> =
                    if (forcedN in MIN_N..MAX_N) listOf(forcedN)
                    else scores.entries.sortedByDescending { it.value }.map { it.key }
                if (strict && gi == 0) sb.append("  оценки N: " + sizes.take(5).joinToString { "$it=%.2f".format(scores[it]) } + "\n")
                for (n in sizes) {
                    val res = tryN(px, w, h, left, top, side, n, bg, lightBg, sb, strict)
                    if (res != null) {
                        return Analysis(left, top, left + side, top + side, n, res.first, res.second, res.third.cats,
                            res.third.ignoredExisting, sb.toString())
                    }
                }
            }
        }

        // запасной вариант: лучшее окно и лучший N, слабо различимые области склеиваем принудительно
        val geo = geos[0].first; val scores = geos[0].second
        val left = geo.left; val top = geo.top; val side = geo.side
        val n0 = if (forcedN in MIN_N..MAX_N) forcedN else scores.entries.maxByOrNull { it.value }!!.key
        val grid = forceRegions(px, w, h, left, top, side, n0, bg, lightBg, sb)
        val existing = detectExisting(px, w, h, left, top, side, n0, lightBg, grid)
        val sol = if (grid != null) MeowSolver.solve(grid, existing) else null
        sb.append(if (sol != null) "решено запасным путём\n" else "решения нет\n")
        return Analysis(left, top, left + side, top + side, n0, grid ?: Array(n0) { IntArray(n0) },
            existing, sol?.cats, sol?.ignoredExisting ?: false, sb.toString())
    }

    private class Geo(val left: Float, val top: Float, val side: Float,
                      val px0: Int, val py0: Int, val profX: FloatArray, val profY: FloatArray)

    private fun makeGeo(px: IntArray, w: Int, h: Int, box: FloatArray): Geo {
        val side = ((box[2] - box[0]) + (box[3] - box[1])) / 2f
        val left = (box[0] + box[2]) / 2f - side / 2f
        val top = (box[1] + box[3]) / 2f - side / 2f
        val pad = (side * 0.04f).toInt() + 2
        val band = (side * 0.06f).toInt()
        val px0 = max(1, floor(left).toInt() - pad)
        val px1 = min(w - 2, ceil(left + side).toInt() + pad)
        val py0 = max(1, floor(top).toInt() - pad)
        val py1 = min(h - 2, ceil(top + side).toInt() + pad)
        val profX = profileX(px, w, px0, max(px0, px1), (top + band).toInt().coerceIn(1, h - 2), (top + side - band).toInt().coerceIn(1, h - 2))
        val profY = profileY(px, w, py0, max(py0, py1), (left + band).toInt().coerceIn(1, w - 2), (left + side - band).toInt().coerceIn(1, w - 2))
        return Geo(left, top, side, px0, py0, profX, profY)
    }

    private fun scoresFor(g: Geo): Map<Int, Float> {
        val m = HashMap<Int, Float>()
        for (n in MIN_N..MAX_N) {
            m[n] = (scoreN(g.profX, g.px0, g.left, g.side, n) + scoreN(g.profY, g.py0, g.top, g.side, n)) / 2f
        }
        return m
    }

    // ---------- поиск по клеткам ----------

    private class Lattice(val left: Float, val top: Float, val side: Float, val n: Int, val count: Int)
    private class Blob(val cx: Float, val cy: Float, val size: Float)
    private class Axis(val n: Int, val start: Float, val pitch: Float)

    private fun median(v: List<Float>): Float = v.sorted()[v.size / 2]

    private fun findLattice(px: IntArray, w: Int, h: Int): Lattice? {
        val sw = w / 2
        val sh = h / 2
        val small = IntArray(sw * sh) { px[(it / sw) * 2 * w + (it % sw) * 2] }
        // разные пороги «однородности»: берём тот, при котором нашлось больше клеток
        return intArrayOf(18, 30, 44).toList()
            .mapNotNull { latticeOf(squareBlobs(small, sw, sh, it)) }
            .maxByOrNull { it.count }
    }

    /** Однотонные квадратные пятна подходящего размера (координаты — в пикселях снимка). */
    private fun squareBlobs(a: IntArray, w: Int, h: Int, thr: Int): List<Blob> {
        val seen = BooleanArray(w * h)
        val stack = IntArray(w * h)
        val out = ArrayList<Blob>()
        for (s in 0 until w * h) {
            if (seen[s]) continue
            seen[s] = true
            var top = 0
            stack[top++] = s
            var count = 0
            var x0 = s % w; var x1 = x0; var y0 = s / w; var y1 = y0
            while (top > 0) {
                val i = stack[--top]
                val x = i % w; val y = i / w
                val p = a[i]
                count++
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y)
                fun visit(j: Int) {
                    if (!seen[j] && dist(p, a[j]) <= thr) { seen[j] = true; stack[top++] = j }
                }
                if (x > 0) visit(i - 1)
                if (x < w - 1) visit(i + 1)
                if (y > 0) visit(i - w)
                if (y < h - 1) visit(i + w)
            }
            val bw = x1 - x0 + 1
            val bh = y1 - y0 + 1
            if (bw >= w * 0.035f && bw <= w * 0.25f && abs(bw - bh) <= 0.15f * max(bw, bh) && count >= 0.7f * bw * bh) {
                out.add(Blob((x0 + x1 + 1).toFloat(), (y0 + y1 + 1).toFloat(), (bw + bh).toFloat()))
            }
        }
        return out
    }

    /** Ровный ряд центров: сколько клеток, где начинается и с каким шагом. */
    private fun axisOf(values: List<Float>, size: Float): Axis? {
        val sorted = values.sorted()
        val groups = ArrayList<ArrayList<Float>>()
        for (v in sorted) {
            if (groups.isEmpty() || v - groups.last().last() >= size * 0.4f) groups.add(arrayListOf(v))
            else groups.last().add(v)
        }
        if (groups.size < 3) return null
        val c = groups.map { median(it) }
        val d = c.zipWithNext { p, q -> q - p }
        val base = d.minOf { it }
        var pitch = median(d.map { it / Math.round(it / base) })
        val idx = c.map { Math.round((it - c[0]) / pitch) }
        val mi = idx.sum().toFloat() / idx.size
        val mc = c.sum() / c.size
        var num = 0f; var den = 0f
        for (i in c.indices) { num += (idx[i] - mi) * (c[i] - mc); den += (idx[i] - mi) * (idx[i] - mi) }
        pitch = num / den
        val zero = mc - mi * pitch
        for (i in c.indices) if (abs(c[i] - zero - idx[i] * pitch) > pitch * 0.15f) return null
        if (pitch < size || pitch > size * 1.6f) return null
        return Axis(idx.last() + 1, zero - pitch / 2f, pitch)
    }

    private fun latticeOf(blobs: List<Blob>): Lattice? {
        var best: List<Blob> = emptyList()
        for (b in blobs) {
            val group = blobs.filter { abs(it.size - b.size) <= b.size * 0.08f }
            if (group.size > best.size) best = group
        }
        if (best.size < MIN_N) return null
        val size = median(best.map { it.size })
        val x = axisOf(best.map { it.cx }, size) ?: return null
        val y = axisOf(best.map { it.cy }, size) ?: return null
        if (x.n != y.n || x.n !in MIN_N..MAX_N || best.size < x.n) return null
        if (abs(x.pitch - y.pitch) > x.pitch * 0.04f) return null
        val side = (x.pitch + y.pitch) * x.n / 2f
        return Lattice(x.start, y.start, side, x.n, best.size)
    }

    // ---------- фон и поле ----------

    fun estimateBg(px: IntArray, w: Int, h: Int): Int {
        val hist = HashMap<Int, IntArray>()
        val ya = (h * 0.20).toInt(); val yb = (h * 0.85).toInt()
        val strips = intArrayOf(2, max(3, (w * 0.012).toInt()), w - 3, w - max(4, (w * 0.012).toInt()))
        var y = ya
        while (y < yb) {
            for (x in strips) {
                val p = px[y * w + x]
                val k = ((red(p) shr 3) shl 10) or ((grn(p) shr 3) shl 5) or (blu(p) shr 3)
                val e = hist.getOrPut(k) { IntArray(4) }
                e[0]++; e[1] += red(p); e[2] += grn(p); e[3] += blu(p)
            }
            y += 5
        }
        val top = hist.values.maxByOrNull { it[0] }!!
        return (0xFF shl 24) or ((top[1] / top[0]) shl 16) or ((top[2] / top[0]) shl 8) or (top[3] / top[0])
    }

    private fun runs(frac: FloatArray, from: Int, to: Int, thr: Float, mergeGap: Int): List<IntArray> {
        val out = ArrayList<IntArray>()
        var s = -1
        var last = -1
        for (i in from until to) {
            if (frac[i] >= thr) {
                if (s < 0) s = i
                last = i
            } else if (s >= 0 && i - last > mergeGap) {
                out.add(intArrayOf(s, last)); s = -1
            }
        }
        if (s >= 0) out.add(intArrayOf(s, last))
        return out
    }

    /**
     * Кандидаты на «поле»: [left, top, right, bottom]. Обычно один — самая квадратная область из плиток.
     * Если плитки слиты с соседним баннером в одну высокую область, добавляем несколько вариантов окна —
     * лучший выберем по периодичности сетки.
     */
    private fun findBoards(px: IntArray, w: Int, h: Int, bg: Int): List<FloatArray> {
        val tileThr = 30
        val y0 = (h * 0.10).toInt(); val y1 = (h * 0.92).toInt()
        val x0 = (w * 0.01).toInt(); val x1 = (w * 0.99).toInt()
        val mergeGap = max(4, (w * 0.03).toInt())

        val rowFrac = FloatArray(h)
        for (y in y0 until y1) {
            var cnt = 0; var tot = 0
            var x = x0
            while (x < x1) { tot++; if (dist(px[y * w + x], bg) > tileThr) cnt++; x += 3 }
            rowFrac[y] = cnt.toFloat() / tot
        }
        val vRuns = runs(rowFrac, y0, y1, 0.35f, mergeGap).filter { it[1] - it[0] > w * 0.35f }

        val good = ArrayList<FloatArray>()
        val extra = ArrayList<FloatArray>()
        for (vr in vRuns) {
            val ta = vr[0]; val tb = vr[1]
            val colFrac = FloatArray(w)
            for (x in x0 until x1) {
                var cnt = 0; var tot = 0
                var y = ta
                while (y <= tb) { tot++; if (dist(px[y * w + x], bg) > tileThr) cnt++; y += 2 }
                colFrac[x] = cnt.toFloat() / tot
            }
            val hRuns = runs(colFrac, x0, x1, 0.35f, mergeGap).filter { it[1] - it[0] > w * 0.35f }
            val hr = hRuns.maxByOrNull { it[1] - it[0] } ?: continue
            val bw = (hr[1] - hr[0] + 1).toFloat()
            val bh = (tb - ta + 1).toFloat()
            val l = hr[0].toFloat(); val r = (hr[1] + 1).toFloat()
            if (abs(bw - bh) / w <= 0.01f) {
                good.add(floatArrayOf(l, ta.toFloat(), r, (tb + 1).toFloat()))
            } else if (bh > bw) {
                // высокая область (поле слито с баннером): ищем просвет, после которого остаётся ровный квадрат
                val exact = ArrayList<FloatArray>()
                val approx = ArrayList<FloatArray>()
                var gs = -1
                for (y in ta..tb + 1) {
                    val inGap = y <= tb && rowFrac[y] < 0.35f
                    if (inGap && gs < 0) gs = y
                    if (!inGap && gs >= 0) {
                        val upH = (gs - ta).toFloat(); val dnH = (tb + 1 - y).toFloat()
                        val up = floatArrayOf(l, ta.toFloat(), r, gs.toFloat())
                        val dn = floatArrayOf(l, y.toFloat(), r, (tb + 1).toFloat())
                        val eu = abs(upH - bw) / w; val ed = abs(dnH - bw) / w
                        if (eu <= 0.01f) exact.add(up) else if (eu <= 0.12f) approx.add(up)
                        if (ed <= 0.01f) exact.add(dn) else if (ed <= 0.12f) approx.add(dn)
                        gs = -1
                    }
                }
                if (exact.isNotEmpty()) {
                    good.addAll(exact)
                } else {
                    extra.addAll(approx)
                    extra.add(floatArrayOf(l, ta.toFloat(), r, ta + bw))
                    extra.add(floatArrayOf(l, tb + 1 - bw, r, (tb + 1).toFloat()))
                    if (abs(bw - bh) / w <= 0.12f) extra.add(floatArrayOf(l, ta.toFloat(), r, (tb + 1).toFloat()))
                }
            } else if (bw - bh < w * 0.3f) {
                extra.add(floatArrayOf(l, ta.toFloat(), l + bh, (tb + 1).toFloat()))
            }
        }
        return good + extra
    }

    /**
     * Обрезает рамку игрового поля: берём цвет подложки чуть внутри края найденной области
     * и ищем, где внутри неё реально начинаются и кончаются клетки.
     * Если рамки нет, возвращает исходную область.
     */
    private fun trimFrame(px: IntArray, w: Int, h: Int, box: FloatArray): FloatArray {
        val l = box[0].toInt().coerceIn(0, w - 1)
        val t = box[1].toInt().coerceIn(0, h - 1)
        val bw = min((box[2] - box[0]).toInt(), w - l)
        val bh = min((box[3] - box[1]).toInt(), h - t)
        val s = min(bw, bh)
        if (s < 100) return box

        val hist = HashMap<Int, Int>()
        for (q in floatArrayOf(0.030f, 0.035f)) {
            val o = (s * q).toInt()
            var i = s / 10
            while (i < s * 9 / 10) {
                for (p in intArrayOf(
                    px[(t + i) * w + l + o], px[(t + i) * w + l + bw - 1 - o],
                    px[(t + o) * w + l + i], px[(t + bh - 1 - o) * w + l + i]
                )) {
                    val key = p and 0xF8F8F8
                    hist[key] = (hist[key] ?: 0) + 1
                }
                i += 3
            }
        }
        val panel = (hist.maxByOrNull { it.value }?.key ?: return box) or 0x040404

        // [начало, конец) области клеток по одной оси
        fun extent(vertical: Boolean): IntArray? {
            val from = if (vertical) t else l
            val len = if (vertical) bh else bw
            val cross = if (vertical) l else t
            val crossLen = if (vertical) bw else bh
            var start = -1
            var first = -1
            var last = -1
            for (a in from..from + len) {
                var on = false
                if (a < from + len) {
                    var cnt = 0; var tot = 0
                    var b = cross + crossLen / 10
                    while (b < cross + crossLen * 9 / 10) {
                        val p = if (vertical) px[a * w + b] else px[b * w + a]
                        tot++; if (dist(p, panel) > 40) cnt++
                        b += 3
                    }
                    on = cnt * 2 > tot
                }
                if (on && start < 0) start = a
                if (!on && start >= 0) {
                    if (a - start > s * 0.04f) { if (first < 0) first = start; last = a }
                    start = -1
                }
            }
            return if (first < 0) null else intArrayOf(first, last)
        }

        val x = extent(false) ?: return box
        val y = extent(true) ?: return box
        val nw = x[1] - x[0]
        val nh = y[1] - y[0]
        if (abs(nw - nh) > s * 0.02f || nw < s * 0.82f) return box
        return floatArrayOf(x[0].toFloat(), y[0].toFloat(), x[1].toFloat(), y[1].toFloat())
    }

    // ---------- размер N по периодичности границ ----------

    private fun profileX(px: IntArray, w: Int, xa: Int, xb: Int, ya: Int, yb: Int): FloatArray {
        val e = FloatArray(xb - xa + 1)
        for (x in xa..xb) {
            var sum = 0f
            var y = ya
            while (y <= yb) { sum += min(dist(px[y * w + x], px[y * w + x - 1]), 150); y += 2 }
            e[x - xa] = sum
        }
        return smooth(e)
    }

    private fun profileY(px: IntArray, w: Int, ya: Int, yb: Int, xa: Int, xb: Int): FloatArray {
        val e = FloatArray(yb - ya + 1)
        for (y in ya..yb) {
            var sum = 0f
            var x = xa
            while (x <= xb) { sum += min(dist(px[y * w + x], px[(y - 1) * w + x]), 150); x += 2 }
            e[y - ya] = sum
        }
        return smooth(e)
    }

    private fun smooth(e: FloatArray): FloatArray {
        val s = FloatArray(e.size)
        for (i in e.indices) s[i] = (e.getOrElse(i - 1) { 0f } + e[i] + e.getOrElse(i + 1) { 0f })
        return s
    }

    private fun maxIn(prof: FloatArray, origin: Int, a: Float, b: Float): Float {
        val i0 = max(0, floor(a).toInt() - origin)
        val i1 = min(prof.size - 1, ceil(b).toInt() - origin)
        var m = 0f
        for (i in i0..i1) if (prof[i] > m) m = prof[i]
        return m
    }

    private fun scoreN(prof: FloatArray, origin: Int, start: Float, side: Float, n: Int): Float {
        val cell = side / n
        val win = max(3f, cell * 0.20f)
        var bs = 0f; var ms = 0f
        for (i in 1 until n) { val x = start + i * cell; bs += maxIn(prof, origin, x - win, x + win) }
        for (i in 0 until n) { val x = start + (i + 0.5f) * cell; ms += maxIn(prof, origin, x - win, x + win) }
        val bm = bs / (n - 1); val mm = ms / n
        return (bm - mm) / (bm + mm + 1e-3f)
    }

    // ---------- цвета клеток и области ----------

    // точки замера цвета по кольцу внутри клетки: крестик и фигурка в центре их почти не закрывают
    private val OFFS: Array<FloatArray> = floatArrayOf(0.17f, 0.30f, 0.50f, 0.70f, 0.83f)
        .flatMap { q -> listOf(q to 0.17f, q to 0.83f, 0.17f to q, 0.83f to q) }
        .distinct()
        .map { floatArrayOf(it.first, it.second) }
        .toTypedArray()

    private fun catLike(p: Int) = red(p) < 85 && grn(p) < 75 && blu(p) < 75

    private var lastBad = 0

    private fun cellColors(px: IntArray, w: Int, h: Int, left: Float, top: Float, side: Float, n: Int, bg: Int, lightBg: Boolean): Array<IntArray> {
        val cell = side / n
        val out = Array(n) { IntArray(n) }
        var bad = 0
        val rs = IntArray(OFFS.size); val gs = IntArray(OFFS.size); val bs = IntArray(OFFS.size)
        for (r in 0 until n) for (c in 0 until n) {
            var k = 0
            for (o in OFFS) {
                val x = (left + (c + o[0]) * cell).toInt().coerceIn(0, w - 1)
                val y = (top + (r + o[1]) * cell).toInt().coerceIn(0, h - 1)
                val p = px[y * w + x]
                if (dist(p, bg) <= 24) continue
                if (catLike(p)) continue
                rs[k] = red(p); gs[k] = grn(p); bs[k] = blu(p); k++
            }
            if (k == 0) {
                val x = (left + (c + 0.5f) * cell).toInt().coerceIn(0, w - 1)
                val y = (top + (r + 0.5f) * cell).toInt().coerceIn(0, h - 1)
                out[r][c] = px[y * w + x]
            } else {
                rs.sort(0, k); gs.sort(0, k); bs.sort(0, k)
                if ((rs[k - 1] - rs[0]) + (gs[k - 1] - gs[0]) + (bs[k - 1] - bs[0]) > 60) bad++
                out[r][c] = (0xFF shl 24) or (rs[k / 2] shl 16) or (gs[k / 2] shl 8) or bs[k / 2]
            }
        }
        lastBad = bad
        return out
    }

    private class Dsu(n: Int) {
        val p = IntArray(n) { it }
        fun find(x: Int): Int { var a = x; while (p[a] != a) { p[a] = p[p[a]]; a = p[a] }; return a }
        fun union(a: Int, b: Int) { p[find(a)] = find(b) }
    }

    /** Склеиваем соседние клетки с похожим цветом. Возвращает (кол-во областей, метки). */
    private fun components(colors: Array<IntArray>, thr: Int): Pair<Int, Array<IntArray>> {
        val n = colors.size
        val d = Dsu(n * n)
        for (r in 0 until n) for (c in 0 until n) {
            if (c + 1 < n && dist(colors[r][c], colors[r][c + 1]) <= thr) d.union(r * n + c, r * n + c + 1)
            if (r + 1 < n && dist(colors[r][c], colors[r + 1][c]) <= thr) d.union(r * n + c, (r + 1) * n + c)
        }
        val ids = HashMap<Int, Int>()
        val grid = Array(n) { IntArray(n) }
        for (r in 0 until n) for (c in 0 until n) grid[r][c] = ids.getOrPut(d.find(r * n + c)) { ids.size }
        return ids.size to grid
    }

    private val THRESHOLDS = intArrayOf(2, 4, 6, 8, 10, 12, 14, 16, 20, 24, 28, 32, 40, 48, 60, 72)

    private fun tryN(
        px: IntArray, w: Int, h: Int, left: Float, top: Float, side: Float, n: Int,
        bg: Int, lightBg: Boolean, sb: StringBuilder, strict: Boolean
    ): Triple<Array<IntArray>, List<Pair<Int, Int>>, SolveResult>? {
        val colors = cellColors(px, w, h, left, top, side, n, bg, lightBg)
        if (strict && lastBad > max(1, n * n / 25)) { sb.append("N=$n: клетки неоднородны (${lastBad})\n"); return null }
        val valid = ArrayList<Int>()
        val counts = StringBuilder()
        for (t in THRESHOLDS) {
            val (k, _) = components(colors, t)
            if (counts.length < 90) counts.append("$t:$k ")
            if (k == n) valid.add(t)
        }
        if (valid.isEmpty()) { sb.append("N=$n: областей ≠ N ($counts)\n"); return null }
        val thr = valid[valid.size / 2]
        val grid = components(colors, thr).second
        val existing = detectExisting(px, w, h, left, top, side, n, lightBg, grid)
        val sol = MeowSolver.solve(grid, existing)
        if (sol == null) { sb.append("N=$n: области найдены (t=$thr), решения нет\n"); return null }
        sb.append("N=$n ок: t=$thr, готовых котов ${existing.size}${if (sol.ignoredExisting) " (не учтены)" else ""}\n")
        return Triple(grid, existing, sol)
    }

    /** Запасной путь: берём ближайший к N порог и склеиваем самые похожие области. */
    private fun forceRegions(
        px: IntArray, w: Int, h: Int, left: Float, top: Float, side: Float, n: Int,
        bg: Int, lightBg: Boolean, sb: StringBuilder
    ): Array<IntArray>? {
        val colors = cellColors(px, w, h, left, top, side, n, bg, lightBg)
        var bestT = THRESHOLDS[0]
        var bestK = Int.MAX_VALUE
        for (t in THRESHOLDS) {
            val k = components(colors, t).first
            if (k >= n && k < bestK) { bestK = k; bestT = t }
        }
        if (bestK == Int.MAX_VALUE) { sb.append("запасной путь: областей меньше N\n"); return null }
        val grid = components(colors, bestT).second
        var k = bestK
        while (k > n) {
            val sum = Array(k) { LongArray(4) }
            for (r in 0 until n) for (c in 0 until n) {
                val g = grid[r][c]; val p = colors[r][c]
                sum[g][0]++; sum[g][1] += red(p).toLong(); sum[g][2] += grn(p).toLong(); sum[g][3] += blu(p).toLong()
            }
            var ba = 0; var bb = 1; var bd = Long.MAX_VALUE
            for (a in 0 until k) for (b in a + 1 until k) {
                val d = abs(sum[a][1] / sum[a][0] - sum[b][1] / sum[b][0]) +
                    abs(sum[a][2] / sum[a][0] - sum[b][2] / sum[b][0]) +
                    abs(sum[a][3] / sum[a][0] - sum[b][3] / sum[b][0])
                if (d < bd) { bd = d; ba = a; bb = b }
            }
            for (r in 0 until n) for (c in 0 until n) {
                if (grid[r][c] == bb) grid[r][c] = ba
                if (grid[r][c] > bb) grid[r][c]--
            }
            k--
        }
        sb.append("запасной путь: t=$bestT, склеено до $n\n")
        return grid
    }

    // ---------- уже стоящие коты ----------

    private fun detectExisting(
        px: IntArray, w: Int, h: Int, left: Float, top: Float, side: Float, n: Int,
        lightBg: Boolean, grid: Array<IntArray>?
    ): List<Pair<Int, Int>> {
        val cats = ArrayList<Pair<Int, Int>>()
        val cell = side / n
        for (r in 0 until n) for (c in 0 until n) {
            val x1 = (left + (c + 0.25f) * cell).toInt().coerceIn(0, w - 1)
            val x2 = (left + (c + 0.75f) * cell).toInt().coerceIn(0, w - 1)
            val y1 = (top + (r + 0.22f) * cell).toInt().coerceIn(0, h - 1)
            val y2 = (top + (r + 0.78f) * cell).toInt().coerceIn(0, h - 1)
            var dark = 0; var total = 0
            var y = y1
            while (y <= y2) {
                var x = x1
                while (x <= x2) { total++; if (catLike(px[y * w + x])) dark++; x += 2 }
                y += 2
            }
            if (total > 0 && dark.toFloat() / total > 0.08f) cats.add(r to c)
        }
        return cats
    }
}
