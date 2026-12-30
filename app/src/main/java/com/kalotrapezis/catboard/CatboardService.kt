package com.kalotrapezis.catboard

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout

/** The keyboard: typing (KeyboardView) or voice (VoicePanel), one at a time. */
class CatboardService : InputMethodService(), KeyboardView.Ime {
    private var keyboard: KeyboardView? = null
    private var voice: VoicePanel? = null
    private var picker: Picker? = null
    private val clips = ClipboardManager.OnPrimaryClipChangedListener { keepClip() }

    override fun onCreate() {
        super.onCreate()
        CatLog.init(this)
        getSystemService(ClipboardManager::class.java).addPrimaryClipChangedListener(clips)
        WordStore.load(this)
        ContextWords.load(this)
    }

    override fun onDestroy() {
        getSystemService(ClipboardManager::class.java).removePrimaryClipChangedListener(clips)
        super.onDestroy()
    }

    /** The copied text into the history, unless the app that copied it marked it sensitive (a password manager). */
    private fun keepClip() {
        if (private) return // private: nothing kept
        val clip = runCatching { getSystemService(ClipboardManager::class.java).primaryClip }.getOrNull() ?: return
        if (Build.VERSION.SDK_INT >= 33 && clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) return
        clip.getItemAt(0)?.coerceToText(this)?.toString()?.let { Clips.add(this, it) }
    }
    private var lastSpace = 0L

    private var pill: Pill? = null
    private var floating: Floating? = null
    private var middle: Middle? = null // the split keyboard's
    private var password = false
    private val prefs by lazy { getSharedPreferences("catboard", MODE_PRIVATE) }
    private var incognito = false     // the field asks not to be learnt from: a browser's private tab
    private var plainField = false    // an address, email, number or a field that wants no suggestions
    /** Private (the user, 22 Nov): a plain keyboard, nothing smart, nothing sent. Switched on by hand, or by a private tab. */
    internal val private get() = incognito || prefs.getBoolean("private", false)
    private val smart get() = !private && !password && !plainField

    // suggestions and autocorrect
    // typed "": a swiped word, taken back whole
    private class Fix(val typed: String, val fixed: String, val sep: String, val taps: List<Pt?> = emptyList())
    private var lastFix: Fix? = null  // ⌫ right after an autocorrect puts the typed word back
    private var guess: Suggestion? = null // a swiped word: another picked in its place is not the user's typo
    private var erased: String? = null // the word the user began to take back: what it becomes shows the mistake
    private var current: Suggestion? = null
    private var asked = 0
    private val worker = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    private var softAnyway = false // the pill's keyboard button: the on-screen keyboard over the hardware one, until the field closes

    /** A hardware keyboard is attached and open: the pill instead of the keyboard. */
    private fun hardware() = !softAnyway && prefs.getBoolean("pill", true) && resources.configuration.let {
        it.keyboard == Configuration.KEYBOARD_QWERTY && it.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    }

    /** The small keyboard over the app, as the setting asks, where the screen is tall enough for it (not a phone on its side). */
    private fun floats() = prefs.getString("shape", "full") == "float" && resources.configuration.screenHeightDp >= 480
    /** A half at each edge, for the thumbs: only on a tablet. */
    private fun splits() = prefs.getString("shape", "full") == "split" && resources.configuration.run { smallestScreenWidthDp >= 600 }
    /** How wide the keyboard is, in pixels. */
    val keysWidth get() = resources.displayMetrics.run { if (floating != null) minOf((Floating.WIDTH * density).toInt(), widthPixels) else widthPixels }

