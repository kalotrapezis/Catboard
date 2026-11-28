package com.kalotrapezis.catboard

import android.annotation.SuppressLint
import android.graphics.Rect
import android.graphics.Region
import android.os.Build
import android.view.MotionEvent
import android.view.WindowInsets
import android.widget.FrameLayout

/**
 * With a hardware keyboard (the user, 21 Nov, like Gboard on the tablet): the voice controls float as a pill over the app, the
 * rest of the screen untouched. Dragged by its cat, it docks at the bottom as a bar with bubbles, or slim on the left or right.
 */
@SuppressLint("ViewConstructor")
class Pill(private val svc: CatboardService, private val panel: VoicePanel) : FrameLayout(svc) {
    private val dp = resources.displayMetrics.density
    private val prefs = svc.getSharedPreferences("catboard", 0)
    private var dock = prefs.getString("pillDock", "bottom") ?: "bottom" // bottom, left, right
    private var yFrac = prefs.getFloat("pillY", 0.5f)
    private var bottomInset = 0
    private var downX = 0f
    private var downY = 0f

    private val under = android.graphics.Paint().apply { color = Palette(svc).bg }

    /** At the bottom, the system bar under the strip in the strip's colour, so the two are one. */
    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (dock == "bottom") canvas.drawRect(0f, (panel.bottom - 1).toFloat(), width.toFloat(), height.toFloat(), under)
        super.dispatchDraw(canvas)
    }

    init {
        clipChildren = false
        addView(panel)
        panel.arrange(if (dock == "bottom") VoicePanel.Mode.BAR else VoicePanel.Mode.SIDE)
        panel.onDrag = ::drag
        setOnApplyWindowInsetsListener { _, insets ->
            bottomInset = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.tappableElement()).bottom else 0
            requestLayout(); insets
        }
    }

    private val margin get() = (16 * dp).toInt()

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) resources.displayMetrics.heightPixels else MeasureSpec.getSize(heightSpec)
        val pw = if (dock == "bottom") MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY)
            else MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST)
        panel.measure(pw, MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
        setMeasuredDimension(w, h)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val pw = panel.measuredWidth; val ph = panel.measuredHeight
        val room = height - bottomInset
        val x = when (dock) { "bottom" -> 0; "left" -> margin; else -> width - pw - margin }
        val y = if (dock == "bottom") room - ph else (margin + (room - ph - 2 * margin) * yFrac).toInt()
        panel.layout(x, y, x + pw, y + ph)
        panel.translationX = 0f; panel.translationY = 0f
    }

    private fun drag(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY }
            MotionEvent.ACTION_MOVE -> { panel.translationX = e.rawX - downX; panel.translationY = e.rawY - downY }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                // hardly moved: a tap, which asks the cat
                if (e.actionMasked == MotionEvent.ACTION_UP && Math.hypot((e.rawX - downX).toDouble(), (e.rawY - downY).toDouble()) < 12 * dp) {
                    panel.translationX = 0f; panel.translationY = 0f; panel.ask(); return
                }
                val cx = panel.left + panel.translationX + panel.width / 2
                val cy = panel.top + panel.translationY + panel.height / 2
                val room = height - bottomInset
                val next = if (cy > room * 0.78f) "bottom" else if (cx < width / 2) "left" else "right"
                if (next != "bottom") yFrac = ((cy - panel.height / 2 - margin) / (room - panel.height - 2 * margin).coerceAtLeast(1)).coerceIn(0f, 1f)
                val reshape = (next == "bottom") != (dock == "bottom")
                dock = next
                CatLog.i("pill docked $dock")
                prefs.edit().putString("pillDock", dock).putFloat("pillY", yFrac).apply()
                // after the touch is over: the cat that got it is moved in the reshaping
                post { if (reshape) panel.arrange(if (dock == "bottom") VoicePanel.Mode.BAR else VoicePanel.Mode.SIDE); requestLayout(); invalidate() }
            }
        }
    }

    /** Docked at the bottom: the bar's top in the window, where the app ends, as with Gboard (the user, 28 Nov). On a side: null, the app keeps the screen. */
    fun appBottom(): Int? {
        if (dock != "bottom" || panel.height == 0) return null
        val at = IntArray(2).also(::getLocationInWindow)
        return at[1] + panel.top
    }

    /** Where touches go to the pill (in window coordinates); everywhere else they reach the app. */
    fun touchRegion(region: Region) {
        val r = Rect().also(panel::getHitRect)
        val at = IntArray(2).also(::getLocationInWindow)
        r.offset(at[0], at[1])
        region.set(r)
    }
}
