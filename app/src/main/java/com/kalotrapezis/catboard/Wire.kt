package com.kalotrapezis.catboard

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/** What a provider's message means to the listener ([Live]). */
sealed interface Said {
    /** Connected: [setup] to send first, then the sound. */
    class Ready(val setup: String?) : Said
    /** The phrase being said, all of it so far. */
    class Partial(val text: String) : Said
    /** The phrase, once the speaker paused. */
    class Phrase(val text: String) : Said
    /** After a stop: nothing more to come. */
    object Done : Said
    class Failed(val why: String) : Said
}

/** How one provider's live transcription talks over its WebSocket. [langs]: what is spoken, "el", "en". No sound, no socket: only the messages. */
abstract class Wire(val name: String, val url: String, val header: Pair<String, String>, val rate: Int) {
    /** The provider does not notice the pauses: Catboard does ([Pause]) and sends [commit]. */
    open val pauses = false
    abstract fun audio(base64: String): String
    /** The phrase is over: the rest of it, please. */
    abstract fun commit(): String
    /** [stopping]: the mic is off and the last [commit] sent. */
    abstract fun read(e: JSONObject, stopping: Boolean): List<Said>

    companion object {
        /** The provider chosen in the settings to hear [langs]; null when its key is missing (or it is the phone's own recognizer). */
        fun chosen(p: SharedPreferences, langs: List<String>): Wire? {
            fun key(k: String) = p.getString(k, "").orEmpty().trim().takeIf { it.isNotEmpty() }
            return when (p.getString("voice", "mistral")) {
                "mistral" -> key("key")?.let { Voxtral(it, langs) }
                "openai" -> key("openaiKey")?.let { OpenAiWire(it, langs) }
                "eleven" -> key("elevenKey")?.let { Eleven(it, langs) }
                else -> null
            }
        }
    }
}

private fun json(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { (k, v) -> put(k, v) } }

/** Mistral's Voxtral realtime, as Tetra's live assistant uses it. */
class Voxtral(key: String, private val langs: List<String>) : Wire("Mistral",
    "wss://api.mistral.ai/v1/audio/transcriptions/realtime?model=voxtral-mini-transcribe-realtime-3", "Authorization" to "Bearer $key", 16_000) {
    private val text = StringBuilder()

    override fun audio(base64: String) = json("type" to "input_audio.append", "audio" to base64).toString()
    override fun commit() = """{"type":"input_audio.end"}"""

    override fun read(e: JSONObject, stopping: Boolean): List<Said> {
        val type = e.optString("type")
        return when {
            type == "session.created" -> {
                val session = json("audio_format" to json("encoding" to "pcm_s16le", "sample_rate" to rate), "target_streaming_delay_ms" to 480,
                    "turn_detection" to json("min_silence_ms" to 700, "end_timeout_ms" to 3_000))
                langs.singleOrNull()?.let { session.put("language", it) } // both: Voxtral detects
                listOf(Said.Ready(json("type" to "session.update", "session" to session).toString()))
            }
            type == "transcription.text.delta" -> { text.append(e.optString("text")); listOf(Said.Partial(text.toString())) }
            // stopping: the end of the phrase (or of the transcription) means the last words are in
            type == "turn.end" || stopping && type.endsWith(".done") -> {
                val s = text.toString().also { text.clear() }
                listOf(Said.Phrase(s)) + if (stopping) listOf(Said.Done) else emptyList()
            }
            type == "error" -> listOf(Said.Failed(e.optJSONObject("error")?.optString("message") ?: name))
            else -> emptyList()
        }
    }
}