    // the pill shows with a hardware keyboard (Android hides keyboards then), but not in a password field; in private too,
    // its voice and cat silent there: hidden in private, nothing came back, not even the on-screen keyboard (the user, 2 Dec)
    override fun onEvaluateInputViewShown() = softAnyway || if (hardware()) !password else super.onEvaluateInputViewShown()
    // Android's own text box over the app, only where the keyboard leaves no room for the app's: a phone on its side, not a tablet
    override fun onEvaluateFullscreenMode() = !softAnyway && !hardware() && resources.configuration.screenHeightDp < 480 && super.onEvaluateFullscreenMode()
    // Android turns down an app's implicit "show" while a hardware keyboard is attached, and then counts the keyboard as shown:
    // no pill, and tapping the field did not bring it back (the user, 2 Dec, the tablet)
    override fun onShowInputRequested(flags: Int, configChange: Boolean) =
        if (hardware()) onEvaluateInputViewShown() else super.onShowInputRequested(flags, configChange)

    override fun onStartInput(attribute: EditorInfo, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        val cls = attribute.inputType and InputType.TYPE_MASK_CLASS
        val variation = attribute.inputType and InputType.TYPE_MASK_VARIATION
        password = cls == InputType.TYPE_CLASS_TEXT && variation in setOf(InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD, InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) ||
            cls == InputType.TYPE_CLASS_NUMBER && variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
        // the flag (Firefox's pages) or "incognito" in privateImeOptions (Tetra's address bar: Compose cannot set the flag)
        incognito = attribute.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0 ||
            attribute.privateImeOptions?.split(',')?.any { it.trim() == "incognito" } == true
        plainField = cls != InputType.TYPE_CLASS_TEXT || attribute.inputType and InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS != 0 ||
            variation in setOf(InputType.TYPE_TEXT_VARIATION_URI, InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS)
        lastFix = null
        if (attribute.inputType != 0) CatLog.i("input ${attribute.packageName} type=0x${Integer.toHexString(attribute.inputType)} password=$password incognito=$incognito plain=$plainField")
        updateInputViewShown()
    }

    /** The pill and the floating keyboard: the app keeps its size and gets every touch outside them. */
    override fun onComputeInsets(outInsets: Insets) {
        super.onComputeInsets(outInsets)
        val p = pill ?: floating ?: return
        val h = window.window?.decorView?.height ?: return
        val top = p.appBottom() ?: h // at the bottom the app is pushed up over the bar; on a side it keeps the whole screen
        outInsets.contentTopInsets = top; outInsets.visibleTopInsets = top
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
        p.touchRegion(outInsets.touchableRegion)
    }

