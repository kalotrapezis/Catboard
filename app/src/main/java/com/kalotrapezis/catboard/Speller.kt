package com.kalotrapezis.catboard

// From Tetra-mobile's WriterSpelling.kt (the user's own), unchanged but the package.
/**
 * A Hunspell dictionary, the little of the format LibreOffice's Greek and English ones use (Lucene's full one needs
 * Java APIs Android lacks): the word list, prefixes and suffixes with their conditions and cross products, REP and TRY
 * for suggestions. Greek is a plain list of 828 000 forms, kept as its sorted bytes (ISO-8859-7) and searched by
 * halves; English, 50 000 roots with affix flags. ponytail: no compounding (English uses it only for "1st", "22nd").
 */
class Speller(affBytes: ByteArray, dicBytes: ByteArray, lang: String) {
    private class Affix(val strip: String, val add: String, val condition: Regex?, val cross: Boolean)
    private val greek = lang == "el"
    private val charset = if (greek) charset("ISO-8859-7") else Charsets.UTF_8
    private val prefixes = HashMap<Char, MutableList<Affix>>()
    private val suffixes = HashMap<Char, MutableList<Affix>>()
    private val rep = ArrayList<Pair<String, String>>()
    private var tryChars = ""
    // English: root → its flags. Greek: the sorted list's bytes and where each word starts.
    private val roots = HashMap<String, String>()
    private val bytes: ByteArray
    private val starts: IntArray

    init {
        val crosses = HashMap<String, Boolean>()
        for (line in String(affBytes, charset).lineSequence()) {
            val f = line.trim().split(Regex("\\s+"))
            when (f.firstOrNull()) {
                "TRY" -> tryChars = f.getOrNull(1).orEmpty()
                "REP" -> if (f.size >= 3) rep += f[1].replace('_', ' ') to f[2].replace('_', ' ')
                "PFX", "SFX" -> if (f.size == 4 && f[2].length == 1) crosses[f[0] + f[1]] = f[2] == "Y"
                    else if (f.size >= 5) {
                        val cond = f[4].takeIf { it != "." }?.let { if (f[0] == "SFX") Regex("$it$") else Regex("^$it") }
                        val affix = Affix(f[2].takeIf { it != "0" }.orEmpty(), f[3].substringBefore('/').takeIf { it != "0" }.orEmpty(), cond, crosses[f[0] + f[1]] == true)
                        (if (f[0] == "PFX") prefixes else suffixes).getOrPut(f[1][0]) { ArrayList() } += affix
                    }
            }
        }
        if (greek) {
            // The list as sorted bytes (sorted when added to the app): its first line is the count.
            bytes = dicBytes
            val s = ArrayList<Int>(900_000)
            var i = dicBytes.indexOf('\n'.code.toByte()) + 1
            while (i < dicBytes.size) { s += i; while (i < dicBytes.size && dicBytes[i] != '\n'.code.toByte()) i++; i++ }
            starts = s.toIntArray()
        } else {
            bytes = ByteArray(0); starts = IntArray(0)
            String(dicBytes, charset).lineSequence().drop(1).forEach { l ->
                val w = l.substringBefore('/').trim(); if (w.isNotEmpty()) roots[w] = roots[w].orEmpty() + l.substringAfter('/', "").trim()
            }
        }
    }

