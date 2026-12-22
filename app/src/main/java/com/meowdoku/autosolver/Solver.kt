package com.meowdoku.autosolver

import kotlin.math.abs

/** Результат решения: расстановка котов и флаг «уже стоящие коты не учтены». */
class SolveResult(val cats: List<Pair<Int, Int>>, val ignoredExisting: Boolean)

/**
 * Решатель Meowdoku: по одному коту в каждой строке, столбце и области,
 * коты не касаются друг друга (в том числе по диагонали).
 * MRV (берём область с наименьшим числом вариантов) + проверка строк/столбцов.
 */
object MeowSolver {

    fun solve(grid: Array<IntArray>, existing: List<Pair<Int, Int>>): SolveResult? {
        val a = attempt(grid, existing)
        if (a != null) return SolveResult(a, false)
        if (existing.isNotEmpty()) {
            val b = attempt(grid, emptyList())
            if (b != null) return SolveResult(b, true)
        }
        return null
    }

    private fun attempt(grid: Array<IntArray>, pre: List<Pair<Int, Int>>): List<Pair<Int, Int>>? {
        val n = grid.size
        val cells = Array(n) { ArrayList<Int>() }
        for (r in 0 until n) for (c in 0 until n) {
            val g = grid[r][c]
            if (g < 0 || g >= n) return null
            cells[g].add(r * n + c)
        }
        if (cells.any { it.isEmpty() }) return null

        val rowUsed = BooleanArray(n)
        val colUsed = BooleanArray(n)
        val regUsed = BooleanArray(n)
        val blocked = IntArray(n * n)
        val placed = ArrayList<Int>()

        fun avail(r: Int, c: Int) = !rowUsed[r] && !colUsed[c] && blocked[r * n + c] == 0

        fun place(r: Int, c: Int) {
            rowUsed[r] = true; colUsed[c] = true; regUsed[grid[r][c]] = true
            for (dr in -1..1) for (dc in -1..1) {
                val rr = r + dr; val cc = c + dc
                if (rr in 0 until n && cc in 0 until n) blocked[rr * n + cc]++
            }
            placed.add(r * n + c)
        }

        fun unplace(r: Int, c: Int) {
            rowUsed[r] = false; colUsed[c] = false; regUsed[grid[r][c]] = false
            for (dr in -1..1) for (dc in -1..1) {
                val rr = r + dr; val cc = c + dc
                if (rr in 0 until n && cc in 0 until n) blocked[rr * n + cc]--
            }
            placed.removeAt(placed.size - 1)
        }

        for ((r, c) in pre) {
            if (r !in 0 until n || c !in 0 until n) return null
            if (!avail(r, c) || regUsed[grid[r][c]]) return null
            place(r, c)
        }

        var nodes = 0
        fun dfs(): Boolean {
            if (placed.size == n) return true
            if (++nodes > 3_000_000) return false
            var best = -1
            var bestCnt = Int.MAX_VALUE
            for (g in 0 until n) {
                if (regUsed[g]) continue
                var cnt = 0
                for (id in cells[g]) if (avail(id / n, id % n)) cnt++
                if (cnt == 0) return false
                if (cnt < bestCnt) { bestCnt = cnt; best = g }
            }
            // в каждой свободной строке и столбце должна остаться хотя бы одна клетка
            for (r in 0 until n) {
                if (rowUsed[r]) continue
                var ok = false
                for (c in 0 until n) if (avail(r, c) && !regUsed[grid[r][c]]) { ok = true; break }
                if (!ok) return false
            }
            for (c in 0 until n) {
                if (colUsed[c]) continue
                var ok = false
                for (r in 0 until n) if (avail(r, c) && !regUsed[grid[r][c]]) { ok = true; break }
                if (!ok) return false
            }
            for (id in cells[best]) {
                val r = id / n; val c = id % n
                if (!avail(r, c)) continue
                place(r, c)
                if (dfs()) return true
                unplace(r, c)
            }
            return false
        }

        if (!dfs()) return null
        return placed.map { it / n to it % n }
    }

    /** Проверка готового решения (для тестов). */
    fun valid(grid: Array<IntArray>, cats: List<Pair<Int, Int>>): Boolean {
        val n = grid.size
        if (cats.size != n) return false
        if (cats.map { it.first }.toSet().size != n) return false
        if (cats.map { it.second }.toSet().size != n) return false
        if (cats.map { grid[it.first][it.second] }.toSet().size != n) return false
        for (i in cats.indices) for (j in i + 1 until cats.size) {
            if (abs(cats[i].first - cats[j].first) <= 1 && abs(cats[i].second - cats[j].second) <= 1) return false
        }
        return true
    }
}
