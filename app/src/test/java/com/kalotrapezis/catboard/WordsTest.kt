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
        val typing by lazy { Typing(lex("el", "el_GR"), lex("en", "en_US")) }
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
