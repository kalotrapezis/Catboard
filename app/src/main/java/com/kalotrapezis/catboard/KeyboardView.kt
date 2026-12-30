package com.kalotrapezis.catboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

/**
 * The typing keyboard, drawn on one canvas like Gboard: a strip (settings, microphone) over four rows. A long press opens a
 * key's alternatives (accents, the top row's digit) to slide across; holding ⌫ repeats; sliding on space moves the cursor;
 * a second finger types the first finger's key (rolling). Two taps on shift lock it. A finger that slides from letter to letter
 * writes a word (Swipe), its trail drawn. [split]: a tablet's two halves, one at each edge; the suggestions go between them (Middle).
 */
@SuppressLint("ViewConstructor")
class KeyboardView(context: Context, private val ime: Ime, private val split: Boolean = false) : View(context) {
    interface Ime {
        fun text(s: String); fun delete(); fun enter(); fun cursor(right: Boolean)
        fun voice(); fun settings(); fun pickIme(); fun clipboard(); fun emoji()
        /** May a slide over the letters write a word here (not in private, a password, an address)? */
        fun swipes(): Boolean
        /** The finger's [path] over the letters [keys], in key widths; the word in [like]'s case ("aa", "Aa", "AA"). */
        fun swipe(path: List<Pt>, keys: Map<Char, Pt>, like: String)
        fun pick(i: Int); fun privacy(); fun aiFix(); fun cat(); fun hide(); fun voicePanel()
    }

    private val dp = resources.displayMetrics.density
    // the tools on their own line, the suggestions under them (the user, 22 Nov)
    private val toolsH = 42 * dp
    private val sugH = 42 * dp
    private val stripH = toolsH + if (split) 0f else sugH
    private val rowH = 54 * dp
    private val gap = 3 * dp
    var pal = Palette(context)
    private val prefs = context.getSharedPreferences("catboard", 0)
    private var greek = prefs.getBoolean("greek", true)
    private var page = 0 // 0 letters, 1 symbols, 2 more symbols
    private var shift = 0 // 0 off, 1 the next letter, 2 locked
    private var lastShift = 0L
    var micOn = true
        set(on) { field = on; invalidate() }
    /** Dictating from the keyboard: 0 off, 1 connecting (accent), 2 heard (green). */
    var micState = 0
        set(v) { field = v; invalidate() }

    private class Hit(val key: Key, val rect: RectF)
    private var hits = listOf<Hit>()
    private val mic = RectF()
    private val gear = RectF()
    private val clip = RectF()
    private val emo = RectF()
    private val ai = RectF()
    private val catKey = RectF()
    var catBusy = false
        set(v) { field = v; invalidate() }
    private val lock = RectF()
    private val hide = RectF() // ˅: the keyboard away, as the system bar's ˅ did (the user, 28 Nov)

    /** The strip's words: [shown] (the first in the middle, bold when a space will put it in for the typed word). */
    var shown: List<String> = emptyList()
        set(v) { field = v; invalidate() }
    var bold = false
    /** Private: a plain keyboard, nothing smart, nothing sent; the lock lit. */
    var private = false
        set(v) { field = v; invalidate() }
    var aiBusy = false
        set(v) { field = v; invalidate() }
    // the number row (a setting, as Gboard's): a fifth row of digits over the letters; the other pages' rows grow to the same height
    private var numberRow = prefs.getBoolean("numberRow", false)
    private val keysH get() = (if (numberRow) 5 else 4) * rowH
    val fullHeight get() = (stripH + keysH + 2 * gap).toInt()
    /** Without the tools' line. */
    val keysHeight get() = (fullHeight - toolsH).toInt()
    /** A letter's width; the keys count in it from 0 to 10, in the split keyboard five from each edge. */
    private val unit get() = if (split) half(width, dp) / HALF else width / 10f
    private fun units(x: Float) = when {
        !split -> x / unit
        x < width / 2f -> minOf(x / unit, 5.25f) // a finger over the gap is between the halves, however wide it is
        else -> maxOf(10 - (width - x) / unit, 5.25f)
    }
    /** A key's long-press letters; with the number row its digit is in that row instead. */
    private fun alts(k: Key) = if (numberRow && page == 0) k.alts.filterNot { it.isDigit() } else k.alts

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = 5 * dp; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val touch = context.getSharedPreferences("touch", 0).let { p ->
        Touch({ p.getString(it, null) }) { m -> p.edit().apply { for ((k, v) in m) putString(k, v) }.apply() }
    }
    private val form get() = "${(width / dp).toInt()}${if (split) "s" else ""}"
    private val taps = ArrayList<Pt?>() // where the word's letters were tapped, for [landed]; null: from the long press
    private val sp = resources.displayMetrics.scaledDensity

