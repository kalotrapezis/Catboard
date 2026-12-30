package com.kalotrapezis.catboard

import java.text.Normalizer

/**
 * One language's words for typing (the user, 22 Nov: "auto correct, auto complete like Google"): the Hunspell dictionary
 * says whether a word is right, the frequency list (50 000 commonest, from subtitles) how common it is, for ranking.
 * Matching ignores case and accents, so "καλημερα" finds "καλημέρα".
 */
class Lexicon(private val speller: Speller?, freq: Sequence<String>) {
    private class Entry(val key: String, val word: String, val count: Long)
    private val entries: Array<Entry>
    private val counts = HashMap<String, Long>()

    init {
        entries = freq.mapNotNull { line ->
            val sp = line.indexOf(' ')
            if (sp <= 0) null else Entry(key(line.substring(0, sp)), line.substring(0, sp), line.substring(sp + 1).trim().toLongOrNull() ?: 0)
        }.filter { speller?.spell(it.word) != false } // the list has typos too ("καλημερα"): only what the dictionary accepts
            .onEach { counts[it.word] = it.count }.sortedBy { it.key }.toList().toTypedArray()
    }

    fun count(w: String) = counts[w.lowercase()] ?: 0L
    fun valid(w: String) = speller?.spell(w) ?: counts.containsKey(w.lowercase())

    private fun from(k: String): Int {
        var lo = 0; var hi = entries.size
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (entries[mid].key < k) lo = mid + 1 else hi = mid }
        return lo
    }

    /** The commonest words starting with [prefix] (case and accents aside), the word itself left out. */
    fun complete(prefix: String, n: Int): List<String> {
        val k = key(prefix)
        if (k.isEmpty()) return emptyList()
        val found = ArrayList<Entry>()
        var i = from(k)
        while (i < entries.size && entries[i].key.startsWith(k) && found.size < 20_000) { found += entries[i]; i++ }
        return found.filter { it.key != k }.sortedByDescending { it.count }.take(n).map { it.word }
    }

    /** What [w] was likely meant to be: the same letters with the accents right first, then the dictionary's one-change words, commonest first. */
    fun corrections(w: String): List<String> {
        val k = key(w)
        val same = ArrayList<Entry>()
        var i = from(k)
        while (i < entries.size && entries[i].key == k) { same += entries[i]; i++ }
        val near = speller?.suggest(w.lowercase()).orEmpty().take(10).sortedByDescending { count(it) }
        return (same.sortedByDescending { it.count }.map { it.word } + near).filter { it != w.lowercase() }.distinct()
    }

    /** The words whose first letter is in [first] and last in [last] (as [key] has them), each with its key. */
    fun between(first: Set<Char>, last: Set<Char>): List<Pair<String, String>> =
        entries.filter { it.key.length > 1 && it.key.first() in first && it.key.last() in last }.map { it.key to it.word }

    companion object {
        /** Lower case, no accents, σ for ς: how words are matched. */
        fun key(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD)
            .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }.replace('ς', 'σ')
    }
}

/** The strip's words for the word being typed: [shown] (the first in the middle) and what a space puts in instead ([autocorrect]). */
class Suggestion(val word: String, val shown: List<String>, val autocorrect: String?)

/**
 * Greek and English together (a word in Greek letters is Greek), and the words the user keeps ([learned]: word → uses).
 * What follows a word: [mineNext], the user's own habit, then [next] (word → its commonest followers, spaces between).
 */