    override fun onCreateInputView(): View {
        voice?.abandon() // the theme or the keyboard changed: the views are made anew
        CatLog.i("view: ${if (hardware()) "pill" else "keyboard"}")
        if (hardware()) {
            keyboard = null; picker = null; middle = null
            val v = VoicePanel(this).also { voice = it }
            window.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            return Pill(this, v).also { pill = it }
        }
        pill = null; floating = null
        window.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, if (floats()) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT)
        val k = KeyboardView(this, this, splits()).also { keyboard = it }
        middle = if (splits()) Middle(this, k) else null
        val v = VoicePanel(this).also { voice = it; it.visibility = View.GONE; it.onMic = { s -> k.micState = s } }
        val p = Picker(this).also { picker = it; it.visibility = View.GONE }
        val frame = FrameLayout(this).apply {
            setBackgroundColor(k.pal.bg)
            addView(k)
            middle?.let { addView(it, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)) }
            addView(p, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, k.fullHeight))
            addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
        if (floats()) return Floating(this, frame).also { floating = it }
        return frame.apply {
            // above the gesture bar, where Android draws it inside the keyboard's window
            setOnApplyWindowInsetsListener { view, insets ->
                // the bar with ˅ and 🌐 Android draws in the keyboard's window counts as tappable, not as navigation (63 vs 126 px)
                val bottom = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.tappableElement()).bottom else 0
                view.setPadding(0, 0, 0, bottom); CatLog.i("keyboard bottom inset $bottom"); insets
            }
        }
    }

    override fun onStartInputView(info: EditorInfo, restarting: Boolean) {
        // Android 15+: no system bar of ˅ and 🌐 under Catboard; it has its own globe and hide (the user, 28 Nov)
        if (Build.VERSION.SDK_INT >= 35) window.window?.insetsController?.hide(WindowInsets.Type.captionBar())
        // the pill's setting or the keyboard's shape changed, or the hardware keyboard was missed
        if (hardware() != (pill != null) || pill == null && (floats() != (floating != null) || splits() != (middle != null))) setInputView(onCreateInputView())
        if (pill != null) { refresh(); return } // the pill is the same in every field
        val cls = info.inputType and InputType.TYPE_MASK_CLASS
        val numbers = cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE || cls == InputType.TYPE_CLASS_DATETIME
        if (!restarting) {
            keyboard?.reset(numbers, password)
            // "start with voice" opens the voice panel, not the mic: nothing is heard until the user taps it
            if (password || numbers || private || !prefs.getBoolean("voiceFirst", false)) showKeyboard() else { CatLog.i("voice first"); show(voice) }
        }
        if (password || private) showKeyboard()
        keyboard?.private = private
        keyboard?.autoCap(caps())
        refresh()
    }

    // --- between words: what usually comes next (the user, 30 Dec: "do more suggestions")
    private var nextChoices: List<String> = emptyList() // in the strip: a pick adds the word
    private var phrases: List<String> = emptyList()     // the AI's, for the text as it is now
    private val askPhrases = Runnable { phrases(asked = false) }

    /** The strip's words, or in the split keyboard its middle's, with [then] after them. */
    private fun offer(words: List<String>, bold: Boolean = false, then: List<Middle.Item> = emptyList()) {
        keyboard?.bold = bold; keyboard?.shown = words.take(3)
        middle?.show(words.mapIndexed { i, w -> Middle.Item(w, strong = bold && i == 0) { pick(i) } } + then)
    }
    private val offered get() = if (middle != null) 12 else 3

    /** The word a new one would follow, in the same sentence; "" at its start. */
    private fun previous(): String = currentInputConnection?.getTextBeforeCursor(100, 0)?.toString().orEmpty()
        .dropLastWhile { it.isLetter() || it in "'’" }.let(::lastWord)

    private fun offerNext() {
        nextChoices = if (smart && valueKey == null) WordStore.typing?.next(previous(), offered).orEmpty() else emptyList()
        offer(nextChoices, then = if (middle != null) extras() else emptyList())
    }

    /** In the split keyboard's middle after the words: the AI's phrases, or a way to ask for them, and the pinned texts. */
    private fun extras(): List<Middle.Item> {
        if (private) return listOf(Middle.Item("🔒  " + getString(R.string.private_on), soft = true) {})
        if (!smart) return emptyList()
        fun soft(s: String) = Middle.Item(s, soft = true) { insert(s) }
        return phrases.map(::soft) + Middle.Item(if (phrases.isEmpty()) getString(R.string.phrases) else "✨ ↻", soft = true) { phrases(asked = true) } +
            Clips.all(this).filter { it.pinned }.take(4).map { soft(it.text) }
    }

    /** The AI's phrases for the text so far: when [asked], or by themselves at a pause (a setting: the text is sent each time). */
    private fun phrases(asked: Boolean) {
        val v = voice ?: return
        if (middle == null || !smart || v.listening || middle?.isShown != true) return
        if (!asked && (current != null || currentInputConnection?.getTextBeforeCursor(1, 0).isNullOrEmpty())) return // mid-word, or nothing to go on from
        v.phrases(phrases, quiet = !asked) { p -> phrases = p; if (current == null) offerNext() }
    }

    private fun insert(s: String) {
        val ic = currentInputConnection ?: return
        val b = ic.getTextBeforeCursor(1, 0)
        ic.commitText((if (b.isNullOrEmpty() || b.last().isWhitespace()) "" else " ") + s + " ", 1)
        lastFix = null; lastSpace = 0
        followed()
    }

    /** The pair of words just written, for next time; not a name or an address. */
    private fun followed() { if (smart && valueKey == null) currentInputConnection?.getTextBeforeCursor(100, 0)?.let { ContextWords.follow(it.toString()) } }

    /** The user has now written [right] by hand: if it took the place of a mistake, the mistake is remembered. */
    private fun settled(right: String, wrong: String? = erased) {
        erased = null
        if (wrong == null || !smart || valueKey != null || WordStore.typing?.knows(right) != true || !isMistake(wrong, right)) return
        ContextWords.mistook(wrong, right); WordStore.typing?.unlearn(wrong)
    }

    override fun onFinishInputView(finishingInput: Boolean) {
        softAnyway = false // the next field gets the pill again
        voice?.abandon()
        main.removeCallbacks(askPhrases); phrases = emptyList(); erased = null
        if (pill == null) showKeyboard()
        WordStore.save(this)
        ContextWords.save(this)
        super.onFinishInputView(finishingInput)
    }

    override fun onUpdateSelection(oldSelStart: Int, oldSelEnd: Int, newSelStart: Int, newSelEnd: Int, candidatesStart: Int, candidatesEnd: Int) {
        super.onUpdateSelection(oldSelStart, oldSelEnd, newSelStart, newSelEnd, candidatesStart, candidatesEnd)
        if (candidatesStart < 0) keyboard?.autoCap(caps()) // not while voice is composing
        phrases = emptyList() // they were for the text before
        refresh()
        main.removeCallbacks(askPhrases)
        if (middle != null && prefs.getBoolean("autoPhrases", false)) main.postDelayed(askPhrases, 1200)
    }

    /** The word just before the cursor, when the cursor is at its end and nothing is selected. */
    private fun word(): String {
        val ic = currentInputConnection ?: return ""
        if (!ic.getSelectedText(0).isNullOrEmpty()) return ""
        if (ic.getTextAfterCursor(1, 0)?.firstOrNull()?.isLetter() == true) return ""
        val t = ic.getTextBeforeCursor(48, 0)?.toString() ?: return ""
        return t.takeLastWhile { it.isLetter() || it == '\'' || it == '’' }.trimStart('\'', '’')
    }

    // --- remembered values by kind of field (ContextWords): an address bar, a search, a name, an email
    private var valueChoices: List<String>? = null // in the strip instead of words: a pick replaces the whole field
    private val valueKey get() = if (password || private) null else ContextWords.key(currentInputEditorInfo)

    /** The whole field, when it is short enough to be one value. */
    private fun fieldValue(): String? {
        val ic = currentInputConnection ?: return null
        val b = ic.getTextBeforeCursor(200, 0) ?: return null
        return (b.toString() + (ic.getTextAfterCursor(200, 0) ?: "")).takeIf { it.length <= 100 }
    }

    private fun replaceField(value: String) {
        val ic = currentInputConnection ?: return
        val b = ic.getTextBeforeCursor(1000, 0)?.length ?: 0
        val a = ic.getTextAfterCursor(1000, 0)?.length ?: 0
        ic.beginBatchEdit(); ic.deleteSurroundingText(b, a); ic.commitText(value, 1); ic.endBatchEdit()
        valueKey?.let { ContextWords.learn(it, value) }
    }

    /** Enter in a value field: what is in it is remembered for next time. */
    private fun learnValue() { val k = valueKey ?: return; fieldValue()?.let { ContextWords.learn(k, it) } }

    /** An address bar or an app's search seen for the first time: the AI's common values, asked once, from the field's kind and app only. */
    private fun seed(key: String) {
        val ai = Brain.chosen(prefs) ?: return
        ContextWords.asking(key)
        val langs = listOfNotNull("Greek".takeIf { prefs.getBoolean("langEl", true) }, "English".takeIf { prefs.getBoolean("langEn", false) }).joinToString(" and ")
        Thread({
            runCatching { ai.seed(key, langs) }
                .onSuccess { v -> main.post { ContextWords.addSeeds(key, v); CatLog.i("seeded $key: ${v.size}"); refresh() } }
                .onFailure { CatLog.e("seed $key", it) }
        }, "catboard-seed").start()
    }

    /** The strip for the word being typed, worked out off the main thread; an answer for an older word is dropped. */
    private fun refresh() {
        val k = keyboard
        val p = voice?.takeIf { pill != null }
        if (k == null && p == null) return
        valueKey?.let { vk -> // a value field: its remembered values, from the first letter, before any word suggestion
            if (ContextWords.needsSeed(vk)) seed(vk)
            val m = fieldValue()?.let { ContextWords.suggest(vk, it, if (p != null) 5 else offered) }.orEmpty()
            if (m.isNotEmpty()) {
                valueChoices = m; current = null
                offer(m)
                p?.typing(m.map { Bubble(it, local = true, whole = true) })
                return
            }
        }
        valueChoices = null
        val typing = WordStore.typing
        val w = if (smart && typing != null) word() else ""
        if (w.isEmpty()) {
            current = null; offerNext()
            // between words in the pill: punctuation, which a hardware keyboard makes awkward in Greek
            p?.typing(if (smart) PUNCTUATION.map { Bubble(it, local = true) } else emptyList())
            return
        }
        if (current?.word == w) return
        val n = ++asked
        val follow = if (valueKey == null) typing!!.next(previous(), 40) else emptyList() // here: the user's pairs are the main thread's
        val meant = ContextWords.meant(w)
        worker.execute {
            val s = typing!!.suggest(w, offered, follow, meant)
            main.post {
                if (n != asked) return@post
                current = s; offer(s.shown, s.autocorrect != null)
                p?.typing(s.shown.filter { it != w }.map { Bubble(it, from = w, local = true) })
            }
        }
    }

    /** A pill chip: punctuation goes in after the word (a space before it moves after it), a word replaces the typed one. */
    fun pickTyped(b: Bubble) {
        if (b.whole) { replaceField(b.text); return }
        val ic = currentInputConnection ?: return
        if (b.from == null) {
            val spaced = ic.getTextBeforeCursor(1, 0)?.toString() == " " && b.text in listOf(".", ",", ";", "!", "?", "…", ":", "»")
            ic.beginBatchEdit()
            if (spaced) ic.deleteSurroundingText(1, 0)
            ic.commitText(if (b.text == "«") b.text else b.text + " ", 1)
            ic.endBatchEdit()
            return
        }
        if (word() != b.from) return
        ic.beginBatchEdit(); ic.deleteSurroundingText(b.from.length, 0); ic.commitText(b.text + " ", 1); ic.endBatchEdit()
        settled(b.text, b.from)
        WordStore.typing?.used(b.text)
    }

    override fun pick(i: Int) {
        valueChoices?.let { vc -> vc.getOrNull(i)?.let(::replaceField); return }
        val s = current ?: run { nextChoices.getOrNull(i)?.let { insert(it); if (valueKey == null) WordStore.typing?.used(it) }; return }
        val choice = s.shown.getOrNull(i) ?: return
        val ic = currentInputConnection ?: return
        if (word() != s.word) return
        ic.beginBatchEdit(); ic.deleteSurroundingText(s.word.length, 0); ic.commitText("$choice ", 1); ic.endBatchEdit()
        WordStore.typing?.let { if (choice == s.word) it.learn(choice) else it.used(choice) } // the typed word picked: keep it
        if (choice == s.word) ContextWords.meantIt(choice)
        settled(choice, erased ?: s.word.takeIf { s !== guess })
        keyboard?.landed(keyboard?.taken().orEmpty(), s.word, choice)
        lastFix = null; lastSpace = 0
        followed()
    }

    override fun swipes() = smart

    /** A swiped word goes in, a space before it if it needs one; the strip offers the others, and ⌫ at once takes it all back. */
    override fun swipe(path: List<Pt>, keys: Map<Char, Pt>, like: String) {
        val ic = currentInputConnection ?: return
        val typing = WordStore.typing
        if (typing == null) { // a few seconds after the keyboard starts
            CatLog.i("swipe: words not loaded yet")
            android.widget.Toast.makeText(this, R.string.words_loading, android.widget.Toast.LENGTH_SHORT).show(); return
        }
        val began = SystemClock.uptimeMillis()
        val words = typing.swiped(path, keys)
        CatLog.i("swipe: ${path.size} points, ${words.size} words, ${SystemClock.uptimeMillis() - began} ms")
        if (words.isEmpty()) return
        var form = like
        val before = ic.getTextBeforeCursor(1, 0)?.lastOrNull()
        if (before != null && (before.isLetterOrDigit() || before in ".,;:!?…)»")) {
            text(" ") // as if typed: the word before it is corrected and counted
            if (form == "aa" && caps()) form = "Aa" // the space began a sentence
        }
        val shown = words.map { Typing.cased(it, form) }
        ic.commitText(shown[0], 1)
        lastFix = Fix("", shown[0], ""); lastSpace = 0
        asked++ // an answer on its way is for an older word
        valueChoices = null; current = Suggestion(shown[0], shown, null).also { guess = it }
        offer(shown)
    }

    override fun privacy() {
        val on = !prefs.getBoolean("private", false)
        prefs.edit().putBoolean("private", on).apply()
        if (incognito && !on) android.widget.Toast.makeText(this, R.string.private_tab, android.widget.Toast.LENGTH_SHORT).show()
        keyboard?.private = private; current = null; phrases = emptyList(); refresh()
    }

    /** The cat: selected text is a typed request, answered in its place; else the voice panel listens for one. */
    override fun cat() {
        CatLog.i("tap: cat")
        if (private) return
        val k = keyboard ?: return
        val sel = currentInputConnection?.getSelectedText(0)?.toString()
        if (!sel.isNullOrBlank()) { k.catBusy = true; voice?.ask(sel) { k.catBusy = false } }
        else { show(voice); voice?.ask() }
    }

    override fun aiFix() {
        val k = keyboard ?: return
        if (private) return
        k.aiBusy = true
        voice?.aiFix { k.aiBusy = false } ?: run { k.aiBusy = false }
    }

    private fun caps(): Boolean {
        val type = currentInputEditorInfo?.inputType ?: return false
        return type != 0 && (currentInputConnection?.getCursorCapsMode(type) ?: 0) != 0
    }

    override fun text(s: String) {
        val ic = currentInputConnection ?: return
        lastFix?.let { keyboard?.landed(it.taps, it.typed, it.fixed) } // not taken back at once: it was right
        lastFix = null
        // a word ends: corrected if it is not a word and something likely is (⌫ at once puts it back), else counted
        if (smart && s.length == 1 && s[0] in " .,;:!?…") {
            val w = word()
            val typing = WordStore.typing
            val taps = keyboard?.taken().orEmpty()
            if (w.isNotEmpty() && typing != null) {
                val sug = current?.takeIf { it.word == w } ?: typing.suggest(w, meant = ContextWords.meant(w))
                val fix = sug.autocorrect
                if (fix != null && fix != w && prefs.getBoolean("autocorrect", true)) {
                    ic.beginBatchEdit(); ic.deleteSurroundingText(w.length, 0); ic.commitText(fix, 1); ic.endBatchEdit()
                    typing.used(fix)
                    lastFix = Fix(w, fix, s, taps)
                    settled(fix)
                } else { settled(w); keyboard?.landed(taps, w, w); typing.used(w) }
            }
            erased = null
        }
        val ended = smart && s.length == 1 && s[0] in " .,;:!?…" && word().isNotEmpty()
        val fixed = lastFix
        if (s == " ") { // two spaces after a word: a full stop, as Gboard
            val now = SystemClock.uptimeMillis()
            val b = ic.getTextBeforeCursor(2, 0)
            if (now - lastSpace < 500 && b != null && b.length == 2 && b[1] == ' ' && b[0].isLetterOrDigit()) {
                ic.deleteSurroundingText(1, 0); ic.commitText(". ", 1); lastSpace = 0; return
            }
            lastSpace = now
        }
        ic.commitText(s, 1)
        lastFix = fixed
        if (ended) followed()
    }

    override fun delete() {
        val f = lastFix
        lastFix = null
        val ic = currentInputConnection
        if (f != null && ic != null && ic.getTextBeforeCursor(f.fixed.length + f.sep.length, 0)?.toString() == f.fixed + f.sep) {
            ic.beginBatchEdit(); ic.deleteSurroundingText(f.fixed.length + f.sep.length, 0); ic.commitText(f.typed, 1); ic.endBatchEdit()
            if (f.typed.isEmpty()) CatLog.i("swipe: taken back") else { WordStore.typing?.learn(f.typed); ContextWords.meantIt(f.typed) } // the user meant it: never corrected again
            return
        }
        if (smart) word().let { w -> if (w.isEmpty()) erased = null else if (erased == null) erased = w }
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    override fun enter() {
        learnValue()
        settled(word()); keyboard?.taken()
        val options = currentInputEditorInfo?.imeOptions ?: 0
        val action = options and EditorInfo.IME_MASK_ACTION
        if (options and EditorInfo.IME_FLAG_NO_ENTER_ACTION == 0 && action != EditorInfo.IME_ACTION_NONE && action != EditorInfo.IME_ACTION_UNSPECIFIED)
            currentInputConnection?.performEditorAction(action)
        else sendKeyChar('\n')
    }

    override fun cursor(right: Boolean) = sendDownUpKeyEvents(if (right) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT)

    /** The keyboard's mic dictates in place: the keyboard stays, the mic turns blue then green (the user, 28 Nov). */
    override fun voice() {
        CatLog.i("tap: mic")
        if (private) return
        val v = voice ?: return
        if (v.listening) v.stop() else v.start()
    }
    /** A long press on the keyboard's mic: the voice panel, listening (already listening: it carries on there). */
    override fun voicePanel() {
        CatLog.i("long press: mic, voice panel")
        if (private) return
        show(voice)
        voice?.let { if (!it.listening) it.start() }
    }

    override fun clipboard() { keepClip(); picker?.clips(); show(picker) }
    override fun emoji() { picker?.emoji(); show(picker) }

    /** From the pill: the on-screen keyboard, though a hardware one is attached. */
    fun softKeyboard() {
        CatLog.i("on-screen keyboard from the pill")
        softAnyway = true
        setInputView(onCreateInputView())
        currentInputEditorInfo?.let { onStartInputView(it, false) }
        updateInputViewShown()
    }

    fun showKeyboard() {
        if (voice?.visibility == View.VISIBLE) voice?.stop()
        show(keyboard)
    }

    private fun show(view: View?) = listOf(keyboard, voice, picker).forEach { it?.visibility = if (it === view) View.VISIBLE else View.GONE }.also { middle?.visibility = keyboard?.visibility ?: View.GONE }

    override fun settings() = startActivity(Intent(this, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    override fun hide() = requestHideSelf(0)

    override fun pickIme() = getSystemService(InputMethodManager::class.java).showInputMethodPicker()

    /**
     * Ctrl+Space, Meta+Space or the language key on a hardware keyboard: Catboard's own Greek ⇄ English, which Android
     * otherwise answers by moving to the next keyboard app (Gboard).
     */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        // Enter on a hardware keyboard: the address or search typed is remembered (the key still goes to the app)
        if ((keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) && event.repeatCount == 0) learnValue()
        // typing on the hardware keyboard after the keyboard was hidden: the pill comes back (the key still goes to the app)
        if (!isInputViewShown && hardware() && event.isPrintingKey && (currentInputEditorInfo?.inputType ?: 0) != 0) requestShowSelf(0)
        val combo = keyCode == KeyEvent.KEYCODE_SPACE && (event.isCtrlPressed || event.isMetaPressed)
        if (keyCode != KeyEvent.KEYCODE_LANGUAGE_SWITCH && !combo) return super.onKeyDown(keyCode, event)
        if (event.repeatCount == 0) nextLanguage()
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        keyCode == KeyEvent.KEYCODE_LANGUAGE_SWITCH || keyCode == KeyEvent.KEYCODE_SPACE && (event.isCtrlPressed || event.isMetaPressed) || super.onKeyUp(keyCode, event)

    private fun nextLanguage() {
        val imm = getSystemService(InputMethodManager::class.java)
        val me = imm.inputMethodList.firstOrNull { it.packageName == packageName } ?: return
        val subtypes = (0 until me.subtypeCount).map(me::getSubtypeAt)
        if (subtypes.isEmpty()) return
        val now = subtypes.indexOfFirst { it == imm.currentInputMethodSubtype }
        switchInputMethod(me.id, subtypes[(now + 1).mod(subtypes.size)])
    }

    /** The language changed (Ctrl+Space, or Android's own switcher): the on-screen layout follows, and says so. */
    override fun onCurrentInputMethodSubtypeChanged(subtype: android.view.inputmethod.InputMethodSubtype) {
        super.onCurrentInputMethodSubtypeChanged(subtype)
        val greek = subtype.languageTag.startsWith("el") || subtype.locale.startsWith("el")
        keyboard?.setGreek(greek)
        CatLog.i("subtype ${if (greek) "el" else "en"}")
        android.widget.Toast.makeText(this, if (greek) "Ελληνικά" else "English", android.widget.Toast.LENGTH_SHORT).show()
    }
}

/** The words, loaded once in the background (the Greek dictionary is 10 MB), and the user's own, kept in learned.txt. */
object WordStore {
    @Volatile var typing: Typing? = null
        private set
    private val learned = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private var loading = false

    @Synchronized fun load(c: android.content.Context) {
        if (loading) return
        loading = true
        val app = c.applicationContext
        Thread({
            runCatching {
                val began = SystemClock.uptimeMillis()
                java.io.File(app.filesDir, "learned.txt").takeIf { it.isFile }?.forEachLine { l ->
                    l.split('\t').takeIf { it.size == 2 }?.let { (w, n) -> learned[w] = n.toIntOrNull() ?: 1 }
                }
                fun lex(lang: String, dic: String) = Lexicon(
                    Speller(app.assets.open("dictionaries/$dic.aff").readBytes(), app.assets.open("dictionaries/$dic.dic").readBytes(), lang),
                    app.assets.open("freq/$lang.txt").bufferedReader().readLines().asSequence())
                val next = java.util.concurrent.CompletableFuture.supplyAsync { listOf("el", "en").flatMap { app.assets.open("next/$it.txt").bufferedReader().readLines() }.associate { it.substringBefore('\t') to it.substringAfter('\t') } }
                val en = java.util.concurrent.CompletableFuture.supplyAsync { lex("en", "en_US") } // both at once: half the wait
                typing = Typing(lex("el", "el_GR"), en.get(), learned, next.get()) { ContextWords.next(it) }
                CatLog.i("words loaded in ${SystemClock.uptimeMillis() - began} ms")
            }.onFailure { CatLog.e("words", it) }
        }, "catboard-words").start()
    }

    fun save(c: android.content.Context) {
        val copy = HashMap(learned)
        val file = java.io.File(c.applicationContext.filesDir, "learned.txt")
        Thread { runCatching { file.writeText(copy.entries.joinToString("") { "${it.key}\t${it.value}\n" }) } }.start()
    }
}

private val PUNCTUATION = listOf(".", ",", ";", "!", "?", "«", "»", "…", ":")