    override fun onMeasure(widthSpec: Int, heightSpec: Int) =
        setMeasuredDimension(MeasureSpec.getSize(widthSpec), fullHeight)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { CatLog.i("keyboard ${w}x$h, wants $fullHeight, number row $numberRow"); layoutKeys() }

    private fun rows() = when (page) { 1 -> Layouts.symbols; 2 -> Layouts.more; else -> (if (numberRow) listOf(Layouts.digits) else emptyList()) + if (greek) Layouts.greek else Layouts.english }

    private fun layoutKeys() {
        hits = rows().flatMapIndexed { r, row ->
            var x = (10 - row.sumOf { it.w.toDouble() }.toFloat()) / 2
            val h = keysH / rows().size
            val top = stripH + r * h
            row.flatMap { k ->
                val a = x; x += k.w
                fun hit(from: Float, to: Float, right: Boolean) = (if (right) width - 10 * unit else 0f).let { Hit(k, RectF(it + from * unit, top, it + to * unit, top + h)) }
                if (split && k.code == Key.SPACE) listOf(hit(a, 5f, false), hit(5f, x, true)) // a space for each thumb
                else listOf(hit(a, x, split && (a + x) / 2 > 5))
            }
        }
        // six tools from the left, two from the right; on a narrow phone they share the width so none overlap
        val cell = minOf(56 * dp, width / 8f)
        listOf(hide, gear, clip, emo, ai, catKey).forEachIndexed { i, r -> r.set(i * cell, 0f, (i + 1) * cell, toolsH) }
        lock.set(width - 2 * cell, 0f, width - cell, toolsH)
        mic.set(width - cell, 0f, width.toFloat(), toolsH)
        invalidate()
    }

    /** A new field: numbers start on the symbols, a password hides the microphone (nothing typed there goes to the AI). */
    fun reset(numbers: Boolean, password: Boolean) {
        taps.clear()
        page = if (numbers) 1 else 0; shift = 0; micOn = !password
        val row = prefs.getBoolean("numberRow", false)
        if (row != numberRow) { numberRow = row; requestLayout() }
        layoutKeys()
    }

    /** Greek or English letters, as the language switched elsewhere (Ctrl+Space on a hardware keyboard). */
    fun setGreek(on: Boolean) {
        if (on == greek) return
        greek = on; prefs.edit().putBoolean("greek", on).apply()
        if (page == 0) layoutKeys()
    }

    /** The field asks for a capital (a new sentence): shift for one letter, unless locked. */
    fun autoCap(on: Boolean) {
        if (shift == 2 || page != 0) return
        val s = if (on) 1 else 0
        if (s != shift) { shift = s; invalidate() }
    }

    private fun shown(s: String) = if (page == 0 && shift > 0) s.uppercase() else s

    // --- drawing

