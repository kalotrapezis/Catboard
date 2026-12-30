package com.kalotrapezis.catboard

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.CompoundButton
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView

/** One page of cards: the steps that make Catboard the keyboard, who hears, who writes and their keys, the keyboard, privacy. */
class SettingsActivity : Activity() {
    private val dp by lazy { resources.displayMetrics.density }
    private val pal by lazy { Palette(this) }
    private val prefs by lazy { getSharedPreferences("catboard", MODE_PRIVATE) }
    /** What depends on a choice or on Android's settings, looked at again after each change and when the page comes back. */
    private val fresh = ArrayList<() -> Unit>()
    private fun update() = fresh.forEach { it() }

    private val voice get() = prefs.getString("voice", "mistral")
    private val ai get() = prefs.getString("ai", Brain.MISTRAL)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(8), px(16), px(32)) }

        col.section(R.string.set_up) {
            step(R.string.enable, R.string.enable_note, { getSystemService(InputMethodManager::class.java).enabledInputMethodList.any { it.packageName == packageName } }) {
                startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
            step(R.string.choose, R.string.choose_note, { Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty().startsWith("$packageName/") }) {
                getSystemService(InputMethodManager::class.java).showInputMethodPicker()
            }
            step(R.string.allow_mic, R.string.allow_mic_note, { checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED }) {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            }
        }
        col.section(R.string.voice_title, R.string.voice_note) {
            choice("voice", "mistral", "mistral", "Mistral", R.string.voice_mistral)
            choice("voice", "mistral", "openai", "OpenAI", R.string.voice_openai)
            choice("voice", "mistral", "eleven", "ElevenLabs", R.string.voice_eleven)
            choice("voice", "mistral", "android", "Android", R.string.voice_android)
        }
        col.section(R.string.ai_title, R.string.ai_note) {
            choice("ai", Brain.MISTRAL, Brain.MISTRAL, "Mistral", R.string.ai_mistral)
            choice("ai", Brain.MISTRAL, Brain.OPENAI, "OpenAI", R.string.ai_openai)
            choice("ai", Brain.MISTRAL, Brain.SERVER, getString(R.string.ai_server), R.string.ai_server_note)
            choice("ai", Brain.MISTRAL, Brain.NONE, getString(R.string.ai_none), R.string.ai_none_note)
        }
        col.section(R.string.keys_title, R.string.keys_note, { ai != Brain.NONE || voice != "android" }) {
            typed("key", R.string.key_mistral, "console.mistral.ai", secret = true) { voice == "mistral" || ai == Brain.MISTRAL }
            typed("openaiKey", R.string.key_openai, "platform.openai.com", secret = true) { voice == "openai" || ai == Brain.OPENAI }
            typed("elevenKey", R.string.key_eleven, "elevenlabs.io", secret = true) { voice == "eleven" }
            typed("openaiModel", R.string.openai_model, Brain.OPENAI_MODEL) { ai == Brain.OPENAI }
            typed("serverUrl", R.string.server_url, "http://192.168.1.5:11434") { ai == Brain.SERVER }
            typed("serverModel", R.string.server_model, "gemma3") { ai == Brain.SERVER }
            typed("serverKey", R.string.server_key, "", secret = true) { ai == Brain.SERVER }
        }
        col.section(R.string.shape_title) {
            choice("shape", "full", "full", getString(R.string.shape_full), R.string.shape_full_note)
            if (resources.configuration.smallestScreenWidthDp >= 600) choice("shape", "full", "split", getString(R.string.shape_split), R.string.shape_split_note)
            choice("shape", "full", "float", getString(R.string.shape_float), R.string.shape_float_note)
        }
        col.section(R.string.typing_title) {
            switch("autocorrect", true, R.string.autocorrect, R.string.autocorrect_note)
            if (resources.configuration.smallestScreenWidthDp >= 600) switch("autoPhrases", false, R.string.auto_phrases, R.string.auto_phrases_note)
            switch("numberRow", false, R.string.number_row)
            switch("voiceFirst", false, R.string.voice_first)
            switch("pill", true, R.string.pill_setting, R.string.pill_note)
        }
        col.section(R.string.privacy_title) {
            row(getString(R.string.history), getString(R.string.history_note), mark("›")) { startActivity(Intent(this@SettingsActivity, HistoryActivity::class.java)) }
            step(R.string.screen, R.string.screen_note, {
                Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().contains("$packageName/")
            }) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }
        col.section(R.string.try_here) {
            addView(field(getString(R.string.try_hint)).apply { minLines = 3; gravity = Gravity.TOP
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES }, inset())
        }
        update()

        val page = FrameLayout(this).apply {
            setBackgroundColor(pal.bg)
            addView(ScrollView(context).apply {
                addView(object : FrameLayout(context) { // no wider than reads well on a tablet
                    override fun onMeasure(w: Int, h: Int) {
                        val side = (MeasureSpec.getSize(w) - px(640)).coerceAtLeast(0) / 2
                        setPadding(side, 0, side, 0); super.onMeasure(w, h)
                    }
                }.apply { addView(col) })
            })
        }
        setContentView(page)
        betweenBars(page) // the frame, so the scroll view shrinks over the keyboard and brings the field into view
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) update() } // back from Android's settings or its keyboard picker

    // --- the pieces

    private fun ViewGroup.section(title: Int, note: Int = 0, shows: () -> Boolean = { true }, fill: LinearLayout.() -> Unit) {
        val whole = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        whole.addView(label(getString(title), 14f, pal.accent).apply { typeface = android.graphics.Typeface.DEFAULT_BOLD; isAccessibilityHeading = true }, margins(16, 20, 16, if (note == 0) 8 else 2))
        if (note != 0) whole.addView(label(getString(note), 13f, pal.hint), margins(16, 0, 16, 8))
        whole.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, px(6), 0, px(6)); clipToOutline = true
            background = GradientDrawable().apply { cornerRadius = 24 * dp; setColor(pal.key) }
            fill()
        })
        addView(whole)
        fresh += { whole.visibility = if (shows()) View.VISIBLE else View.GONE }
    }

    /** A line of a card: what it is, a smaller note under it, and [end] on its right; all of it is pressed. */
    private fun ViewGroup.row(title: String, note: String?, end: View, click: () -> Unit): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(60); setPadding(px(16), px(10), px(16), px(10))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(label(title, 16f, pal.text))
            if (note != null) addView(label(note, 13f, pal.hint))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = px(12) })
        addView(end)
        setBackgroundResource(android.util.TypedValue().also { theme.resolveAttribute(android.R.attr.selectableItemBackground, it, true) }.resourceId)
        setOnClickListener { click() }
    }.also { addView(it) }

    private fun mark(s: String) = label(s, 20f, pal.accent).apply { gravity = Gravity.CENTER; minWidth = px(32) }

    /** Something Android has to grant: ✓ once it has. */
    private fun ViewGroup.step(title: Int, note: Int, done: () -> Boolean, click: () -> Unit) {
        val end = mark("")
        val row = row(getString(title), getString(note), end, click)
        fresh += { end.text = if (done()) "✓" else "›"; if (android.os.Build.VERSION.SDK_INT >= 30) row.stateDescription = if (done()) getString(R.string.done) else null }
    }

    /** One of the values of [pref]: picking it lets go of the others. */
    private fun ViewGroup.choice(pref: String, default: String, value: String, title: String, note: Int) {
        val dot = RadioButton(context)
        toggle(dot, title, getString(note), { prefs.getString(pref, default) == value }) {
            prefs.edit().putString(pref, value).apply()
            currentFocus?.let { getSystemService(InputMethodManager::class.java).restartInput(it) } // an open keyboard takes its new shape now
        }
    }

    private fun ViewGroup.switch(pref: String, default: Boolean, title: Int, note: Int = 0) =
        toggle(Switch(context), getString(title), if (note == 0) null else getString(note), { prefs.getBoolean(pref, default) }) {
            prefs.edit().putBoolean(pref, !prefs.getBoolean(pref, default)).apply()
        }

    /** The whole row is the button: a screen reader hears it as one, with its state. */
    private fun ViewGroup.toggle(button: CompoundButton, title: String, note: String?, on: () -> Boolean, click: () -> Unit) {
        button.isClickable = false; button.isFocusable = false; button.background = null
        button.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        val row = row(title, note, button) { click(); update() }
        row.accessibilityDelegate = object : View.AccessibilityDelegate() {
            @Suppress("DEPRECATION") // its replacement is only in Android 16
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = button.javaClass.name; info.isCheckable = true; info.isChecked = on()
            }
        }
        fresh += { button.isChecked = on() }
    }

    /** A key or an address, kept as it is typed. */
    private fun ViewGroup.typed(pref: String, title: Int, hint: String, secret: Boolean = false, shows: () -> Boolean) {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val name = label(getString(title), 14f, pal.text)
        box.addView(name)
        box.addView(field(hint).apply {
            id = View.generateViewId(); name.labelFor = id
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            typeface = android.graphics.Typeface.DEFAULT // a password field turns monospace otherwise
            isSaveEnabled = false; importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setText(prefs.getString(pref, ""))
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(e: Editable) = prefs.edit().putString(pref, e.toString().trim()).apply()
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) })
        addView(box, inset())
        fresh += { box.visibility = if (shows()) View.VISIBLE else View.GONE }
    }

    @SuppressLint("SetTextI18n")
    private fun field(hint: String) = EditText(this).apply {
        this.hint = hint; textSize = 16f; typeface = android.graphics.Typeface.DEFAULT; setTextColor(pal.text); setHintTextColor(pal.hint)
        minHeight = px(48); setPadding(px(14), px(10), px(14), px(10))
        background = GradientDrawable().apply { cornerRadius = 12 * dp; setColor(pal.bg) }
    }

    private fun label(s: String, size: Float, color: Int) = TextView(this).apply { text = s; textSize = size; setTextColor(color) }
    private fun margins(l: Int, t: Int, r: Int, b: Int) = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(px(l), px(t), px(r), px(b)) }
    private fun inset() = margins(16, 10, 16, 10)
    private fun px(v: Int) = (v * dp).toInt()
}

/**
 * Android 15+ draws the page behind the title bar, the navigation bar and the keyboard: [v]'s content sits between them,
 * and a scroll view, shrunk, brings the field into view. The title bar's real bottom: the theme's actionBarSize is not it.
 */
internal fun Activity.betweenBars(v: android.view.View) {
    if (android.os.Build.VERSION.SDK_INT < 30) return
    val bar = window.decorView.findViewById<android.view.View>(resources.getIdentifier("action_bar_container", "id", "android"))
    fun top() = if (android.os.Build.VERSION.SDK_INT >= 35) bar?.bottom ?: 0 else 0
    v.setOnApplyWindowInsetsListener { view, insets ->
        view.setPadding(0, top(), 0, insets.getInsets(android.view.WindowInsets.Type.ime() or android.view.WindowInsets.Type.navigationBars()).bottom); insets
    }
    bar?.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom -> if (bottom != oldBottom) v.setPadding(0, top(), 0, v.paddingBottom) }
}
