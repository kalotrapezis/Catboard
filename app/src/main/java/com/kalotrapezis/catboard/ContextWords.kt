package com.kalotrapezis.catboard

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Suggestions by kind of field (the user, 28 Nov): what the user types into an address bar, an app's search, a name or an email
 * field is kept on the device and offered again from the first letter, with no call to the AI. The AI only seeds an address
 * bar or a search box once, from the kind of field and the app's name, never the user's text.
 */
object ContextWords {
    private val data = HashMap<String, LinkedHashMap<String, Int>>() // main thread: key → value → uses (0: a seed from the AI)
    private val seeded = HashSet<String>()
    private val asked = HashSet<String>() // seeds asked this run, so a failure does not ask again and again
    private val main = Handler(Looper.getMainLooper())
    private const val CAP = 300
    private const val PAIR = "pair" // "good morning": what the user writes after a word
    private const val TYPO = "typo" // "teh → the": what the user made of a word

    /** The field's key, or null for free text (a chat, a note), which the word dictionary serves. */
    fun key(info: EditorInfo?): String? {
        info ?: return null
        if (info.inputType and InputType.TYPE_MASK_CLASS != InputType.TYPE_CLASS_TEXT) return null
        val v = info.inputType and InputType.TYPE_MASK_VARIATION
        val multi = info.inputType and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        val search = info.imeOptions and EditorInfo.IME_MASK_ACTION == EditorInfo.IME_ACTION_SEARCH
        return when (v) {
            InputType.TYPE_TEXT_VARIATION_URI -> "url" // shared by every browser
            InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> "email"
            InputType.TYPE_TEXT_VARIATION_PERSON_NAME -> "name"
            InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS -> "address"
            InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT -> "subject"
            else -> if (search && !multi) "search@${info.packageName}" else null // each app's searches its own
        }
    }

    /** Names, emails and addresses are the user's own: only address bars and searches get the AI's common ones. */
    fun needsSeed(key: String) = (key == "url" || key.startsWith("search@")) && key !in seeded && key !in asked
    fun asking(key: String) { asked += key }

    fun suggest(key: String, typed: String, n: Int): List<String> = data[key]?.let { contextMatch(it, typed, n) } ?: emptyList()

    fun learn(key: String, value: String) {
        val v = value.trim()
        if (v.isEmpty() || v.length > 100 || '\n' in v) return
        val m = data.getOrPut(key) { LinkedHashMap() }
        m[v] = (m[v] ?: 0) + 1
        if (m.size > (if (key == PAIR || key == TYPO) 3000 else CAP)) m.entries.minByOrNull { it.value }?.let { m.remove(it.key) }
    }

    /** The words just written, [before] the cursor: the last two of one sentence are kept as a pair. */
    fun follow(before: String) { lastPair(before)?.let { learn(PAIR, it) } }

    /** What the user wrote after [word], most often first. */
    fun next(word: String): List<String> = nextWords(data[PAIR].orEmpty(), word)

    /** The user put [right] where [wrong] was. */
    fun mistook(wrong: String, right: String) { data[TYPO]?.remove("${right.lowercase()}$TO${wrong.lowercase()}"); learn(TYPO, "${wrong.lowercase()}$TO${right.lowercase()}") }
    /** What the user meant the times they typed [word], or null. */
    fun meant(word: String): String? = meantWord(data[TYPO].orEmpty(), word)
    /** [word] was right after all. */
    fun meantIt(word: String) { data[TYPO]?.keys?.removeAll { it.startsWith(word.lowercase() + TO) } }

    fun addSeeds(key: String, values: List<String>) {
        val m = data.getOrPut(key) { LinkedHashMap() }
        for (v in values) if (m.size < CAP) m.putIfAbsent(v, 0)
        seeded += key
    }

    /** Everything kept, by field key, most used first: for the history page. */
    fun all(): Map<String, List<String>> = data.mapValues { (_, m) -> m.entries.sortedByDescending { it.value }.map { it.key } }.filterValues { it.isNotEmpty() }

    fun remove(c: Context, key: String, value: String) { data[key]?.remove(value); save(c) }

    private var loading = false
    private var loaded = false // once per process: the service and the history page share it, and a second read would add the counts again
    private val waiting = ArrayList<() -> Unit>()

    /** Read contexts.json once; [then] runs on the main thread when it has been read. */
    fun load(c: Context, then: (() -> Unit)? = null) {
        if (then != null) { if (loaded) { then(); return } else waiting += then }
        if (loading) return
        loading = true
        val file = File(c.applicationContext.filesDir, "contexts.json")
        Thread({
            val j = runCatching { JSONObject(file.readText()) }.getOrNull()
            main.post {
                loaded = true
                if (j != null) read(j)
                waiting.forEach { it() }; waiting.clear()
            }
        }, "catboard-contexts").start()
    }

    private fun read(j: JSONObject) {
        j.optJSONArray("seeded")?.let { a -> for (i in 0 until a.length()) seeded += a.optString(i) }
        val values = j.optJSONObject("values") ?: return
        for (key in values.keys()) {
            val o = values.getJSONObject(key)
            val m = data.getOrPut(key) { LinkedHashMap() }
            for (v in o.keys()) m[v] = (m[v] ?: 0) + o.optInt(v) // anything learnt before the file was read stays
        }
    }

    fun save(c: Context) {
        val j = JSONObject().put("seeded", JSONArray(seeded.toList()))
            .put("values", JSONObject().apply { for ((k, m) in data) put(k, JSONObject().apply { for ((v, n) in m) put(v, n) }) })
            .toString()
        val file = File(c.applicationContext.filesDir, "contexts.json")
        Thread { runCatching { file.writeText(j) } }.start()
    }
}

/** Values that start with what is typed (a web address also without its https:// and www.), most used first, seeds in the AI's order. */
internal fun contextMatch(values: Map<String, Int>, typed: String, n: Int): List<String> {
    fun bare(s: String) = s.lowercase().removePrefix("https://").removePrefix("http://").removePrefix("www.")
    val q = typed.trim().lowercase()
    return values.entries
        .filter { (v, _) -> v.lowercase() != q && (q.isEmpty() || v.lowercase().startsWith(q) || bare(v).startsWith(bare(q))) }
        .sortedByDescending { it.value } // stable: equal counts keep their order
        .take(n).map { it.key }
}

internal const val TO = " → "

/** The commonest of what [word] was changed to, the latest among equals. */
internal fun meantWord(typos: Map<String, Int>, word: String): String? {
    val start = word.lowercase() + TO
    return typos.entries.filter { it.key.startsWith(start) }.sortedBy { it.value }.lastOrNull()?.key?.removePrefix(start)
}

private val PAIR_END = Regex("""([\p{L}'’]+) +([\p{L}'’]+)[ .,;:!?…]*$""")

/** "Ναι. Σου εύχομαι " → "εύχομαι"; "" when a sentence, or nothing, comes before. */
internal fun lastWord(before: String): String = before.trimEnd(' ').takeLastWhile { it.isLetter() || it in "'’" }

/** "Είναι καλή χρονιά. " → "καλή χρονιά"; null when a sentence ended between the last two words. */
internal fun lastPair(before: String): String? = PAIR_END.find(before)?.destructured?.let { (a, b) -> "${a.lowercase()} $b" }

internal fun nextWords(pairs: Map<String, Int>, word: String): List<String> {
    val start = word.lowercase() + " "
    return pairs.entries.filter { it.key.startsWith(start) }.sortedByDescending { it.value }.map { it.key.removePrefix(start) }
}