    override fun onDraw(c: Canvas) {
        c.drawColor(pal.bg)
        icon(c, R.drawable.hide, hide, pal.hint, 26)
        icon(c, R.drawable.settings, gear, pal.hint, 22)
        icon(c, R.drawable.clipboard, clip, pal.hint, 22)
        icon(c, R.drawable.emoji, emo, pal.hint, 22)
        val smart = micOn && !private // the AI and the mic need the internet: not in private, not in a password
        if (smart) icon(c, R.drawable.sparkle, ai, if (aiBusy) pal.fn else pal.hint, 22)
        if (smart) drawables.getOrPut(R.drawable.cat) { context.getDrawable(R.drawable.cat)!!.mutate() }.let { d -> // the cat, in its own blue
            d.setBounds((catKey.centerX() - 15 * dp).toInt(), (catKey.centerY() - 11 * dp).toInt(), (catKey.centerX() + 15 * dp).toInt(), (catKey.centerY() + 11 * dp).toInt())
            d.alpha = if (catBusy) 90 else 255; d.draw(c)
        }
        if (private) { fill.color = pal.accent; c.drawCircle(lock.centerX(), lock.centerY(), 17 * dp, fill) }
        icon(c, R.drawable.lock, lock, if (private) pal.onAccent else pal.hint, 20)
        if (smart) {
            fill.color = when (micState) { 2 -> pal.ready; 1 -> pal.accent; else -> pal.key }
            c.drawCircle(mic.centerX(), mic.centerY(), 18 * dp, fill); icon(c, R.drawable.mic, mic, if (micState > 0) pal.onAccent else pal.text, 22)
        }
        // the suggestions: middle, left, right
        if (!split) {
            val third = width / 3f
            val mid = toolsH + sugH / 2
            if (private) text(c, "🔒  " + context.getString(R.string.private_on), width / 2f, mid, 13f, pal.hint)
            else for ((slot, i) in listOf(1 to 0, 0 to 1, 2 to 2)) {
                val w = shown.getOrNull(i) ?: continue
                label.isFakeBoldText = i == 0 && bold
                text(c, ellipsize(w, third - 16 * dp), third * slot + third / 2, mid, 16f, pal.text)
                label.isFakeBoldText = false
            }
            if (!private && shown.isNotEmpty()) {
                fill.color = pal.fn
                for (x in listOf(third, third * 2)) c.drawRect(x - dp / 2, toolsH + 12 * dp, x + dp / 2, stripH - 12 * dp, fill)
            }
        }
        for (h in hits) {
            val k = h.key
            val r = RectF(h.rect).apply { inset(gap, gap) }
            val dim = k.fn || (k.code == 0 && h.rect.bottom == hits.last().rect.bottom) // Gboard tints the comma and full stop too
            fill.color = when { k.code == Key.ENTER -> pal.accent; h === down -> if (dim) pal.key else pal.fn; dim -> pal.fn; else -> pal.key }
            val radius = if (k.code == Key.ENTER || k.code == Key.SYM || k.code == Key.ABC) r.height() / 2 else 8 * dp
            c.drawRoundRect(r, radius, radius, fill)
            val ink = if (k.code == Key.ENTER) pal.onAccent else pal.text
            when (k.code) {
                Key.SHIFT -> {
                    icon(c, if (shift > 0) R.drawable.shift_on else R.drawable.shift, r, ink, 22)
                    if (shift == 2) { fill.color = ink; c.drawRect(r.centerX() - 7 * dp, r.centerY() + 13 * dp, r.centerX() + 7 * dp, r.centerY() + 15 * dp, fill) }
                }
                Key.DEL -> icon(c, R.drawable.backspace, r, ink, 22)
                Key.ENTER -> icon(c, R.drawable.enter, r, ink, 22)
                Key.LANG -> icon(c, R.drawable.globe, r, ink, 20)
                Key.SPACE -> text(c, if (page != 0) "" else if (greek) "Ελληνικά" else "English", r.centerX(), r.centerY(), 13f, pal.hint)
                else -> {
                    text(c, shown(k.text), r.centerX(), r.centerY(), if (k.text.length > 1) 14f else 22f, ink)
                    // Gboard's small hint: the top row's digit
                    if (alts(k).lastOrNull()?.isDigit() == true && page == 0) text(c, k.alts.last().toString(), r.right - 7 * dp, r.top + 10 * dp, 10f, pal.hint)
                }
            }
        }
        if (swiping) {
            val line = Path().apply { moveTo(trail[0].x, trail[0].y); for (p in trail) lineTo(p.x, p.y) }
            stroke.color = pal.accent; c.drawPath(line, stroke)
            return
        }
        val h = down ?: return
        val p = popup
        if (p != null) {
            fill.color = pal.key; c.drawRoundRect(popRect, 8 * dp, 8 * dp, fill)
            val cell = popRect.width() / p.size
            p.forEachIndexed { i, s ->
                val x = popRect.left + i * cell
                if (i == sel) { fill.color = pal.accent; c.drawRoundRect(x + gap, popRect.top + gap, x + cell - gap, popRect.bottom - gap, 6 * dp, 6 * dp, fill) }
                text(c, s, x + cell / 2, popRect.centerY(), 22f, if (i == sel) pal.onAccent else pal.text)
            }
        } else if (h.key.code == 0) { // the pressed letter, larger, above the finger
            val r = h.rect
            val b = RectF(r.left + gap, r.top - rowH * 1.1f, r.right - gap, r.top + gap)
            if (b.top < 0) b.offset(0f, -b.top)
            fill.color = pal.key; c.drawRoundRect(b, 8 * dp, 8 * dp, fill)
            text(c, shown(h.key.text), b.centerX(), b.centerY(), 30f, pal.text)
        }
    }