/** OpenAI's live transcription: the words as they come; the phrase, whole, after each [commit]. */
class OpenAiWire(key: String, private val langs: List<String>) : Wire("OpenAI",
    "wss://api.openai.com/v1/realtime?intent=transcription", "Authorization" to "Bearer $key", 24_000) {
    override val pauses = true
    private val texts = HashMap<String, String>() // the phrases still being said or finished, by the provider's id: they can overlap
    private var due = 0 // commits whose phrase has not come yet

    override fun audio(base64: String) = json("type" to "input_audio_buffer.append", "audio" to base64).toString()
    @Synchronized override fun commit(): String { due++; return """{"type":"input_audio_buffer.commit"}""" }

    @Synchronized override fun read(e: JSONObject, stopping: Boolean): List<Said> {
        val item = e.optString("item_id")
        val done = { due--; if (stopping && due <= 0) listOf(Said.Done) else emptyList() }
        return when (e.optString("type")) {
            "session.created" -> {
                val input = json("format" to json("type" to "audio/pcm", "rate" to rate), "turn_detection" to JSONObject.NULL,
                    "transcription" to json("model" to "gpt-live-transcribe", "languages" to JSONArray(langs)))
                listOf(Said.Ready(json("type" to "session.update", "session" to json("type" to "transcription", "audio" to json("input" to input))).toString()))
            }
            "conversation.item.input_audio_transcription.delta" -> listOf(Said.Partial(texts.merge(item, e.optString("delta"), String::plus)!!))
            "conversation.item.input_audio_transcription.completed" -> {
                val soFar = texts.remove(item).orEmpty()
                listOf(Said.Phrase(e.optString("transcript").ifBlank { soFar })) + done()
            }
            "conversation.item.input_audio_transcription.failed" -> listOf(Said.Phrase(texts.remove(item).orEmpty())) + done() // what came of it is kept
            "error" -> {
                val error = e.optJSONObject("error")
                // nothing had been said since the last commit
                if (error?.optString("code") == "input_audio_buffer_commit_empty") done() else listOf(Said.Failed(error?.optString("message") ?: name))
            }
            else -> emptyList()
        }
    }
}

/** ElevenLabs' Scribe, live. */
class Eleven(key: String, langs: List<String>) : Wire("ElevenLabs",
    "wss://api.elevenlabs.io/v1/speech-to-text/realtime?model_id=scribe_v3_live&audio_format=pcm_16000&commit_strategy=vad&vad_silence_threshold_secs=0.7" +
        langs.singleOrNull()?.let { "&language_code=$it" }.orEmpty(), "xi-api-key" to key, 16_000) {
    private fun chunk(base64: String, commit: Boolean) =
        json("message_type" to "input_audio_chunk", "audio_base_64" to base64, "commit" to commit, "sample_rate" to rate).toString()
    override fun audio(base64: String) = chunk(base64, false)
    override fun commit() = chunk("", true)

    override fun read(e: JSONObject, stopping: Boolean): List<Said> = when (e.optString("message_type")) {
        "session_started" -> listOf(Said.Ready(null))
        "partial_transcript" -> listOf(Said.Partial(e.optString("text")))
        "committed_transcript" -> listOf(Said.Phrase(e.optString("text"))) + if (stopping) listOf(Said.Done) else emptyList()
        "input_error" -> if (stopping) listOf(Said.Done) else emptyList() // the session goes on
        else -> if (e.has("error")) listOf(if (stopping) Said.Done else Said.Failed("$name: ${e.optString("error")}")) else emptyList()
    }
}

/**
 * Notices the speaker's pause from the loudness of each 120 ms of sound, for a provider that does not.
 * shortcut: loudness only, so in steady noise a phrase ends at [LONGEST]; a speech detector (Silero) if that bothers.
 */
class Pause {
    private var floor = 200.0 // the room's own noise
    private var loud = 0; private var quiet = 0; private var length = 0

    /** Has the phrase just ended? */
    fun ends(rms: Double): Boolean {
        val speech = rms > maxOf(floor * 2.5, 250.0)
        // down at once, up slowly: speech does not become the floor
        floor = if (rms < floor) maxOf(rms, 20.0) else floor * 1.01
        if (speech) { loud++; quiet = 0 } else quiet++
        if (loud == 0) return false
        length++
        if (quiet < SILENCE && length < LONGEST) return false
        val said = loud >= 2 // one alone is a knock
        loud = 0; quiet = 0; length = 0
        return said
    }

    private companion object { const val SILENCE = 6; const val LONGEST = 125 } // in 120 ms: 0.7 s, 15 s
}

/** What is left of the phrase [s] after its first [n] words, which Enter already took. */
internal fun afterWords(s: String, n: Int) = if (n == 0) s.trim() else s.trim().split(Regex("\\s+")).drop(n).joinToString(" ")
internal fun words(s: String) = s.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
