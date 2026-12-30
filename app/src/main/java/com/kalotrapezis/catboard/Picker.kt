package com.kalotrapezis.catboard

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.icu.text.BreakIterator
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONArray

/** Copied texts, newest first; pinned ones stay, the rest keep the last [MAX]. */
object Clips {
    private const val MAX = 25
    class Clip(val text: String, val pinned: Boolean)

    private fun prefs(c: Context) = c.getSharedPreferences("catboard", 0)
    fun all(c: Context): List<Clip> = runCatching {
        val a = JSONArray(prefs(c).getString("clips", "[]"))
        (0 until a.length()).map { a.getJSONArray(it).let { e -> Clip(e.getString(0), e.getBoolean(1)) } }
    }.getOrDefault(emptyList())

    private fun save(c: Context, list: List<Clip>) {
        var unpinned = 0
        val kept = list.filter { it.pinned || ++unpinned <= MAX }
        prefs(c).edit().putString("clips", JSONArray(kept.map { JSONArray().put(it.text).put(it.pinned) }).toString()).apply()
    }

    fun add(c: Context, text: String) {
        if (text.isBlank()) return
        val list = all(c)
        val pinned = list.any { it.text == text && it.pinned }
        save(c, listOf(Clip(text, pinned)) + list.filter { it.text != text })
    }

    fun pin(c: Context, text: String) = save(c, all(c).map { if (it.text == text) Clip(it.text, !it.pinned) else it })
    fun remove(c: Context, text: String) = save(c, all(c).filter { it.text != text })
}

/** The clipboard and the emoji, in the keyboard's place and size, like Gboard's. */
@SuppressLint("ViewConstructor")
class Picker(private val svc: CatboardService) : LinearLayout(svc) {
    private val dp = resources.displayMetrics.density
    private val pal = Palette(svc)
    private val prefs = svc.getSharedPreferences("catboard", 0)
    private val title = TextView(svc)
    private val del = ImageView(svc)
    private val body = LinearLayout(svc).apply { orientation = VERTICAL; setPadding(px(8), 0, px(8), px(8)) }

    init {
        orientation = VERTICAL
        setBackgroundColor(pal.bg)
        val top = LinearLayout(svc).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(icon(R.drawable.keyboard) { svc.showKeyboard() }, LayoutParams(px(52), px(44)))
        title.apply { setTextColor(pal.text); textSize = 15f }
        top.addView(title, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        del.apply { setImageResource(R.drawable.backspace); setColorFilter(pal.text); scaleType = ImageView.ScaleType.CENTER; setOnClickListener { svc.delete() } }
        top.addView(del, LayoutParams(px(52), px(44)))
        addView(top)
        addView(ScrollView(svc).apply { addView(body) }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
    }

    fun clips() {
        title.text = svc.getString(R.string.clipboard); del.visibility = View.GONE
        body.removeAllViews()
        val list = Clips.all(svc).sortedByDescending { it.pinned } // stable: newest first within each
        if (list.isEmpty()) body.addView(TextView(svc).apply { text = svc.getString(R.string.clips_empty); setTextColor(pal.hint); setPadding(px(8), px(16), px(8), 0) })
        for (clip in list) body.addView(TextView(svc).apply {
            text = if (clip.pinned) "📌  ${clip.text}" else clip.text
            setTextColor(pal.text); textSize = 15f; maxLines = 3; ellipsize = TextUtils.TruncateAt.END
            setPadding(px(14), px(10), px(14), px(10))
            background = GradientDrawable().apply { cornerRadius = 10 * dp; setColor(pal.key) }
            setOnClickListener { svc.text(clip.text) }
            setOnLongClickListener { Clips.pin(svc, clip.text); clips(); true }
        }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(6) })
    }

    fun emoji() {
        title.text = ""; del.visibility = View.VISIBLE
        body.removeAllViews()
        val recent = prefs.getString("recentEmoji", "").orEmpty()
        if (recent.isNotEmpty()) body.addView(grid(split(recent)))
        body.addView(grid(split(EMOJI)))
    }

    private fun grid(list: List<String>) = Flow(svc).apply {
        val cell = (svc.keysWidth - px(16)) / 8 - px(6)
        list.forEach { e ->
            addView(TextView(svc).apply {
                text = e; textSize = 26f; setTextColor(pal.text); gravity = Gravity.CENTER; minWidth = cell; width = cell
                setOnClickListener { svc.text(e); remember(e) }
            })
        }
    }

    private fun remember(e: String) {
        val list = (listOf(e) + split(prefs.getString("recentEmoji", "").orEmpty()).filter { it != e }).take(16)
        prefs.edit().putString("recentEmoji", list.joinToString("")).apply()
    }

    /** Whole emoji, joined ones (👍🏽, ❤️) kept together. */
    private fun split(s: String): List<String> {
        val it = BreakIterator.getCharacterInstance().apply { setText(s) }
        val out = ArrayList<String>()
        var start = it.first()
        var end = it.next()
        while (end != BreakIterator.DONE) { out.add(s.substring(start, end)); start = end; end = it.next() }
        return out.filter { it.isNotBlank() }
    }

    private fun icon(id: Int, click: () -> Unit) = ImageView(svc).apply {
        setImageResource(id); setColorFilter(pal.hint); scaleType = ImageView.ScaleType.CENTER; setOnClickListener { click() }
    }

    private fun px(v: Int) = (v * dp).toInt()

    companion object {
        private const val EMOJI = "😀😃😄😁😆😅😂🤣🥲😊😇🙂🙃😉😌😍🥰😘😗😙😚😋😛😝😜🤪🤨🧐🤓😎🥸🤩🥳😏😒😞😔😟😕🙁😣😖😫😩🥺😢😭😤😠😡🤬🤯😳🥵🥶😱😨😰😥😓🤗🤔🫣🤭🤫🤥😶😐😑😬🙄😯😦😧😮😲🥱😴🤤😪😵🤐🥴🤢🤮🤧😷🤒🤕🤑🤠😈👿👻💀🤖💩😺😸😹😻😼😽🙀😿😾" +
            "👋🤚✋🖖👌🤌🤏✌️🤞🫰🤟🤘🤙👈👉👆👇☝️👍👎✊👊🤛🤜👏🙌🫶👐🤲🤝🙏✍️💪🙋🤷🤦🙇" +
            "❤️🧡💛💚💙💜🖤🤍🤎💔❣️💕💞💓💗💖💘💝💯💢💥💫💦💨🔥✨⭐🌟⚡☀️🌈☔❄️" +
            "🎉🎊🎂🎁🎈🏆⚽🏀🎵🎶📚✏️📝📌📎💡⏰📅📞💻📱🚗✈️🏠🏫☕🍕🍔🍟🍰🍫🍷🍺🥂🌹🌻🍀🐶🐱🐻🐼🦊🐸🐵🐔🐧🦋" +
            "✅❌❓❗⚠️🆗🆕➡️⬅️⬆️⬇️🔝🔜"
    }
}
