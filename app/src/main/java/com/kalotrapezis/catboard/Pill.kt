package com.kalotrapezis.catboard

import android.annotation.SuppressLint
import android.graphics.Rect
import android.graphics.Region
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout

/** Something of Catboard's floating over the app: the window fills the screen, but only [panel] is seen and gets touches. */
abstract class Over(svc: CatboardService, private val panel: View) : FrameLayout(svc) {
    protected val dp = resources.displayMetrics.density
    protected var bottomInset = 0
        private set

    init {
        clipChildren = false
        addView(panel)
        setOnApplyWindowInsetsListener { _, insets ->
            bottomInset = if (Build.VERSION.SDK_INT >= 30) insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.tappableElement()).bottom else 0
            requestLayout(); insets
        }
    }

    /** The panel's width, as a measure spec, on a screen [w] wide. */
    protected abstract fun panelWidth(w: Int): Int

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val w = MeasureSpec.getSize(widthSpec)
        val h = if (MeasureSpec.getMode(heightSpec) == MeasureSpec.UNSPECIFIED) resources.displayMetrics.heightPixels else MeasureSpec.getSize(heightSpec)
        panel.measure(panelWidth(w), MeasureSpec.makeMeasureSpec(h, MeasureSpec.AT_MOST))
        setMeasuredDimension(w, h)
    }

    /** Where the app ends, in the window; null: it keeps the whole screen. */
    open fun appBottom(): Int? = null

    /** Where touches go to the panel (in window coordinates); everywhere else they reach the app. */
    fun touchRegion(region: Region) {
        val r = Rect().also(panel::getHitRect)
        val at = IntArray(2).also(::getLocationInWindow)
        r.offset(at[0], at[1])
        region.set(r)
    }
}

/**
 * The on-screen keyboard as small as a phone's, floating over the app (a setting; the user, 30 Dec): dragged by the bar under
 * it. [keys] holds the keyboard, the voice panel and the picker; whichever shows, the bar stays where it is.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class Floating(svc: CatboardService, keys: View, private val box: LinearLayout = LinearLayout(svc)) : Over(svc, box) {
    private val prefs = svc.getSharedPreferences("catboard", 0)
    private var xFrac = prefs.getFloat("floatX", 1f)      // of the room left beside it
    private var bottomFrac = prefs.getFloat("floatY", 1f) // its bottom, of the screen's height
    private var downX = 0f
    private var downY = 0f

    init {
        val pal = Palette(svc)
        box.orientation = LinearLayout.VERTICAL
        box.background = GradientDrawable().apply { cornerRadius = 16 * dp; setColor(pal.bg) }
        box.clipToOutline = true; box.elevation = 10 * dp
        box.addView(keys, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        box.addView(FrameLayout(svc).apply {
            contentDescription = svc.getString(R.string.move_keyboard)
            addView(View(svc).apply { background = GradientDrawable().apply { cornerRadius = 3 * dp; setColor(pal.hint) } },
                LayoutParams((72 * dp).toInt(), (5 * dp).toInt(), Gravity.CENTER))
            setOnTouchListener { _, e -> drag(e); true }
        }, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, (30 * dp).toInt()))
    }

    override fun panelWidth(w: Int) = MeasureSpec.makeMeasureSpec(minOf((WIDTH * dp).toInt(), w), MeasureSpec.EXACTLY)

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = box.measuredWidth; val h = box.measuredHeight
        val x = ((width - w) * xFrac).toInt()
        val room = height - bottomInset
        val y = (room * bottomFrac).toInt().coerceAtMost(room) - h
        box.layout(x, maxOf(y, 0), x + w, maxOf(y, 0) + h)
        box.translationX = 0f; box.translationY = 0f
    }

    private fun drag(e: MotionEvent) {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY }
            MotionEvent.ACTION_MOVE -> { // never off the screen
                box.translationX = (e.rawX - downX).coerceAtMost((width - box.right).toFloat()).coerceAtLeast(-box.left.toFloat())
                box.translationY = (e.rawY - downY).coerceAtMost((height - bottomInset - box.bottom).toFloat()).coerceAtLeast(-box.top.toFloat())
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                xFrac = (box.x / (width - box.width).coerceAtLeast(1)).coerceIn(0f, 1f)
                bottomFrac = ((box.y + box.height) / (height - bottomInset).coerceAtLeast(1)).coerceIn(0f, 1f)
                prefs.edit().putFloat("floatX", xFrac).putFloat("floatY", bottomFrac).apply()
                requestLayout()
            }
        }
    }

    companion object { const val WIDTH = 360 } // dp, a phone's
}

/**
 * With a hardware keyboard (the user, 21 Nov, like Gboard on the tablet): the voice controls float as a pill over the app, the
 * rest of the screen untouched. Dragged by its cat, it docks at the bottom as a bar with bubbles, or slim on the left or right.
 */
@SuppressLint("ViewConstructor")
class Pill(private val svc: CatboardService, private val panel: VoicePanel) : Over(svc, panel) {
    private val prefs = svc.getSharedPreferences("catboard", 0)
    private var dock = prefs.getString("pillDock", "bottom") ?: "bottom" // bottom, left, right
    private var yFrac = prefs.getFloat("pillY", 0.5f)
    private var downX = 0f
    private var downY = 0f

    private val under = android.graphics.Paint().apply { color = Palette(svc).bg }

    /** At the bottom, the system bar under the strip in the strip's colour, so the two are one. */
    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        if (dock == "bottom") canvas.drawRect(0f, (panel.bottom - 1).toFloat(), width.toFloat(), height.toFloat(), under)
        super.dispatchDraw(canvas)
    }

    init {
        panel.arrange(if (dock == "bottom") VoicePanel.Mode.BAR else VoicePanel.Mode.SIDE)
        panel.onDrag = ::drag
    }

    private val margin get() = (16 * dp).toInt()

    override fun panelWidth(w: Int) = MeasureSpec.makeMeasureSpec(w, if (dock == "bottom") MeasureSpec.EXACTLY else MeasureSpec.AT_MOST)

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
    override fun appBottom(): Int? {
        if (dock != "bottom" || panel.height == 0) return null
        val at = IntArray(2).also(::getLocationInWindow)
        return at[1] + panel.top
    }
}
