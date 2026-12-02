package com.kalotrapezis.catboard

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** What Catboard keeps (copied texts, addresses, searches, names, emails), each with ✕ to forget it (the user, 2 Dec). */
class HistoryActivity : Activity() {
    private val dp by lazy { resources.displayMetrics.density }
    private val col by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(4), px(20), px(20)) } }

    private val search by lazy {
        EditText(this).apply {
            hint = getString(R.string.search); isSingleLine = true; visibility = View.GONE
            addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(e: android.text.Editable?) = fill()
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            })
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(search, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(px(16), px(8), px(16), 0) })
            addView(ScrollView(this@HistoryActivity).apply { addView(col) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        // the search button, bottom right: shows the search bar and puts the cursor in it
        val find = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_search); contentDescription = getString(R.string.search)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(accent()) }
            elevation = 6 * dp
            setOnClickListener {
                search.visibility = View.VISIBLE; search.requestFocus()
                getSystemService(InputMethodManager::class.java).showSoftInput(search, 0)
            }
        }
        setContentView(FrameLayout(this).apply {
            addView(page)
            addView(find, FrameLayout.LayoutParams(px(56), px(56), Gravity.BOTTOM or Gravity.END).apply { setMargins(0, 0, px(24), px(24)) })
            // Android 15+ draws the page behind the status, title and navigation bars (and the keyboard): the page sits between them
            if (android.os.Build.VERSION.SDK_INT >= 35) setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
                val title = TypedValue().let { theme.resolveAttribute(android.R.attr.actionBarSize, it, true); TypedValue.complexToDimensionPixelSize(it.data, resources.displayMetrics) }
                v.setPadding(0, bars.top + title, 0, bars.bottom); insets
            }
        })
        ContextWords.load(this) { fill() }
    }

    private fun fill() {
        col.removeAllViews()
        val q = search.text.toString().trim()
        fun List<String>.found() = if (q.isEmpty()) this else filter { it.contains(q, ignoreCase = true) }
        section(getString(R.string.clipboard), Clips.all(this).map { it.text }.found()) { Clips.remove(this, it) }
        for ((key, values) in ContextWords.all().toSortedMap()) section(label(key), values.found()) { ContextWords.remove(this, key, it) }
        if (col.childCount == 0) col.addView(TextView(this).apply { text = getString(R.string.history_empty); alpha = 0.7f; setPadding(0, px(16), 0, 0) })
    }

    private fun accent() = TypedValue().let { theme.resolveAttribute(android.R.attr.colorAccent, it, true); it.data }

    private fun section(title: String, items: List<String>, forget: (String) -> Unit) {
        if (items.isEmpty()) return
        col.addView(TextView(this).apply { text = title; textSize = 18f; setPadding(0, px(20), 0, px(4)) })
        for (item in items) col.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@HistoryActivity).apply { text = item; textSize = 15f; maxLines = 3; ellipsize = android.text.TextUtils.TruncateAt.END },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageButton(this@HistoryActivity).apply {
                setImageResource(android.R.drawable.ic_menu_close_clear_cancel); setBackgroundColor(0)
                contentDescription = getString(R.string.forget)
                setOnClickListener { forget(item); (parent as View).visibility = View.GONE }
            }, LinearLayout.LayoutParams(px(48), px(48)))
        })
    }

    private fun label(key: String) = when {
        key == "url" -> getString(R.string.history_url)
        key == "email" -> getString(R.string.history_email)
        key == "name" -> getString(R.string.history_name)
        key == "address" -> getString(R.string.history_address)
        key == "subject" -> getString(R.string.history_subject)
        key.startsWith("search@") -> key.removePrefix("search@").let { pkg ->
            getString(R.string.history_search, runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)) }.getOrDefault(pkg))
        }
        else -> key
    }

    private fun px(v: Int) = (v * dp).toInt()
}
