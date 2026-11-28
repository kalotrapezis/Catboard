package com.kalotrapezis.catboard

import android.content.Context
import android.content.res.Configuration
import android.os.Build

/** A key: [text] goes into the field; a negative [code] is one of the keys below; [alts] open on a long press. */
class Key(val text: String, val code: Int = 0, val w: Float = 1f, val alts: String = "") {
    val fn get() = code < 0 && code != ENTER

    companion object {
        const val SHIFT = -1; const val DEL = -2; const val SYM = -3; const val LANG = -4
        const val ENTER = -5; const val MORE = -6; const val ABC = -7; const val SPACE = 32
    }
}

/** Gboard's layouts: 10 units a row, shorter rows centred. */
object Layouts {
    private const val DIGITS = "1234567890"
    private fun row(chars: String, alts: Map<Char, String> = emptyMap()) = chars.map { Key(it.toString(), alts = alts[it] ?: "") }
    /** The top row: its digit on a long press, after any accented letters. */
    private fun top(chars: String, alts: Map<Char, String> = emptyMap()) =
        chars.mapIndexed { i, c -> Key(c.toString(), alts = (alts[c] ?: "") + DIGITS[i]) }

    private val shift = Key("", Key.SHIFT, 1.5f)
    private val del = Key("", Key.DEL, 1.5f)
    private fun bottom(left: Key) = listOf(left, Key(","), Key("", Key.LANG), Key(" ", Key.SPACE, 4f),
        Key(".", alts = "?!,;:'\"-…"), Key("", Key.ENTER, 1.5f))

    private val greekAccents = mapOf('ε' to "έ", 'υ' to "ύϋΰ", 'ι' to "ίϊΐ", 'ο' to "ό", 'α' to "ά", 'η' to "ή", 'ω' to "ώ")

    val digits = row(DIGITS)
    val english = listOf(
        top("qwertyuiop"), row("asdfghjkl"),
        listOf(shift) + row("zxcvbnm") + del,
        bottom(Key("?123", Key.SYM, 1.5f)),
    )
    val greek = listOf(
        top(";ςερτυθιοπ", greekAccents), row("ασδφγηξκλ", greekAccents),
        listOf(shift) + row("ζχψωβνμ", greekAccents) + del,
        bottom(Key("?123", Key.SYM, 1.5f)),
    )
    val symbols = listOf(
        row(DIGITS), row("@#€_&-+()/", mapOf('€' to "$£¥¢")),
        listOf(Key("=\\<", Key.MORE, 1.5f)) + row("*\"':;!?") + del,
        bottom(Key("ABC", Key.ABC, 1.5f)),
    )
    val more = listOf(
        row("~`|•√π÷×¶∆"), row("£¥$¢^°={}\\"),
        listOf(Key("?123", Key.SYM, 1.5f)) + row("%©®™✓[]") + del,
        bottom(Key("ABC", Key.ABC, 1.5f)),
    )
}

/** Gboard's colours: Material You's on Android 12 and later, its own grey and blue before. */
class Palette(private val c: Context) {
    private val dark = c.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
    private val you = Build.VERSION.SDK_INT >= 31
    private fun col(id: Int, fallback: Long) = if (you) c.getColor(id) else fallback.toInt()
    private fun pick(l: Int, lf: Long, d: Int, df: Long) = if (dark) col(d, df) else col(l, lf)

    val bg = pick(android.R.color.system_neutral2_100, 0xFFE8EAED, android.R.color.system_neutral1_900, 0xFF1F1F1F)
    val key = pick(android.R.color.system_neutral1_10, 0xFFFFFFFF, android.R.color.system_neutral1_800, 0xFF3C4043)
    val fn = pick(android.R.color.system_neutral2_200, 0xFFCBCED3, android.R.color.system_neutral2_700, 0xFF5F6368)
    val text = pick(android.R.color.system_neutral1_900, 0xFF202124, android.R.color.system_neutral1_100, 0xFFE8EAED)
    val hint = pick(android.R.color.system_neutral2_600, 0xFF5F6368, android.R.color.system_neutral2_300, 0xFF9AA0A6)
    val accent = pick(android.R.color.system_accent1_600, 0xFF1A73E8, android.R.color.system_accent1_200, 0xFF8AB4F8)
    val onAccent = pick(android.R.color.system_accent1_0, 0xFFFFFFFF, android.R.color.system_accent1_800, 0xFF202124)
    val chip = pick(android.R.color.system_accent2_100, 0xFFD3E3FD, android.R.color.system_accent2_700, 0xFF394457)
    val ready = (if (dark) 0xFF81C995 else 0xFF1E8E3E).toInt() // the mic once Voxtral hears: green, whatever the wallpaper
}
