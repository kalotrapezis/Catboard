package com.kalotrapezis.catboard

import org.junit.Assert.assertEquals
import org.junit.Test

class ContextWordsTest {
    private val urls = linkedMapOf("youtube.com" to 0, "google.com" to 0, "https://www.youlearn.ai" to 0, "gmail.com" to 3, "yahoo.com" to 1)

    @Test fun prefixFindsValuesMostUsedFirst() = assertEquals(listOf("yahoo.com", "youtube.com"), contextMatch(urls, "y", 2))
    @Test fun schemeAndWwwAreIgnored() = assertEquals(listOf("https://www.youlearn.ai"), contextMatch(urls, "youl", 3))
    @Test fun emptyFieldShowsTheMostUsed() = assertEquals(listOf("gmail.com", "yahoo.com", "youtube.com"), contextMatch(urls, "", 3))
    @Test fun whatIsAlreadyTypedIsNotOffered() = assertEquals(emptyList<String>(), contextMatch(urls, "gmail.com", 3))
    @Test fun caseDoesNotMatter() = assertEquals(listOf("youtube.com"), contextMatch(urls, "YOUT", 3))

    @Test fun pairsStayInTheirSentence() {
        assertEquals("καλή χρονιά", lastPair("Σου εύχομαι Καλή χρονιά. ")); assertEquals("γεια Άννα", lastPair("Γεια Άννα "))
        assertEquals(null, lastPair("Ναι. Όχι ")); assertEquals(null, lastPair("Ναι "))
    }
    @Test fun nextWordsMostWrittenFirst() =
        assertEquals(listOf("χρονιά", "μέρα"), nextWords(linkedMapOf("καλή μέρα" to 1, "καλή χρονιά" to 4, "καλήν ώρα" to 9), "Καλή"))
}