class Typing(private val el: Lexicon, private val en: Lexicon, private val learned: MutableMap<String, Int> = HashMap(),
    private val next: Map<String, String> = emptyMap(), private val mineNext: (String) -> List<String> = { emptyList() }) {
    private fun lex(w: String) = if (w.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.GREEK }) el else en

    /** How common [w] is; the user's own words first among equals: each use counts like a common word's thousand. */
    private fun rank(lex: Lexicon, w: String) = lex.count(w) + (learned[w.lowercase()] ?: 0) * 1_000_000L

    /** What [n] words may come after [word]. */
    fun next(word: String, n: Int): List<String> =
        if (word.isEmpty()) emptyList() else (mineNext(word) + next[word.lowercase()].orEmpty().split(' ')).filter { it.isNotEmpty() }.distinctBy { it.lowercase() }.take(n)
            .map { if (it == "i") "I" else it }

    /** [follow]: what usually comes after the word before it; those that fit are first. [meant]: what the user changed this word to before. */
    fun suggest(word: String, n: Int = 3, follow: List<String> = emptyList(), meant: String? = null): Suggestion {
        if (word.isEmpty()) return Suggestion(word, emptyList(), null)
        val lex = lex(word)
        val lower = word.lowercase()
        val mine = learned.keys.filter { it.startsWith(lower) && it != lower }.sortedByDescending { learned[it] }
        val likely = follow.map { it.lowercase() }.filter { it != lower && Lexicon.key(it).startsWith(Lexicon.key(word)) }
        val completions = (listOfNotNull(meant) + likely + (mine + lex.complete(word, 2 * n)).distinct().sortedByDescending { rank(lex, it) }).distinct()
        val valid = lex.valid(word) || learned.containsKey(lower)
        val fix = if (valid) null else meant ?: lex.corrections(word).firstOrNull()?.takeIf { word.length >= 3 || Lexicon.key(it) == Lexicon.key(word) }
        val shown = (listOf(fix ?: word) + completions + (if (valid) emptyList() else lex.corrections(word).drop(1))).distinct().take(n)
        return Suggestion(word, shown.map { cased(it, word) }, fix?.let { cased(it, word) })
    }

    /** The words the finger's [path] over the layout's [keys] (letter → centre) most likely wrote, best first. */
    fun swiped(path: List<Pt>, keys: Map<Char, Pt>, n: Int = 3): List<String> {
        if (path.size < 2 || keys.isEmpty()) return emptyList()
        val lex = lex(keys.keys.first().toString())
        fun near(p: Pt) = keys.filterValues { Swipe.dist(it, p) <= Swipe.REACH }.keys.map { Lexicon.key(it.toString()).first() }.toSet()
        val first = near(path.first()); val last = near(path.last())
        val mine = learned.keys.map { w -> Lexicon.key(w).filter { it.isLetter() } to w }
            .filter { (k, _) -> k.length > 1 && k.first() in first && k.last() in last && k.all { it in keys } }
        val even = Swipe.even(path)
        return (mine + lex.between(first, last)).distinctBy { it.second }.mapNotNull { (k, w) ->
            val line = k.map { keys[it] ?: return@mapNotNull null }
            val count = rank(lex, w)
            // the last ς has a key of its own, but the finger may as well end on σ
            val ends = listOfNotNull(line, keys['ς']?.takeIf { w.endsWith('ς') }?.let { line.dropLast(1) + it })
            w to ends.minOf { Swipe.misfit(even, it, count) }
        }.sortedBy { it.second }.take(n).map { it.first }
    }

    /** A word the user kept: counted, and never corrected again. */
    fun learn(word: String) { val w = word.lowercase(); learned[w] = (learned[w] ?: 0) + 1 }
    /** A typo kept by mistake: no longer a word, unless the user writes it a lot. */
    fun unlearn(word: String) { val w = word.lowercase(); if ((learned[w] ?: 0) <= 2) learned.remove(w) }
    fun knows(word: String) = lex(word).valid(word) || learned.containsKey(word.lowercase())
    /** A right word used: counted, so it ranks higher (a typo is not learnt this way). */
    fun used(word: String) { if (knows(word)) learn(word) }

    companion object {
        /** [s] in [like]'s case: Capitalised, CAPITALS, or as it is. */
        fun cased(s: String, like: String) = when {
            like.length > 1 && like.none { it.isLowerCase() } -> s.uppercase()
            like.first().isUpperCase() -> s.replaceFirstChar { it.uppercaseChar() }
            else -> s
        }
    }
}
