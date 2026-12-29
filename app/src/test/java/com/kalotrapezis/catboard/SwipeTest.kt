package com.kalotrapezis.catboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SwipeTest {
    /** The letters' centres in key widths, as KeyboardView lays them out (rows 54 dp, keys 39 dp on a common phone). */
    private fun keys(rows: List<List<Key>>) = rows.flatMapIndexed { r, row ->
        var x = (10 - row.sumOf { it.w.toDouble() }.toFloat()) / 2
        row.map { k -> k to Pt(x + k.w / 2, (r + 0.5f) * 1.38f).also { x += k.w } }
    }.filter { (k, _) -> k.code == 0 && k.text[0].isLetter() }.associate { (k, p) -> k.text[0] to p }

    private val greek = keys(Layouts.greek)
    private val english = keys(Layouts.english)

    /** A finger over [letters], a little low and to the right of every key. */
    private fun swipe(letters: String, keys: Map<Char, Pt>) =
        WordsTest.typing.swiped(letters.map { keys.getValue(it).let { p -> Pt(p.x + 0.15f, p.y + 0.15f) } }, keys)

    @Test fun greekWordsComeWithAccents() {
        assertEquals("καλημέρα", swipe("καλημερα", greek).first())
        assertEquals("ευχαριστώ", swipe("ευχαριστω", greek).first())
    }

    @Test fun finalSigmaOnEitherKey() {
        assertEquals("άνθρωπος", swipe("ανθρωπος", greek).first())
        assertEquals("άνθρωπος", swipe("ανθρωποσ", greek).first())
    }

    @Test fun englishWords() {
        assertEquals("the", swipe("the", english).first())
        assertEquals("hello", swipe("hello", english).first()) // l twice: the finger stays
        assertEquals("keyboard", swipe("keyboard", english).first())
    }

    @Test fun theUsersOwnWordsAreFound() {
        val t = Typing(Lexicon(null, emptySequence()), Lexicon(null, sequenceOf("cat 5")))
        t.learn("Catboard"); t.learn("don't")
        assertEquals("catboard", t.swiped("catboard".map(english::getValue), english).first())
        assertEquals("don't", t.swiped("dont".map(english::getValue), english).first())
    }

    @Test fun nothingToMatch() {
        assertTrue(WordsTest.typing.swiped(listOf(Pt(1f, 1f)), english).isEmpty())
        assertTrue(swipe("qzqz", english).none { it == "qzqz" })
        assertTrue(Swipe.even(listOf(Pt(1f, 1f), Pt(1f, 1f))).all { it == 1f }) // a finger that never moved: no NaN
    }
}
