package com.example.dupemusic

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

private fun corr(a: FloatArray, b: FloatArray): Double {
    var s = 0.0
    for (i in a.indices) s += a[i] * b[i]
    return s / a.size
}

private fun colorDist(a: Analysis, b: Analysis): Double {
    val dr = a.avgR - b.avgR
    val dg = a.avgG - b.avgG
    val db = a.avgB - b.avgB
    return sqrt(dr * dr + dg * dg + db * db)
}

private fun sharpV(s: Scored): Double =
    if (s.a.faces > 0 && s.a.faceSharp > 0.0) 0.5 * s.a.sharpness + 0.5 * s.a.faceSharp
    else s.a.sharpness

private fun faceQ(s: Scored): Double = 0.7 * s.a.eyesOpen + 0.3 * max(s.a.smile, 0.0)

private class Edge(val i: Int, val j: Int, val c: Double)

fun groupSimilar(items: List<Scored>): List<PhotoGroup> {
    val list = items.sortedBy { it.photo.takenMs }
    val n = list.size
    val edges = ArrayList<Edge>()
    for (i in 0 until n) {
        val a = list[i]
        for (j in i + 1 until n) {
            val b = list[j]
            val d = java.lang.Long.bitCount(a.a.hash xor b.a.hash)
            if (d > 14) continue
            if (abs(a.a.aspect - b.a.aspect) > 0.12) continue
            if (colorDist(a.a, b.a) > 45.0) continue
            val inTime = a.photo.takenMs > 0 &&
                abs(b.photo.takenMs - a.photo.takenMs) <= 300_000L
            val c = corr(a.a.thumb, b.a.thumb)
            val ok = if (inTime) c >= 0.82 else (d <= 6 && c >= 0.95)
            if (ok) edges.add(Edge(i, j, c))
        }
    }
    edges.sortByDescending { it.c }

    val cl = IntArray(n) { it }
    val members = HashMap<Int, MutableList<Int>>()
    for (i in 0 until n) members[i] = mutableListOf(i)
    for (e in edges) {
        val ca = cl[e.i]
        val cb = cl[e.j]
        if (ca == cb) continue
        val ma = members[ca] ?: continue
        val mb = members[cb] ?: continue
        if (ma.size + mb.size > 12) continue
        var ok = true
        loop@ for (x in ma) {
            for (y in mb) {
                if (corr(list[x].a.thumb, list[y].a.thumb) < 0.65) {
                    ok = false
                    break@loop
                }
            }
        }
        if (!ok) continue
        for (y in mb) cl[y] = ca
        ma.addAll(mb)
        members.remove(cb)
    }
    return members.values
        .filter { it.size >= 2 }
        .map { idx -> rankGroup(idx.map { list[it] }) }
        .sortedBy { it.items[0].photo.takenMs }
}

private fun rankGroup(m: List<Scored>): PhotoGroup {
    val anyFaces = m.any { it.a.faces > 0 }
    val maxSharp = max(m.maxOf { sharpV(it) }, 1.0)
    val maxPx = max(m.maxOf { it.photo.width.toDouble() * it.photo.height }, 1.0)
    val maxSize = max(m.maxOf { it.photo.size.toDouble() }, 1.0)

    fun rank(s: Scored): Double {
        val sh = sharpV(s) / maxSharp
        val ex = s.a.exposure
        val rs = s.photo.width.toDouble() * s.photo.height / maxPx
        val sz = s.photo.size.toDouble() / maxSize
        var v = if (anyFaces) {
            0.40 * sh + 0.30 * faceQ(s) + 0.15 * ex + 0.10 * rs + 0.05 * sz
        } else {
            0.60 * sh + 0.25 * ex + 0.10 * rs + 0.05 * sz
        }
        if (s.a.closedFaces > 0) v *= 0.7
        return v
    }

    val sorted = m.sortedByDescending { rank(it) }
    val best = sorted[0]
    val second = sorted[1]
    val reason = when {
        best.a.closedFaces == 0 && sorted.drop(1).any { it.a.closedFaces > 0 } -> "eyes open"
        sharpV(best) >= 1.15 * sharpV(second) -> "sharper"
        best.a.smile >= 0.0 && best.a.smile >= second.a.smile + 0.15 -> "better smile"
        best.a.exposure >= second.a.exposure + 0.10 -> "better exposure"
        else -> "best overall"
    }
    return PhotoGroup(sorted, reason)
}

// end of Grouping.kt
