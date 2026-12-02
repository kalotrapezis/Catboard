package com.kalotrapezis.catboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast

/** The key, the microphone, and the two steps that make Catboard the keyboard. */
class SettingsActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("catboard", MODE_PRIVATE)
        val dp = resources.displayMetrics.density
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding((20 * dp).toInt(), (48 * dp).toInt(), (20 * dp).toInt(), (20 * dp).toInt()) }
        col.addView(TextView(this).apply { text = getString(R.string.app_name); textSize = 28f })
        val key = EditText(this).apply {
            hint = getString(R.string.key_hint); setText(prefs.getString("key", ""))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            typeface = android.graphics.Typeface.DEFAULT // a password field turns monospace otherwise
        }
        col.addView(key)
        fun button(label: Int, click: () -> Unit) = col.addView(Button(this).apply { text = getString(label); setOnClickListener { click() } })
        button(R.string.save) {
            prefs.edit().putString("key", key.text.toString().trim()).apply()
            Toast.makeText(this, R.string.saved, Toast.LENGTH_SHORT).show()
        }
        button(R.string.allow_mic) { requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
        button(R.string.enable) { startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS)) }
        button(R.string.choose) { getSystemService(InputMethodManager::class.java).showInputMethodPicker() }
        col.addView(Switch(this).apply {
            text = getString(R.string.pill_setting); isChecked = prefs.getBoolean("pill", true)
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("pill", on).apply() }
        })
        col.addView(Switch(this).apply {
            text = getString(R.string.number_row); isChecked = prefs.getBoolean("numberRow", false)
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("numberRow", on).apply() }
        })
        col.addView(Switch(this).apply {
            text = getString(R.string.autocorrect); isChecked = prefs.getBoolean("autocorrect", true)
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("autocorrect", on).apply() }
        })
        col.addView(Switch(this).apply {
            text = getString(R.string.voice_first); isChecked = prefs.getBoolean("voiceFirst", false)
            setPadding(0, (12 * dp).toInt(), 0, (12 * dp).toInt())
            setOnCheckedChangeListener { _, on -> prefs.edit().putBoolean("voiceFirst", on).apply() }
        })
        button(R.string.history) { startActivity(Intent(this, HistoryActivity::class.java)) }
        button(R.string.screen) { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        col.addView(TextView(this).apply { text = getString(R.string.screen_note); textSize = 13f; alpha = 0.7f })
        col.addView(EditText(this).apply { hint = getString(R.string.try_here); minLines = 4 })
        // Android 15+ draws the page behind the keyboard: the page ends where the keyboard begins, and the scroll view, shrunk, brings the field into view
        setContentView(android.widget.FrameLayout(this).apply {
            addView(ScrollView(this@SettingsActivity).apply { addView(col) })
            if (android.os.Build.VERSION.SDK_INT >= 30) setOnApplyWindowInsetsListener { v, insets ->
                v.setPadding(0, 0, 0, insets.getInsets(android.view.WindowInsets.Type.ime() or android.view.WindowInsets.Type.navigationBars()).bottom); insets
            }
        })
    }
}
