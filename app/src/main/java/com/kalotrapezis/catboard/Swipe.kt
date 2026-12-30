package com.kalotrapezis.catboard

import kotlin.math.hypot
import kotlin.math.ln

/** A point of the finger's path, or a key's centre, in key widths. */
class Pt(val x: Float, val y: Float)

/**
 * Swipe typing: the finger's path against the line through each word's keys, both cut into the same number of equal steps;
 * the mean distance between them, weighed with how common the word is.
 */
object Swipe {
    private const val STEPS = 40
    const val ROW = 1.38f      // a row's height on a common phone (54 dp over 39 dp keys), what this was tuned for
    const val REACH = 1.3f     // how far from a word's first and last key the finger may start and lift
    // tuned on simulated fingers, not on real ones
    private const val FREQ = 0.035f // a word e times as common may be this much (in key widths) further from the path
    private const val ENDS = 4      // the first and the last point count this many times more: the finger aims there

    /** [p] as [STEPS] points equally far apart along it: x, y, x, y… */
    fun even(p: List<Pt>): FloatArray {
        val out = FloatArray(STEPS * 2)
        val step = (1 until p.size).sumOf { hypot(p[it].x - p[it - 1].x, p[it].y - p[it - 1].y).toDouble() }.toFloat() / (STEPS - 1)
        var i = 1; var before = 0f // the length up to p[i - 1]
        for (n in 0 until STEPS) {
            val want = n * step
            while (i < p.size - 1 && before + dist(p[i - 1], p[i]) < want) { before += dist(p[i - 1], p[i]); i++ }
            val a = p[i - 1]; val b = p[i]
            val d = dist(a, b)
            val f = if (d == 0f) 0f else ((want - before) / d).coerceIn(0f, 1f)
            out[2 * n] = a.x + (b.x - a.x) * f; out[2 * n + 1] = a.y + (b.y - a.y) * f
        }
        return out
    }

    fun dist(a: Pt, b: Pt) = hypot(a.x - b.x, a.y - b.y)

    /** How badly a word of [count] uses, its keys at [line], fits the [path]: less is better. */
    fun misfit(path: FloatArray, line: List<Pt>, count: Long): Float {
        val w = even(line)
        fun off(n: Int) = hypot(path[2 * n] - w[2 * n], path[2 * n + 1] - w[2 * n + 1])
        var sum = ENDS * (off(0) + off(STEPS - 1))
        for (n in 0 until STEPS) sum += off(n)
        return sum / (STEPS + 2 * ENDS) - FREQ * ln(count + 1f)
    }
}
