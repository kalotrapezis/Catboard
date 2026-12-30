package com.kalotrapezis.catboard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random
import kotlin.math.abs

class LearningTest {
    @Test fun mistakesAreNearMisses() {
        for ((a, b) in listOf("teh" to "the", "καλημρα" to "καλημέρα", "ςρα" to "ώρα", "πως" to "πώς", "form" to "from")) assertTrue("$a $b", isMistake(a, b))
        for ((a, b) in listOf("hous" to "house", "house" to "garden", "the" to "The", "a" to "I", "ναι" to "όχι")) assertFalse("$a $b", isMistake(a, b))
    }

    @Test fun whatWasMeantComesFirst() {
        assertEquals("θέλω", meantWord(linkedMapOf("θελο → θέλει" to 1, "θελο → θέλω" to 1, "θε → θα" to 9), "Θελο")) // the latest among equals
        assertEquals("το", meantWord(linkedMapOf("τπ → το" to 2, "τπ → τα" to 1), "τπ")); assertNull(meantWord(mapOf("τπ → το" to 2), "τ"))
        val t = WordsTest.typing
        assertEquals("Ten", t.suggest("Teh", meant = "ten").autocorrect)
        t.suggest("form", meant = "from").let { assertNull(it.autocorrect); assertEquals(listOf("form", "from"), it.shown.take(2)) } // a right word is only offered another
    }

    @Test fun aTypoKeptByMistakeIsForgotten() {
        val none = Lexicon(null, emptySequence())
        val t = Typing(none, none)
        t.learn("teh"); t.unlearn("teh"); assertFalse(t.knows("teh"))
        repeat(5) { t.learn("Theo") }; t.unlearn("Theo"); assertTrue(t.knows("Theo"))
    }

    @Test fun onlyOneKeyMayDiffer() {
        assertEquals("ωρα".toList(), Touch.aims("ερα", "ώρα"))
        assertNull(Touch.aims("teh", "the")); assertNull(Touch.aims("te", "the"))
    }

    /** A finger that lands a third of a key to the right hits the next key often; after a few hundred letters, much less. */
    @Test fun theKeysMoveUnderTheFinger() {
        val kept = HashMap<String, String>()
        val touch = Touch({ kept[it] }) { kept += it }
        val row = "qwertyuiop"; val r = Random(1)
        fun misses(n: Int, learn: Boolean) = (1..n).count {
            val want = r.nextInt(10)
            val x = want + 0.33f + 0.2f * r.nextGaussian().toFloat()
            val hit = row.indices.minByOrNull { abs(it + touch.off("f", row[it]) - x) }!!
            if (learn) touch.learn("f", listOf(Triple(row[want], x - want, 0f)))
            hit != want
        }
        val before = misses(2000, false); misses(600, true); val after = misses(2000, false)
        assertTrue("$before → $after", after * 4 < before)
        assertEquals(0f, touch.off("other", 'q'), 0f)
        repeat(300) { touch.learn("f", listOf(Triple('q', 1.2f, 0f))) }; assertEquals(0.3f, touch.off("f", 'q'), 0f) // never too far
    }
}
