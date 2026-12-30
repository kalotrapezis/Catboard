package com.kalotrapezis.catboard

import android.Manifest
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.RenderEffect
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Voice typing (the user's sketch, 21 Nov): empty at first; as the user talks, the phrase shows in the panel where the bubbles
 * were (they blur away), breathing while the AI corrects it, and only the corrected phrase goes into the field, so nothing there
 * flickers (the user, 21 Nov). Bubbles of fixes and continuations blur in and out as better ones come. AI fix corrects the field.
 */
@SuppressLint("ViewConstructor")
class VoicePanel(private val svc: CatboardService) : LinearLayout(svc) {
    private val dp = resources.displayMetrics.density
    private val pal = Palette(svc)
    private val prefs = svc.getSharedPreferences("catboard", 0)
    // Greek and English, each a switch; both on: the provider detects and the AI expects them mixed (the user, 21 Nov)
    private var greek = prefs.getBoolean("langEl", true)
    private var english = prefs.getBoolean("langEn", false)
    private val langs get() = listOfNotNull("el".takeIf { greek }, "en".takeIf { english })
    private val languages get() = if (greek && english) "Greek and English, often mixed: English words, names and addresses stay in English"
        else if (english) "English" else "Greek"

    private val status = TextView(svc)
    private val elChip = TextView(svc)
    private val enChip = TextView(svc)
    private val langChip = TextView(svc) // the pill, side and bottom: one button, ΕΛ → EN → both (the user, 23 Nov)
    private val flow = Flow(svc)
    private val fixButton = TextView(svc)
    private val mic = ImageView(svc)
    private val cat = ImageView(svc).apply { setImageResource(R.drawable.cat) }

    private var live: Ears? = null
    private val pending = ArrayDeque<String>() // phrases heard, waiting for their correction, in order
    private var partial = ""                   // the phrase being heard now
    private val liveText = TextView(svc)       // the phrase as heard, until its correction goes into the field
    private var liveShown = false
    private var pulse: ValueAnimator? = null
    private var gen = 0                        // a new field drops the answers meant for the old one
    private var fixing = false
    private val heardLog = ArrayDeque<String>() // the last phrases as they were heard, for AI fix to recover lost words
    private var enterAfter = false
    private var asking = false                 // the next phrase is a request to the cat, not dictation             // Enter was pressed while a phrase was still being corrected
    private val exec = EXEC
    private val main = Handler(Looper.getMainLooper())

    private val eraser = ImageView(svc)
    private val enterButton = ImageView(svc)
    private val emojiToggle = TextView(svc)
    // in the pill: the on-screen keyboard over the hardware one
    private val kbButton = iconButton(R.drawable.keyboard) { if (mode == Mode.FULL) svc.showKeyboard() else svc.softKeyboard() }
    private val gearButton = iconButton(R.drawable.settings) { svc.settings() }
    private val hideButton = iconButton(R.drawable.hide) { svc.requestHideSelf(0) } // the pill away until the next field

    /** Full: in the keyboard's place. Bar and side: the floating pill with a hardware keyboard (the user, 21 Nov), at the bottom with bubbles or slim on a side. */
    enum class Mode { FULL, BAR, SIDE }
    var mode = Mode.FULL
        private set
    /** The mic's state for the keyboard's own mic: 0 off, 1 connecting, 2 heard. */
    var onMic: ((Int) -> Unit)? = null
    val listening get() = live != null
    /** The pill drags by the cat. */
    var onDrag: ((android.view.MotionEvent) -> Unit)? = null

    init {
        for (chip in listOf(elChip, enChip)) chip.apply {
            textSize = 13f; gravity = Gravity.CENTER; setPadding(px(12), px(4), px(12), px(4))
            setOnClickListener { setLang(if (chip === elChip) !greek else greek, if (chip === enChip) !english else english) }
        }
        langChip.apply {
            textSize = 13f; gravity = Gravity.CENTER; setPadding(px(8), px(4), px(8), px(4))
            setOnClickListener { if (greek && english) setLang(true, false) else if (greek) setLang(false, true) else setLang(true, true) }
        }
        langStyle()
        status.apply {
            setTextColor(pal.hint); textSize = 12f; maxLines = 2; ellipsize = TextUtils.TruncateAt.START
            setPadding(px(10), 0, px(6), 0)
        }
        emojiToggle.apply { // the AI may put emoji in its bubbles
            text = "😊"; textSize = 18f; gravity = Gravity.CENTER; contentDescription = svc.getString(R.string.ai_emoji)
            alpha = if (prefs.getBoolean("aiEmoji", false)) 1f else 0.35f
            setOnClickListener { val on = !prefs.getBoolean("aiEmoji", false); prefs.edit().putBoolean("aiEmoji", on).apply(); alpha = if (on) 1f else 0.35f }
        }
        liveText.apply {
            // the user, 28 Nov: a long phrase showed only its start; now it follows the newest words, and a finger scrolls it back
            setTextColor(pal.text); textSize = 18f; movementMethod = android.text.method.ScrollingMovementMethod(); isVerticalScrollBarEnabled = true
            gravity = Gravity.CENTER_VERTICAL; setPadding(px(6), 0, px(6), 0); alpha = 0f; visibility = View.INVISIBLE
        }
        fixButton.apply {
            text = svc.getString(R.string.ai_fix); setTextColor(pal.accent); textSize = 14f; gravity = Gravity.CENTER
            setPadding(px(14), px(6), px(14), px(6))
            background = GradientDrawable().apply { cornerRadius = 20 * dp; setStroke(px(2), pal.accent) }
            setOnClickListener { aiFix() }
        }
        enterButton.apply { // Enter: after the phrase on its way has landed
            setImageResource(R.drawable.enter); setColorFilter(pal.onAccent); scaleType = ImageView.ScaleType.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.accent) }
            contentDescription = "Enter"
            setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); enter() }
        }
        eraser.apply { // a tap takes the last word, holding keeps erasing
            setImageResource(R.drawable.eraser); setColorFilter(pal.text)
            scaleType = ImageView.ScaleType.FIT_CENTER; setPadding(px(12), px(12), px(12), px(12))
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(pal.fn) }
            contentDescription = "⌫"
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN -> { v.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); eraseWord(); main.postDelayed(erasing, 450) }
                    android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> main.removeCallbacks(erasing)
                }
                true
            }
        }
        mic.apply {
            setImageResource(R.drawable.mic); scaleType = ImageView.ScaleType.CENTER
            setOnClickListener { if (live == null) start() else stop() }
        }
        // the cat: a tap asks it (write this, answer that); in the pill a drag moves the pill
        cat.setOnTouchListener { _, e -> if (mode == Mode.FULL) { if (e.actionMasked == android.view.MotionEvent.ACTION_UP) ask(); true } else { onDrag?.invoke(e); true } }
        micStyle(false)
        arrange(Mode.FULL)
    }

    fun arrange(m: Mode) {
        mode = m
        val leaves = listOf(status, elChip, enChip, langChip, flow, liveText, fixButton, mic, cat, eraser, enterButton, emojiToggle, kbButton, gearButton, hideButton)
        CatLog.i("arrange $m")
        removeAllViews()
        for (v in leaves) (v.parent as? ViewGroup)?.let { it.endViewTransition(v); it.removeView(v) }
        val full = m == Mode.FULL
        elChip.text = "Ελληνικά" // the two chips only in the full panel now; the pill has langChip
        enChip.text = "English"
        fun wrap() = LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        fun stage() = android.widget.FrameLayout(svc).apply { // the bubbles, and the heard phrase over them
            // the bubbles scroll when there are more than fit (the user, 28 Nov)
            addView(android.widget.ScrollView(svc).apply { isVerticalScrollBarEnabled = true; addView(flow) },
                android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(liveText, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        if (full) {
            orientation = VERTICAL; gravity = Gravity.NO_GRAVITY; elevation = 0f
            setBackgroundColor(pal.bg); setPadding(px(8), px(4), px(8), px(8))
            val top = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
            top.addView(kbButton, LayoutParams(px(44), px(40)))
            top.addView(elChip, wrap().apply { rightMargin = px(6) })
            top.addView(enChip, wrap().apply { rightMargin = px(6) })
            top.addView(status, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            top.addView(emojiToggle, LayoutParams(px(40), px(40)))
            top.addView(gearButton, LayoutParams(px(44), px(40)))
            addView(top)
            val body = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
            body.addView(stage(), LayoutParams(0, px(100), 1f))
            val side = LinearLayout(svc).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
            side.addView(LinearLayout(svc).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(fixButton)
                addView(enterButton, LayoutParams(px(44), px(44)).apply { leftMargin = px(8) })
            }, wrap().apply { bottomMargin = px(4) })
            // the eraser beside the microphone, as big; the cat peeks over the microphone, its chin behind it
            side.addView(LinearLayout(svc).apply {
                gravity = Gravity.BOTTOM
                addView(eraser, LayoutParams(px(56), px(56)).apply { rightMargin = px(10); bottomMargin = px(2) })
                addView(android.widget.FrameLayout(svc).apply {
                    addView(cat, android.widget.FrameLayout.LayoutParams(px(56), px(40), Gravity.TOP or Gravity.CENTER_HORIZONTAL))
                    addView(mic, android.widget.FrameLayout.LayoutParams(px(60), px(60), Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
                }, LayoutParams(px(64), px(88)))
            }, wrap())
            body.addView(side, wrap().apply { leftMargin = px(8) })
            addView(body)
            return
        }
        val bar = m == Mode.BAR
        // on a side a floating capsule with a shadow; at the bottom a strip on the system bar (˅ and 🌐), one with it; the cat the handle
        background = if (bar) GradientDrawable().apply { setColor(pal.bg); cornerRadii = floatArrayOf(16 * dp, 16 * dp, 16 * dp, 16 * dp, 0f, 0f, 0f, 0f) }
            else GradientDrawable().apply { cornerRadius = 32 * dp; setColor(pal.bg); setStroke(px(1), pal.fn) }
        elevation = if (bar) 0f else 10 * dp
        orientation = if (bar) HORIZONTAL else VERTICAL
        gravity = if (bar) Gravity.CENTER_VERTICAL else Gravity.CENTER_HORIZONTAL
        setPadding(px(10), px(8), px(10), px(8))
        // a narrow screen (a phone with a keyboard): the bubbles get a row of their own over the controls
        val twoRows = bar && resources.configuration.screenWidthDp < 700
        val row: LinearLayout = if (twoRows) {
            orientation = VERTICAL; gravity = Gravity.NO_GRAVITY
            addView(LinearLayout(svc).apply { // the bubbles, and AI fix beside them
                gravity = Gravity.CENTER_VERTICAL
                addView(stage(), LayoutParams(0, px(44), 1f).apply { rightMargin = px(8) })
                addView(fixButton, LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = px(6) })
            LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }.also { addView(it, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) }
        } else this
        fun gap(v: Int) = wrap().apply { if (bar) rightMargin = px(v) else bottomMargin = px(v) }
        row.addView(cat, LayoutParams(px(42), px(30)).apply { if (bar) rightMargin = px(10) else bottomMargin = px(8) })
        row.addView(langChip, gap(8))
        if (bar) {
            if (twoRows) row.addView(View(svc), LayoutParams(0, 1, 1f))
            else { row.addView(stage(), LayoutParams(0, px(44), 1f).apply { rightMargin = px(8) }); row.addView(fixButton, gap(8)) }
        }
        row.addView(eraser, LayoutParams(px(46), px(46)).apply { if (bar) rightMargin = px(8) else bottomMargin = px(8) })
        row.addView(mic, LayoutParams(px(54), px(54)).apply { if (bar) rightMargin = px(8) else bottomMargin = px(8) })
        row.addView(enterButton, LayoutParams(px(46), px(46)))
        row.addView(kbButton, LayoutParams(px(46), px(40)).apply { if (bar) leftMargin = px(4) else topMargin = px(4) })
        row.addView(hideButton, LayoutParams(px(46), px(40)))
    }

    // --- listening

    fun start() {
        val phone = prefs.getString("voice", "mistral") == "android"
        val wire = Wire.chosen(prefs, langs)
        when {
            svc.private -> say(svc.getString(R.string.private_on)) // the pill in private: nothing heard, nothing sent
            wire == null && !phone -> { CatLog.i("listen: no key"); say(svc.getString(R.string.no_voice_key)) }
            svc.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED -> { CatLog.i("listen: no mic permission"); say(svc.getString(R.string.no_mic)) }
            else -> {
                CatLog.i("listen $langs with ${wire?.name ?: "Android"}")
                // Android hears one language at a time: with both on, Greek
                live = (if (wire == null) AndroidLive(svc, if (greek) "el-GR" else "en-US", ::heard, ::turn, ::level, ::failed, ::ready)
                    else Live(wire, ::heard, ::turn, ::level, ::failed, ::ready)).also { it.start() }
                stillListening()
                status.text = svc.getString(R.string.connecting); micStyle(true) // not say(): no toast in the pill for it
            }
        }
    }

    /** Stops listening; what was heard still gets corrected. */
    fun stop() {
        main.removeCallbacks(quiet)
        val l = live; live = null; micStyle(false)
        say(svc.getString(R.string.paused))
        if (l == null) { if (partial.isNotBlank()) turn(partial); return }
        val g = gen
        l.finish { rest -> // the phrase stays on show until its last words are in
            CatLog.i("stop: ${words(partial)} words shown, ${words(rest)} in the end")
            if (g != gen) return@finish
            partial = ""
            if (rest.isNotBlank()) turn(rest) else showLive()
        }
    }

    private fun words(s: String?) = s?.trim()?.split(Regex("\\s+"))?.count { it.isNotEmpty() } ?: 0

    /** The field is going: stop, and what was not corrected yet goes in as heard, so nothing said is lost. */
    fun abandon() {
        main.removeCallbacks(quiet)
        live?.end(); live = null; micStyle(false)
        val raw = (pending + partial).map { it.trim() }.filter { it.isNotEmpty() }.joinToString(" ")
        if (raw.isNotEmpty()) svc.currentInputConnection?.let { it.commitText(sep(it.getTextBeforeCursor(1, 0), raw) + raw, 1) }
        pending.clear(); partial = ""; enterAfter = false; heardLog.clear(); gen++
        showLive(); show(emptyList())
    }

    private fun setLang(el: Boolean, en: Boolean) {
        if (!el && !en) return // one at least
        greek = el; english = en
        CatLog.i("languages el=$el en=$en")
        prefs.edit().putBoolean("langEl", el).putBoolean("langEn", en).apply()
        langStyle()
        if (live != null) { stop(); start() }
    }

    private fun langStyle() {
        for ((chip, on) in listOf(elChip to greek, enChip to english)) {
            chip.background = round(if (on) pal.accent else pal.fn, 14)
            chip.setTextColor(if (on) pal.onAccent else pal.hint)
        }
        langChip.text = if (greek && english) "ΕΛ\nEN" else if (greek) "ΕΛ" else "EN"
        langChip.background = round(pal.accent, 14); langChip.setTextColor(pal.onAccent)
        langChip.contentDescription = listOfNotNull(svc.getString(R.string.lang_el).takeIf { greek }, svc.getString(R.string.lang_en).takeIf { english }).joinToString(" + ")
    }

    private fun heard(s: String) { partial = s; showLive(); stillListening() }

    private fun turn(raw: String) {
        if (asking) { asking = false; live?.end(); live = null; micStyle(false); partial = ""; askCat(raw, false) {}; return }
        partial = ""
        CatLog.i("heard ${words(raw)} words")
        val context = (listOf(before()) + pending).joinToString(" ").trim()
        pending.addLast(raw); showLive()
        heardLog.addLast(raw); while (heardLog.size > 6) heardLog.removeFirst()
        ask(context, raw)
    }

    private fun level(f: Float) {
        val s = 1f + f * 0.18f
        mic.animate().scaleX(s).scaleY(s).setDuration(110).start()
        cat.animate().translationY(-f * 10 * dp).setDuration(110).start() // the cat perks up as it hears
    }

    /** The provider is listening: the mic goes green, so the user knows to start talking (the user, 23 Nov). */
    private fun ready() {
        if (live == null) return
        CatLog.i("listen: ready")
        say(svc.getString(R.string.speak)); micStyle(true, ready = true)
    }

    private fun failed(m: String) { CatLog.e("voice: $m"); live = null; micStyle(false); say(m) }

    // --- the field

    /** The heard phrases in the panel: waiting ones dim and breathing, the one being heard in full colour. */
    private fun showLive() {
        val waiting = pending.joinToString(" ") { it.trim() }.trim()
        val now = partial.trim()
        val s = listOf(waiting, now).filter { it.isNotEmpty() }.joinToString(" ")
        if (s.isEmpty()) {
            if (!liveShown) return
            liveShown = false; pulse?.cancel(); pulse = null
            fade(liveText, false); flow.animate().alpha(1f).setDuration(300).start()
            return
        }
        liveText.text = android.text.SpannableString(s).apply {
            if (waiting.isNotEmpty()) setSpan(android.text.style.ForegroundColorSpan(pal.hint), 0, waiting.length, 0)
        }
        liveText.post(::liveToEnd)
        if (!liveShown) { liveShown = true; liveText.visibility = View.VISIBLE; fade(liveText, true); flow.animate().alpha(0f).setDuration(200).start() }
        if (now.isEmpty() && pulse == null) pulse = ValueAnimator.ofFloat(1f, 0.45f).apply { // the few hundred ms of correcting
            duration = 600; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; startDelay = 380
            addUpdateListener { liveText.alpha = it.animatedValue as Float }
            start()
        } else if (now.isNotEmpty()) { pulse?.cancel(); pulse = null; if (liveShown) liveText.alpha = 1f }
    }

    /** The heard phrase scrolled to its newest words. */
    private fun liveToEnd() {
        val l = liveText.layout ?: return
        liveText.scrollTo(0, maxOf(0, l.height - (liveText.height - liveText.totalPaddingTop - liveText.totalPaddingBottom)))
    }

    private fun before(): String = svc.currentInputConnection?.getTextBeforeCursor(1500, 0)?.toString() ?: ""

    /** A search, address, email or name field: one value, which a bubble replaces. */
    private fun wholeValue(): Boolean {
        val info = svc.currentInputEditorInfo ?: return false
        val v = info.inputType and android.text.InputType.TYPE_MASK_VARIATION
        val action = info.imeOptions and android.view.inputmethod.EditorInfo.IME_MASK_ACTION
        return action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH || action == android.view.inputmethod.EditorInfo.IME_ACTION_GO ||
            v in setOf(android.text.InputType.TYPE_TEXT_VARIATION_URI, android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
                android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS, android.text.InputType.TYPE_TEXT_VARIATION_PERSON_NAME)
    }

    /** What kind of field the text goes to, for the AI: no full stop in a search box (the user, 21 Nov). */
    private fun field(): String {
        val info = svc.currentInputEditorInfo ?: return ""
        val v = info.inputType and android.text.InputType.TYPE_MASK_VARIATION
        val action = info.imeOptions and android.view.inputmethod.EditorInfo.IME_MASK_ACTION
        val multi = info.inputType and android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0
        val kind = when {
            action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH -> "search box"
            v == android.text.InputType.TYPE_TEXT_VARIATION_URI -> "web address or search bar"
            v == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS || v == android.text.InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS -> "email address"
            v == android.text.InputType.TYPE_TEXT_VARIATION_EMAIL_SUBJECT -> "email subject"
            v == android.text.InputType.TYPE_TEXT_VARIATION_PERSON_NAME -> "a person's name"
            v == android.text.InputType.TYPE_TEXT_VARIATION_POSTAL_ADDRESS -> "postal address"
            v == android.text.InputType.TYPE_TEXT_VARIATION_SHORT_MESSAGE || action == android.view.inputmethod.EditorInfo.IME_ACTION_SEND -> "chat message"
            v == android.text.InputType.TYPE_TEXT_VARIATION_LONG_MESSAGE -> "email or long message"
            action == android.view.inputmethod.EditorInfo.IME_ACTION_GO -> "address or command field"
            multi -> "multi-line text"
            else -> "single-line field"
        }
        return listOfNotNull(kind, info.hintText?.toString()?.takeIf { it.isNotBlank() }?.let { "hint \"$it\"" }, "app ${info.packageName}").joinToString(", ")
    }

    private fun sep(prev: CharSequence?, next: String) =
        if (prev.isNullOrEmpty() || prev.last().isWhitespace() || next.firstOrNull()?.let { it in ".,;:!?…)" } == true) "" else " "

    /** Corrects [raw] (null: only new bubbles for the text as it is) on the one worker, so answers come back in order. */
    private fun ask(context: String, raw: String?, avoid: List<String> = emptyList()) {
        // no AI chosen: the phrase goes in as heard
        val ai = Brain.chosen(prefs) ?: run { if (raw != null) answered(raw, Result.success(Polished(raw, emptyList()))); return }
        val g = gen
        val emoji = prefs.getBoolean("aiEmoji", false)
        val field = field()
        val languages = languages
        exec.execute {
            val r = runCatching { ai.polish(context, raw.orEmpty(), ScreenText.read(), emoji, field, languages, avoid) }
            main.post { if (g == gen) answered(raw, r) }
        }
    }

    private fun answered(raw: String?, r: Result<Polished>) {
        r.exceptionOrNull()?.let { CatLog.e("polish", it); say(it.message ?: "AI") }
        val p = r.getOrNull()
        if (raw != null) {
            pending.removeFirstOrNull()
            val text = p?.text ?: raw // offline or refused: the phrase as heard
            CatLog.i("polished ${words(raw)} → ${words(text)} words${if (p == null) " (as heard: the AI failed)" else ""}")
            svc.currentInputConnection?.let { ic -> if (text.isNotBlank()) ic.commitText(sep(ic.getTextBeforeCursor(1, 0), text) + text, 1) }
            // an address or search: once the app shows its own suggestions for what landed, bubbles again with them on screen
            if (text.isNotBlank() && wholeValue() && ScreenText.on) { val g = gen; main.postDelayed({ if (g == gen && pending.isEmpty()) ask(before(), null) }, 700) }
        }
        if (p != null && (p.bubbles.isNotEmpty() || raw != null)) show(if (p.bubbles.isEmpty()) p.bubbles else p.bubbles + MORE)
        showLive()
        if (enterAfter && pending.isEmpty()) { enterAfter = false; svc.enter() } // the phrase fades out as it lands in the field, the bubbles blur back in
    }

    /** The pill while typing on a hardware keyboard, the mic off: the typed word's suggestions, or punctuation between words. */
    fun typing(bubbles: List<Bubble>) {
        if (mode != Mode.BAR || live != null || pending.isNotEmpty() || liveShown) return
        show(bubbles)
    }

    private fun tap(b: Bubble) {
        if (b === MORE) { // other bubbles than these (the user, 28 Nov)
            val shown = flow.children().mapNotNull { (it.tag as? Bubble)?.takeIf { t -> t !== MORE }?.text }
            CatLog.i("more bubbles, ${shown.size} shown")
            flow.children().firstOrNull { it.tag === MORE }?.let(::fadeOut)
            ask(before(), null, shown); return
        }
        if (b.local) { svc.pickTyped(b); return }
        if (pending.isNotEmpty()) return // a phrase is still on its way and would land after the bubble
        val ic = svc.currentInputConnection ?: return
        if (b.from != null) {
            val t = ic.getTextBeforeCursor(1500, 0)?.toString() ?: return
            val i = t.lastIndexOf(b.from).takeIf { it >= 0 } ?: return
            ic.beginBatchEdit()
            ic.deleteSurroundingText(t.length - i, 0)
            ic.commitText(b.text + t.substring(i + b.from.length), 1)
            ic.endBatchEdit()
        } else if (wholeValue()) { // a search or address field: the bubble is the whole value
            val before = ic.getTextBeforeCursor(4000, 0)?.length ?: 0
            val after = ic.getTextAfterCursor(4000, 0)?.length ?: 0
            ic.beginBatchEdit(); ic.deleteSurroundingText(before, after); ic.commitText(b.text, 1); ic.endBatchEdit()
        } else ic.commitText(sep(ic.getTextBeforeCursor(1, 0), b.text) + b.text, 1)
        flow.children().firstOrNull { it.tag == b }?.let(::fadeOut)
        ask(before(), null)
    }

    /** The cat: [typed] (the selected text) is the request, else the next phrase said is. */
    fun ask(typed: String? = null, done: () -> Unit = {}) {
        if (svc.private) { say(svc.getString(R.string.private_on)); done(); return }
        if (typed != null) { askCat(typed, true, done); return }
        if (Brain.chosen(prefs) == null) { say(svc.getString(R.string.no_ai)); done(); return } // before listening for nothing
        asking = true
        if (live == null) start()
        if (live != null) say(svc.getString(R.string.ask_hint)) else asking = false
        done()
    }

    /** The request to the AI (with web search), the answer into the field: over the selection, or at the cursor. */
    private fun askCat(request: String, replace: Boolean, done: () -> Unit) {
        val ai = Brain.chosen(prefs) ?: run { say(svc.getString(R.string.no_ai)); done(); return }
        liveText.text = "🐱  $request"; liveText.post(::liveToEnd)
        if (!liveShown) { liveShown = true; liveText.visibility = View.VISIBLE; fade(liveText, true); flow.animate().alpha(0f).setDuration(200).start() }
        if (pulse == null) pulse = ValueAnimator.ofFloat(1f, 0.45f).apply {
            duration = 600; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE
            addUpdateListener { liveText.alpha = it.animatedValue as Float }; start()
        }
        val g = gen; val context = before(); val field = field(); val languages = languages
        exec.execute {
            val r = runCatching { ai.ask(request, context, field, ScreenText.read(), languages) }
            main.post {
                done()
                if (g == gen) {
                    r.onFailure { CatLog.e("ask", it); say(it.message ?: "AI") }
                    r.getOrNull()?.takeIf { it.isNotBlank() }?.let { answer ->
                        svc.currentInputConnection?.let { ic ->
                            if (replace && !ic.getSelectedText(0).isNullOrEmpty()) ic.commitText(answer, 1)
                            else ic.commitText(sep(ic.getTextBeforeCursor(1, 0), answer) + answer, 1)
                        }
                    }
                }
                showLive() // nothing pending: the request fades out as the answer lands
            }
        }
    }

    /** Enter now, or once the phrases still being corrected are in the field, so a half sentence is never sent. */
    private fun enter() {
        val now = (live?.cut() ?: "").ifEmpty { partial.trim() }
        if (now.isNotEmpty()) turn(now) else partial = ""
        if (pending.isEmpty()) svc.enter() else enterAfter = true
    }

    // a minute with nothing heard: the mic stops, so a forgotten one does not drain the battery or the credit
    private val quiet = Runnable { if (live != null) { CatLog.i("listen: a minute of silence, stopping"); stop() } }
    private fun stillListening() { main.removeCallbacks(quiet); main.postDelayed(quiet, 60_000) }

    private val erasing = object : Runnable { override fun run() { eraseWord(); main.postDelayed(this, 250) } }

    /** The selection, else a last punctuation mark on its own ("firefox." → "firefox"), else the last word; with the spaces after. */
    private fun eraseWord() {
        val ic = svc.currentInputConnection ?: return
        if (!ic.getSelectedText(0).isNullOrEmpty()) { ic.commitText("", 1); return }
        val t = ic.getTextBeforeCursor(200, 0)?.toString() ?: return
        val n = erasable(t)
        if (n > 0) ic.deleteSurroundingText(n, 0)
    }

    /** What the user might write next, from the AI, other than [avoid]: for the split keyboard's middle. [quiet]: not asked for, so a failure is not announced. */
    fun phrases(avoid: List<String>, quiet: Boolean, then: (List<String>) -> Unit) {
        val ai = Brain.chosen(prefs) ?: run { if (!quiet) say(svc.getString(R.string.no_ai)); return }
        val context = before(); val emoji = prefs.getBoolean("aiEmoji", false); val field = field(); val languages = languages
        exec.execute {
            val r = runCatching { ai.polish(context, "", ScreenText.read(), emoji, field, languages, avoid) }
            main.post {
                r.onFailure { CatLog.e("phrases", it); if (!quiet) say(it.message ?: "AI") }
                if (before() == context) r.getOrNull()?.bubbles?.filter { it.from == null }?.map { it.text }?.takeIf { it.isNotEmpty() }?.let(then) // typed meanwhile: too late
            }
        }
    }

    fun aiFix(done: () -> Unit = {}) {
        if (svc.private) { say(svc.getString(R.string.private_on)); done(); return }
        if (fixing || pending.isNotEmpty()) { done(); return }
        val ic = svc.currentInputConnection ?: run { done(); return }
        val b = ic.getTextBeforeCursor(4000, 0)?.toString().orEmpty()
        val a = ic.getTextAfterCursor(4000, 0)?.toString().orEmpty()
        if ((b + a).isBlank()) { done(); return }
        val ai = Brain.chosen(prefs) ?: run { say(svc.getString(R.string.no_ai)); done(); return }
        fixing = true; fixButton.alpha = 0.4f
        val g = gen
        val field = field()
        val heard = heardLog.joinToString(" / ")
        exec.execute {
            val r = runCatching { ai.fix(b + a, field, heard, ScreenText.read()) }
            main.post {
                fixing = false; fixButton.alpha = 1f; done()
                if (g != gen) return@post
                r.onFailure { CatLog.e("fix", it); say(it.message ?: "AI") }
                val fixed = r.getOrNull()?.takeIf { it.isNotBlank() } ?: return@post
                val ic2 = svc.currentInputConnection ?: return@post
                // the user typed meanwhile: leave their text alone
                if (ic2.getTextBeforeCursor(4000, 0)?.toString() != b || ic2.getTextAfterCursor(4000, 0)?.toString() != a) return@post
                ic2.beginBatchEdit(); ic2.deleteSurroundingText(b.length, a.length); ic2.commitText(fixed, 1); ic2.endBatchEdit()
            }
        }
    }

    // --- bubbles

    /** The bubbles that stay stay; the old ones blur away, the new ones blur in. */
    private fun show(bubbles: List<Bubble>) {
        val now = flow.children().filter { it.tag !is Leaving }
        now.filter { it.tag !in bubbles }.forEach(::fadeOut)
        val kept = now.map { it.tag }.toSet()
        bubbles.filter { it !in kept }.forEach { b ->
            val chip = TextView(svc).apply {
                tag = b; text = if (b.from != null && !b.local) "✎ ${b.text}" else b.text
                setTextColor(pal.text); textSize = 14f; maxLines = if (mode == Mode.FULL) 2 else 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(px(12), px(7), px(12), px(7))
                background = if (b.from != null && !b.local) GradientDrawable().apply { cornerRadius = 10 * dp; setColor(pal.key); setStroke(px(1), pal.accent) }
                    else round(pal.chip, 10)
                setOnClickListener { tap(b) }
            }
            flow.addView(chip)
            fade(chip, true)
        }
    }

    private val MORE = Bubble("↻")
    private object Leaving
    private fun fadeOut(v: View) { v.tag = Leaving; v.isClickable = false; fade(v, false) }

    private fun fade(v: View, inward: Boolean) {
        ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 380
            addUpdateListener {
                val f = if (inward) it.animatedValue as Float else 1f - it.animatedValue as Float
                v.alpha = f
                if (Build.VERSION.SDK_INT >= 31) {
                    val r = (1f - f) * 10f * dp
                    v.setRenderEffect(if (r < 0.5f) null else RenderEffect.createBlurEffect(r, r, Shader.TileMode.DECAL))
                }
                if (!inward && it.animatedFraction == 1f) { if (v.parent === flow) flow.removeView(v) else v.visibility = View.INVISIBLE }
            }
            start()
        }
    }

    // --- looks

    /** Off; on but still connecting (accent); on and heard (green). */
    private fun micStyle(on: Boolean, ready: Boolean = false) {
        mic.background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(if (ready) pal.ready else if (on) pal.accent else pal.chip) }
        mic.setColorFilter(if (on) pal.onAccent else pal.text)
        onMic?.invoke(if (ready) 2 else if (on) 1 else 0)
        if (!on) { mic.animate().scaleX(1f).scaleY(1f).start(); cat.animate().translationY(0f).start() }
    }

    private fun say(s: String) {
        status.text = s
        if ((status.parent == null || !isShown) && s != svc.getString(R.string.speak) && s != svc.getString(R.string.paused))
            android.widget.Toast.makeText(svc, s, android.widget.Toast.LENGTH_SHORT).show() // the pill has no status line
    }

    private fun iconButton(id: Int, click: () -> Unit) = ImageView(svc).apply {
        setImageResource(id); setColorFilter(pal.hint); scaleType = ImageView.ScaleType.CENTER
        val ripple = TypedValue().also { svc.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, it, true) }
        if (ripple.resourceId != 0) setBackgroundResource(ripple.resourceId)
        setOnClickListener { click() }
    }

    /** Gone from the screen: nothing keeps looping for it (a held eraser, the breathing phrase). */
    override fun onDetachedFromWindow() {
        main.removeCallbacks(erasing); main.removeCallbacks(quiet); pulse?.cancel(); pulse = null
        super.onDetachedFromWindow()
    }

    // one worker for every panel (Android makes a new panel on each theme or keyboard change), one at a time, so corrections land in order
    private companion object { val EXEC = Executors.newSingleThreadExecutor() }

    private fun round(color: Int, radiusDp: Int) = GradientDrawable().apply { cornerRadius = radiusDp * dp; setColor(color) }
    private fun px(v: Int) = (v * dp).toInt()
}

/** Chips in rows, left to right; what does not fit the height is left out until room comes. */
class Flow(c: Context) : ViewGroup(c) {
    private val gap = (6 * c.resources.displayMetrics.density).toInt()
    fun children() = (0 until childCount).map { getChildAt(it) }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        var x = 0; var y = 0; var rowH = 0
        for (v in children()) {
            v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + v.measuredWidth > w) { x = 0; y += rowH + gap; rowH = 0 }
            x += v.measuredWidth + gap; rowH = maxOf(rowH, v.measuredHeight)
        }
        setMeasuredDimension(w, if (MeasureSpec.getMode(heightSpec) == MeasureSpec.EXACTLY) MeasureSpec.getSize(heightSpec) else y + rowH)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var x = 0; var y = 0; var rowH = 0
        for (v in children()) {
            if (x > 0 && x + v.measuredWidth > width) { x = 0; y += rowH + gap; rowH = 0 }
            val fits = y + v.measuredHeight <= height
            v.visibility = if (fits) View.VISIBLE else View.INVISIBLE
            v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
            x += v.measuredWidth + gap; rowH = maxOf(rowH, v.measuredHeight)
        }
    }
}

/** How many characters the eraser takes from the end of [t]: trailing spaces, then one punctuation mark or emoji, else the word. */
internal fun erasable(t: String): Int {
    val trimmed = t.trimEnd()
    if (trimmed.isEmpty()) return t.length
    val spaces = t.length - trimmed.length
    val last = trimmed.codePointBefore(trimmed.length)
    if (!Character.isLetterOrDigit(last)) return spaces + Character.charCount(last)
    return spaces + trimmed.length - (trimmed.indexOfLast { it.isWhitespace() || !it.isLetterOrDigit() && it !in "'’-" } + 1)
}