    private fun ellipsize(s: String, room: Float): String {
        label.textSize = 16f * sp
        return android.text.TextUtils.ellipsize(s, android.text.TextPaint(label), room, android.text.TextUtils.TruncateAt.END).toString()
    }

    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, color: Int) {
        label.textSize = size * sp; label.color = color
        c.drawText(s, x, y - (label.descent() + label.ascent()) / 2, label)
    }

    private val drawables = HashMap<Int, android.graphics.drawable.Drawable>()
    private fun icon(c: Canvas, id: Int, r: RectF, color: Int, sizeDp: Int) {
        val d = drawables.getOrPut(id) { context.getDrawable(id)!!.mutate() }
        val half = (sizeDp * dp / 2).toInt()
        d.setBounds(r.centerX().toInt() - half, r.centerY().toInt() - half, r.centerX().toInt() + half, r.centerY().toInt() + half)
        d.setTint(color); d.draw(c)
    }

    // --- touch

    private var down: Hit? = null
    private val trail = ArrayList<Pt>() // where the finger went since it landed on a letter, in pixels
    private var swiping = false
    private var pointer = -1
    private var popup: List<String>? = null
    private val popRect = RectF()
    private var sel = 0
    private var spaceX = 0f
    private var dragged = false
    private var stripDown: RectF? = null
    private val slots get() = List(3) { RectF(width / 3f * it, toolsH, width / 3f * (it + 1), stripH) }

    private val repeat = object : Runnable { override fun run() { ime.delete(); postDelayed(this, 50) } }
    // the mic: a tap dictates in place, a long press opens the voice panel (the user, 28 Nov)
    private val micLong = Runnable {
        if (stripDown !== mic) return@Runnable
        stripDown = null; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); ime.voicePanel()
    }
    private val longPress = Runnable {
        val h = down ?: return@Runnable
        if (h.key.code == Key.LANG) { down = null; ime.pickIme() } else openPopup(h)
        invalidate()
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                release() // rolling: the first finger's key goes in as the next one lands
                val x = e.getX(i); val y = e.getY(i)
                if (y < stripH) {
                    stripDown = when {
                        y < toolsH -> listOf(mic, hide, gear, clip, emo, ai, catKey, lock).firstOrNull { it.contains(x, y) && (it !== mic && it !== ai && it !== catKey || micOn && !private) }
                        else -> slots[(x / (width / 3f)).toInt().coerceIn(0, 2)]
                    }
                    if (stripDown === mic) postDelayed(micLong, 400)
                    return true
                }
                keyAt(x, y)?.let { press(it, e.getPointerId(i), x, y) }
            }
            MotionEvent.ACTION_MOVE -> e.findPointerIndex(pointer).takeIf { it >= 0 }?.let { p ->
                for (n in 0 until e.historySize) move(e.getHistoricalX(p, n), e.getHistoricalY(p, n))
                move(e.getX(p), e.getY(p))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                removeCallbacks(micLong)
                stripDown?.let { s ->
                    stripDown = null
                    if (s.contains(e.getX(i), e.getY(i))) when (s) {
                        mic -> ime.voice(); hide -> ime.hide(); clip -> ime.clipboard(); emo -> ime.emoji(); ai -> ime.aiFix(); catKey -> ime.cat(); lock -> ime.privacy(); gear -> ime.settings()
                        else -> if (!private) ime.pick(listOf(1, 0, 2)[slots.indexOf(s)]) // slots left, middle, right → shown 1, 0, 2
                    }
                }
                if (e.getPointerId(i) == pointer) release()
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(micLong); removeCallbacks(repeat); removeCallbacks(longPress); down = null; popup = null; swiping = false; stripDown = null; invalidate() }
        }
        return true
    }

    /** The key meant by a tap at [px], [py]: the nearest, each letter where this user's finger usually lands for it. */
    private fun keyAt(px: Float, py: Float): Hit? {
        val y = (py - touch.off(form, Touch.ALL) * rowH).coerceAtLeast(stripH)
        val row = hits.filter { y >= it.rect.top && y < it.rect.bottom }.ifEmpty { hits.filter { it.rect.bottom == hits.last().rect.bottom } }
        return row.minByOrNull { abs(it.rect.centerX() + (if (page == 0 && letter(it.key)) touch.off(form, it.key.text[0]) * unit else 0f) - px) }
    }

    /** Kept only where words are learnt: not in a password. */
    private fun tapped(p: Pt?) { if (page == 0 && ime.swipes()) taps += p }

    /** The word's taps, once. */
    fun taken(): List<Pt?> = taps.toList().also { taps.clear() }

    /** The word [typed] with [taps] was meant as [meant]: how far from its keys the finger landed. */
    fun landed(taps: List<Pt?>, typed: String, meant: String) {
        if (taps.size != typed.length || page != 0) return
        val aims = Touch.aims(typed, meant) ?: return
        touch.learn(form, taps.zip(aims).mapNotNull { (t, c) ->
            val k = hits.firstOrNull { letter(it.key) && it.key.text[0] == c }?.rect ?: return@mapNotNull null
            if (t == null) null else Triple(c, (t.x - k.centerX()) / unit, (t.y - k.centerY()) / k.height())
        })
    }

    private fun press(h: Hit, id: Int, x: Float, y: Float) {
        down = h; pointer = id; spaceX = x; dragged = false
        if (h.key.code == Key.DEL) taps.removeLastOrNull()
        trail.clear(); trail += Pt(x, y)
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        when {
            h.key.code == Key.DEL -> { ime.delete(); postDelayed(repeat, 400) }
            alts(h.key).isNotEmpty() || h.key.code == Key.LANG -> postDelayed(longPress, 350)
        }
        invalidate()
    }

    private fun openPopup(h: Hit) {
        val p = alts(h.key).map { shown(it.toString()) }
        val cell = unit * 0.9f
        val w = cell * p.size
        val left = (h.rect.centerX() - cell / 2).coerceAtMost(width - w).coerceAtLeast(0f)
        val top = (h.rect.top - rowH * 1.1f).coerceAtLeast(0f)
        popRect.set(left, top, left + w, top + rowH)
        popup = p; sel = 0
    }

    private fun move(x: Float, y: Float) {
        val h = down ?: return
        popup?.let { sel = ((x - popRect.left) / (popRect.width() / it.size)).toInt().coerceIn(0, it.size - 1); invalidate(); return }
        if (page == 0 && letter(h.key)) {
            trail += Pt(x, y)
            // most of a key away: no longer a tap that slipped
            if (!swiping && Swipe.dist(trail[0], trail.last()) > minOf(unit, rowH) * 0.8f && ime.swipes()) { swiping = true; removeCallbacks(longPress) }
            if (swiping) invalidate()
        }
        if (h.key.code == Key.SPACE) {
            val step = 12 * dp
            while (abs(x - spaceX) > step) {
                val right = x > spaceX
                ime.cursor(right); spaceX += if (right) step else -step; dragged = true
            }
        }
    }

    private fun letter(k: Key) = k.code == 0 && k.text[0].isLetter()

    /** The trail and the letters' centres in key widths, each key as tall as on a phone: a tablet's wide ones are matched alike. */
    private fun swiped() {
        val tall = rowH / Swipe.ROW
        val keys = hits.filter { letter(it.key) }.associate { it.key.text[0] to Pt(units(it.rect.centerX()), it.rect.centerY() / tall) }
        ime.swipe(trail.map { Pt(units(it.x), it.y / tall) }, keys, when (shift) { 2 -> "AA"; 1 -> "Aa"; else -> "aa" })
        if (shift == 1) shift = 0
    }

    override fun onDetachedFromWindow() { removeCallbacks(micLong); removeCallbacks(repeat); removeCallbacks(longPress); super.onDetachedFromWindow() }

    private fun release() {
        val h = down ?: return
        removeCallbacks(repeat); removeCallbacks(longPress)
        val p = popup
        val swipe = swiping
        down = null; popup = null; pointer = -1; swiping = false
        when {
            swipe -> { taps.clear(); swiped() }
            p != null -> { if (letter(h.key)) tapped(null); ime.text(p[sel]); if (shift == 1) shift = 0 }
            h.key.code == Key.DEL || (h.key.code == Key.SPACE && dragged) -> {}
            else -> { if (letter(h.key)) tapped(trail[0]); fire(h.key) }
        }
        invalidate()
    }

    private fun fire(k: Key) {
        when (k.code) {
            0 -> { ime.text(shown(k.text)); if (shift == 1) shift = 0 }
            Key.SPACE -> ime.text(" ")
            Key.ENTER -> ime.enter()
            Key.SHIFT -> {
                val now = SystemClock.uptimeMillis()
                shift = if (now - lastShift < 300) 2 else if (shift == 0) 1 else 0
                lastShift = now
            }
            Key.SYM -> { page = 1; layoutKeys() }
            Key.MORE -> { page = 2; layoutKeys() }
            Key.ABC -> { page = 0; layoutKeys() }
            Key.LANG -> { greek = !greek; prefs.edit().putBoolean("greek", greek).apply(); page = 0; layoutKeys() }
        }
    }

    companion object {
        private const val HALF = 5.5f // five letters and the half the middle rows are shifted by
        /** How far a half of the split keyboard reaches from its edge, on a screen [w] wide: a thumb's reach. */
        fun half(w: Int, dp: Float) = minOf(64 * dp, w * 0.068f) * HALF
    }
}