    private fun inList(word: String): Boolean {
        val key = word.toByteArray(charset)
        var lo = 0; var hi = starts.size - 1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            var a = starts[mid]; var k = 0
            var c = 0
            while (true) {
                val end = a >= bytes.size || bytes[a] == '\n'.code.toByte()
                if (k == key.size || end) { c = if (k == key.size && end) 0 else if (end) 1 else -1; break }
                c = (key[k].toInt() and 0xFF) - (bytes[a].toInt() and 0xFF)
                if (c != 0) break
                a++; k++
            }
            if (c == 0) return true
            if (c < 0) hi = mid - 1 else lo = mid + 1
        }
        return false
    }

    /** The word as the dictionary has it: in the list, or a root with its affixes (one prefix, one suffix, crossed). */
    private fun known(w: String): Boolean {
        if (greek) return inList(w)
        if (roots.containsKey(w)) return true
        fun root(r: String, flag: Char, also: Char? = null) = roots[r]?.let { flag in it && (also == null || also in it) } == true
        for ((flag, list) in suffixes) for (s in list) {
            if (!w.endsWith(s.add) || w.length <= s.add.length) continue
            val r = w.dropLast(s.add.length) + s.strip
            if (s.condition?.containsMatchIn(r) == false) continue
            if (root(r, flag)) return true
            // …with a prefix too.
            if (s.cross) for ((pf, pl) in prefixes) for (p in pl) {
                if (!p.cross || !r.startsWith(p.add) || r.length <= p.add.length) continue
                val rr = p.strip + r.drop(p.add.length)
                if (p.condition?.containsMatchIn(rr) != false && root(rr, flag, pf)) return true
            }
        }
        for ((flag, list) in prefixes) for (p in list) {
            if (!w.startsWith(p.add) || w.length <= p.add.length) continue
            val r = p.strip + w.drop(p.add.length)
            if (p.condition?.containsMatchIn(r) != false && root(r, flag)) return true
        }
        return false
    }

    /** Right as written, at a sentence's start (capital first), or in capitals (Greek capitals carry no accents). */
    fun spell(w: String): Boolean {
        if (known(w)) return true
        val lower = w.lowercase()
        val first = w.first().isUpperCase() && w.drop(1).none { it.isUpperCase() }
        val caps = w.length > 1 && w.none { it.isLowerCase() }
        if (first && known(lower)) return true
        if (caps) {
            val cap = lower.replaceFirstChar { it.uppercaseChar() }
            if (known(lower) || known(cap)) return true
            if (greek) return accented(fixSigma(lower)).any { known(it) || known(it.replaceFirstChar { c -> c.uppercaseChar() }) }
        }
        return false
    }

    private fun fixSigma(s: String) = if (s.endsWith('σ')) s.dropLast(1) + 'ς' else s
    /** A Greek word with one accent (or diaeresis) put on each of its vowels in turn. */
    private fun accented(s: String) = s.indices.flatMap { i -> ACCENTS[s[i]].orEmpty().map { a -> s.substring(0, i) + a + s.substring(i + 1) } }

    /** Words one change away (Hunspell's order: its REP table, a letter swapped, changed, missing, extra), case kept. */
    fun suggest(w: String): List<String> {
        val caps = w.length > 1 && w.none { it.isLowerCase() }
        val first = w.first().isUpperCase()
        val base = if (caps || first) w.lowercase() else w
        val alphabet = (tryChars.ifEmpty { if (greek) GREEK_TRY else "esianrtolcdugmphbyfvkwz" }).lowercase().toSet() + (if (greek) ACCENTS.values.flatten().toSet() else emptySet())
        val out = LinkedHashSet<String>()
        fun tryIt(c: String) { if (out.size < 12 && c.isNotEmpty() && c != base && known(c)) out += c }
        if (greek) accented(base).forEach(::tryIt) // an accent missing: the commonest Greek slip
        for ((from, to) in rep) { var i = base.indexOf(from); while (i >= 0) { tryIt(base.substring(0, i) + to + base.substring(i + from.length)); i = base.indexOf(from, i + 1) } }
        for (i in 0 until base.length - 1) tryIt(base.substring(0, i) + base[i + 1] + base[i] + base.substring(i + 2))
        for (i in base.indices) for (c in alphabet) if (c != base[i]) tryIt(base.substring(0, i) + c + base.substring(i + 1))
        for (i in base.indices) tryIt(base.removeRange(i, i + 1))
        for (i in 0..base.length) for (c in alphabet) tryIt(base.substring(0, i) + c + base.substring(i))
        return out.map { s -> when { caps -> s.uppercase(); first -> s.replaceFirstChar { it.uppercaseChar() }; else -> s } }.distinct()
    }

    companion object {
        private const val GREEK_TRY = "αοιεντσρηυπκμλωγδθφχβζξψςάέήίόύώϊϋΐΰ"
        private val ACCENTS = mapOf('α' to listOf("ά"), 'ε' to listOf("έ"), 'η' to listOf("ή"), 'ι' to listOf("ί", "ϊ", "ΐ"), 'ο' to listOf("ό"), 'υ' to listOf("ύ", "ϋ", "ΰ"), 'ω' to listOf("ώ"))
    }
}

