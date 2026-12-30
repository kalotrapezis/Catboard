package com.kalotrapezis.catboard

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The providers' messages, as their own SDKs describe them. */
class ProvidersTest {
    private fun Wire.hear(vararg messages: String, stopping: Boolean = false) = messages.flatMap { read(JSONObject(it), stopping) }.map {
        when (it) { is Said.Ready -> "ready"; is Said.Partial -> "~${it.text}"; is Said.Phrase -> it.text; Said.Done -> "done"; is Said.Failed -> "!${it.why}" }
    }

    @Test fun mistral() {
        val w = Voxtral("k", listOf("el"))
        assertEquals(listOf("ready", "~Καλη", "~Καλημέρα", "Καλημέρα"), w.hear("""{"type":"session.created"}""",
            """{"type":"transcription.text.delta","text":"Καλη"}""", """{"type":"transcription.text.delta","text":"μέρα"}""", """{"type":"turn.end"}"""))
        assertEquals(listOf("~ναι", "ναι", "done"), w.hear("""{"type":"transcription.text.delta","text":"ναι"}""", """{"type":"transcription.done"}""", stopping = true))
    }

    @Test fun openAi() {
        val w = OpenAiWire("k", listOf("el", "en"))
        val t = "conversation.item.input_audio_transcription"
        val setup = (w.read(JSONObject("""{"type":"session.created"}"""), false).single() as Said.Ready).setup!!
        val input = JSONObject(setup).getJSONObject("session").getJSONObject("audio").getJSONObject("input")
        assertTrue(input.isNull("turn_detection")); assertEquals(24_000, input.getJSONObject("format").getInt("rate"))
        w.commit()
        assertEquals(listOf("~Hel", "~Hello", "Hello."), w.hear("""{"type":"$t.delta","delta":"Hel"}""", """{"type":"$t.delta","delta":"lo"}""", """{"type":"$t.completed","transcript":"Hello."}"""))
        w.commit(); w.commit() // a pause, then the stop: done only when both phrases are in
        assertEquals(listOf("One"), w.hear("""{"type":"$t.completed","transcript":"One"}""", stopping = true))
        assertEquals(listOf("done"), w.hear("""{"type":"error","error":{"code":"input_audio_buffer_commit_empty","message":"empty"}}""", stopping = true))
        assertEquals(listOf("!no"), w.hear("""{"type":"error","error":{"message":"no"}}"""))
    }

    @Test fun elevenLabs() {
        val w = Eleven("k", listOf("el"))
        assertTrue(w.url, w.url.endsWith("&language_code=el"))
        assertFalse(Eleven("k", listOf("el", "en")).url.contains("language_code"))
        assertEquals(listOf("ready", "~Γεια", "Γεια σου"), w.hear("""{"message_type":"session_started","session_id":"x"}""",
            """{"message_type":"partial_transcript","text":"Γεια"}""", """{"message_type":"committed_transcript","text":"Γεια σου"}"""))
        assertEquals(listOf("!ElevenLabs: bad key"), w.hear("""{"message_type":"auth_error","error":"bad key"}"""))
        assertEquals(listOf("τέλος", "done"), w.hear("""{"message_type":"committed_transcript","text":"τέλος"}""", stopping = true))
    }

    @Test fun aPauseEndsAPhrase() {
        fun ends(vararg parts: Pair<Int, Double>): List<Int> { val p = Pause(); return parts.flatMap { (n, rms) -> List(n) { rms } }.mapIndexedNotNull { i, r -> i.takeIf { p.ends(r) } } }
        assertEquals(emptyList<Int>(), ends(100 to 80.0))                           // a quiet room
        assertEquals(emptyList<Int>(), ends(10 to 80.0, 1 to 5000.0, 20 to 80.0))   // a knock
        assertEquals(listOf(30 + 5), ends(10 to 80.0, 20 to 2000.0, 20 to 80.0))    // 0.7 s after the last word
        assertEquals(1, ends(10 to 400.0, 20 to 3000.0, 20 to 400.0).size)          // the same in a noisy room
        assertEquals(1, ends(5 to 80.0, 130 to 2000.0).size)                        // no pause at all: cut at 15 s
    }

    @Test fun enterTakesTheWordsItSaw() {
        assertEquals("τι κάνεις", afterWords("Γεια σου τι κάνεις", 2)); assertEquals("", afterWords("Γεια", 2)); assertEquals(2, words(" a  b ")); assertEquals(0, words(" "))
    }

    @Test fun theUsersServer() {
        assertEquals("http://192.168.1.5:11434/v1", Brain.server("192.168.1.5:11434"))
        assertEquals("https://ai.home/v1", Brain.server("https://ai.home/")); assertEquals("http://pc/openai/v1", Brain.server("http://pc/openai/v1/"))
        assertNull(Brain.server("")); assertNull(Brain.server("ftp://pc")); assertNull(Brain.server("http://"))
    }

    @Test fun answers() {
        assertEquals("a", Brain.jsonIn("Here:\n```json\n{\"text\":\"a\"}\n```").getString("text"))
        assertEquals("Hi there", Brain.written(JSONObject("""{"output":[{"type":"web_search_call"},{"type":"message","content":[{"type":"output_text","text":"Hi "},{"type":"output_text","text":"there"}]}]}""")))
        assertEquals("Hi", Brain.written(JSONObject("""{"outputs":[{"type":"message.output","content":"Hi"}]}""")))
    }
}
