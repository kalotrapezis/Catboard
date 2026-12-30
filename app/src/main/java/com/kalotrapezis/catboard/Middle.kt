package com.kalotrapezis.catboard

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.widget.ScrollView
import android.widget.TextView

/** Between the halves of the split keyboard on a tablet (the user, 30 Dec): words and phrases to tap. */
@SuppressLint("ViewConstructor")
class Middle(private val svc: CatboardService, private val keys: KeyboardView) : ScrollView(svc) {
    /** [strong]: a space will put it in; [soft]: a phrase, not a word. */
    class Item(val text: String, val strong: Boolean = false, val soft: Boolean = false, val pick: () -> Unit)

    private val dp = resources.displayMetrics.density
    private val pal = keys.pal
    private val flow = Flow(svc)

    init { setPadding(px(12), px(6), px(12), px(8)); addView(flow) }

    /** As wide as the gap, as tall as the keys, whatever the number row. */
    override fun onMeasure(widthSpec: Int, heightSpec: Int) = super.onMeasure(
        MeasureSpec.makeMeasureSpec((MeasureSpec.getSize(widthSpec) - 2 * KeyboardView.half(MeasureSpec.getSize(widthSpec), dp)).toInt(), MeasureSpec.EXACTLY),
        MeasureSpec.makeMeasureSpec(keys.keysHeight, MeasureSpec.EXACTLY))

    fun show(items: List<Item>) {
        flow.removeAllViews()
        items.forEach { i ->
            flow.addView(TextView(svc).apply {
                text = i.text; textSize = if (i.soft) 15f else 17f; setTextColor(pal.text); maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                if (i.strong) typeface = android.graphics.Typeface.DEFAULT_BOLD
                gravity = Gravity.CENTER; setPadding(px(16), px(11), px(16), px(11)); minWidth = px(48); minHeight = px(48)
                background = GradientDrawable().apply { cornerRadius = 12 * dp; setColor(if (i.soft) pal.key else pal.chip) }
                setOnClickListener { performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP); i.pick() }
            })
        }
        scrollTo(0, 0)
    }

    private fun px(v: Int) = (v * dp).toInt()
}
