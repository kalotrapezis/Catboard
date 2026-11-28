package com.kalotrapezis.catboard

import org.junit.Assert.assertEquals
import org.junit.Test

class EraseTest {
    private fun erase(t: String) = t.dropLast(erasable(t))

    @Test fun punctuationGoesAlone() {
        assertEquals("firefox", erase("firefox."))
        assertEquals("γεια σου", erase("γεια σου; "))
        assertEquals("ok", erase("ok😊"))
    }

    @Test fun thenTheWord() {
        assertEquals("hello ", erase("hello world"))
        assertEquals("hello ", erase("hello world  "))
        assertEquals("", erase("firefox"))
        assertEquals("send the ", erase("send the e-mail"))
        assertEquals("", erase("   "))
    }
}
