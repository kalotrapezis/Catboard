package com.kalotrapezis.catboard

import java.text.Normalizer
import kotlin.math.abs

/**
 * Did the user put [right] in place of [wrong] because it was a mistake? One letter off, or two in a longer word (a swap
 * counts as one); a longer word that only goes on from it is the same word unfinished, a very different one a change of mind.
 */
internal fun isMistake(wrong: String, right: String): Boolean {
    val a = wrong.lowercase(); val b = right.lowercase()
    if (a == b || a.length < 2 || b.length < 2 || b.length > a.length && Lexicon.key(b).startsWith(Lexicon.key(a))) return false
    val d = Array(a.length + 1) { i -> IntArray(b.length + 1) { j -> if (i == 0) j else if (j == 0) i else 0 } }
    for (i in 1..a.length) for (j in 1..b.length) {
        d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
        if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
    }
    return d[a.length][b.length] <= if (minOf(a.length, b.length) >= 6) 2 else 1
}

/** The key a letter is typed with: "ώ" → 'ω'. */
internal fun baseLetter(c: Char): Char = Normalizer.normalize(c.lowercase(), Normalizer.Form.NFD)[0]

/**
 * Where this user's finger lands around each key, on average: only distances are kept, never what was typed. [form] tells one
 * keyboard size from another, as the hand holds them differently.
 */
class Touch(private val get: (String) -> String?, private val put: (Map<String, String>) -> Unit) {
    /** The mean distance of [key], pulled towards nothing while there are few taps, and never so far that a key is hard to hit. */
    fun off(form: String, key: Char): Float = read(form, key).let { (n, mean) -> (mean * n / (n + CALM)).coerceIn(-MOST, MOST) }

    /** Taps on letters: how far each landed from the middle of the letter that was meant. [ALL] keeps the height, for every key. */
    fun learn(form: String, taps: List<Triple<Char, Float, Float>>) {
        val sums = HashMap<Char, Pair<Int, Float>>()
        fun add(key: Char, d: Float) {
            val (n, mean) = sums.getOrPut(key) { read(form, key) }
            val m = minOf(n + 1, 200) // the last few hundred taps count: a new way of holding the phone is learnt too
            sums[key] = m to mean + (d - mean) / m
        }
        for ((key, dx, dy) in taps) if (abs(dx) < FAR && abs(dy) < FAR) { add(key, dx); add(ALL, dy) }
        if (sums.isNotEmpty()) put(sums.entries.associate { (k, v) -> "$form:$k" to "${v.first} ${v.second}" })
    }

    private fun read(form: String, key: Char): Pair<Int, Float> =
        get("$form:$key")?.split(' ')?.let { (n, mean) -> n.toInt() to mean.toFloat() } ?: (0 to 0f)

    companion object {
        const val ALL = '*'
        private const val CALM = 20
        private const val MOST = 0.3f
        private const val FAR = 1.3f // in keys; further away the finger aimed at another letter

        /**
         * The letters that [typed] tells about when [meant] was the word: all of them, or null when they do not match one to
         * one or more than one key differs (two letters swapped say nothing about aim).
         */
        fun aims(typed: String, meant: String): List<Char>? {
            if (typed.length != meant.length) return null
            val want = meant.map(::baseLetter)
            return want.takeIf { w -> typed.map(::baseLetter).zip(w).count { (a, b) -> a != b } <= 1 }
        }
    }
}
