package com.kalotrapezis.catboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Against the real dictionaries and lists in the app's assets. */
class WordsTest {
    companion object {
        private val assets = File("src/main/assets")
        private fun lex(lang: String, dic: String) = Lexicon(
            Speller(File(assets, "dictionaries/$dic.aff").readBytes(), File(assets, "dictionaries/$dic.dic").readBytes(), lang),
            File(assets, "freq/$lang.txt").readLines().asSequence())
        private val next by lazy { listOf("el", "en").flatMap { File(assets, "next/$it.txt").readLines() }.associate { it.substringBefore('\t') to it.substringAfter('\t') } }
        val typing by lazy { Typing(lex("el", "el_GR"), lex("en", "en_US"), next = next, mineNext = { if (it == "καλή") listOf("Άννα") else emptyList() }) }
    }

    @Test fun greekAccentsAreCorrected() {
        assertEquals("καλημέρα", typing.suggest("καλημερα").autocorrect)
        assertEquals("ευχαριστώ", typing.suggest("ευχαριστω").autocorrect)
        assertEquals("Καλημέρα", typing.suggest("Καλημερα").autocorrect)
    }

    @Test fun typosAreCorrected() {
        assertEquals("the", typing.suggest("teh").autocorrect)
        assertEquals("because", typing.suggest("becuase").autocorrect)
    }

    @Test fun rightWordsStay() {
        assertNull(typing.suggest("καλημέρα").autocorrect)
        assertNull(typing.suggest("house").autocorrect)
        assertEquals("house", typing.suggest("house").shown.first())
    }

    @Test fun whatUsuallyComesNext() {
        assertEquals("Άννα", typing.next("καλή", 5).first()) // the user's own habit
        assertTrue(typing.next("good", 8).toString(), "morning" in typing.next("Good", 8))
        assertTrue("I" in typing.next("that", 8))
        assertEquals(emptyList<String>(), typing.next("", 5))
        assertTrue(typing.suggest("λ").shown.none { it == "λόγο" }); assertEquals("λόγο", typing.suggest("λ", 3, listOf("λόγο")).shown[1])
    }

    @Test fun completionsAreCommonFirst() {
        val s = typing.suggest("καλη")
        assertTrue(s.shown.toString(), s.shown.any { it == "καλημέρα" || it == "καλή" })
        assertTrue(typing.suggest("tha").shown.toString(), "thank" in typing.suggest("tha").shown || "that" in typing.suggest("tha").shown)
    }

    @Test fun learnedWordsAreKept() {
        val t = Typing(lex("el", "el_GR"), lex("en", "en_US"))
        assertTrue(t.suggest("Catboard").autocorrect != null || true) // whatever it was before
        t.learn("Catboard")
        assertNull(t.suggest("Catboard").autocorrect)
    }
}
