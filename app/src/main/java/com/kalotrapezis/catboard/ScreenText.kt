package com.kalotrapezis.catboard

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Optional (the user switches it on in Accessibility): lets voice typing read the app under the keyboard, so Mistral knows
 * the chat being answered. It reads only when asked, never passwords nor editable fields (the field typed in is sent anyway).
 */
class ScreenText : AccessibilityService() {
    override fun onServiceConnected() { me = this }
    override fun onUnbind(intent: Intent?): Boolean { me = null; return super.onUnbind(intent) }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    companion object {
        @Volatile private var me: ScreenText? = null
        val on get() = me != null

        /** The visible text of the active app, its last [max] characters; "" when off. */
        fun read(max: Int = 2000): String {
            val s = me ?: return ""
            // the app's own window: with the keyboard in front, the "active" window can be Catboard's
            val root = runCatching {
                s.windows.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
                    .sortedByDescending { it.isFocused || it.isActive }
                    .firstNotNullOfOrNull { w -> w.root?.takeIf { it.packageName != s.packageName } }
            }.getOrNull() ?: s.rootInActiveWindow?.takeIf { it.packageName != s.packageName } ?: return ""
            val out = StringBuilder()
            fun walk(n: AccessibilityNodeInfo?, depth: Int) {
                if (n == null || depth > 40 || n.isPassword || !n.isVisibleToUser) return
                if (!n.isEditable) (n.text ?: n.contentDescription)?.takeIf { it.isNotBlank() }?.let { out.append(it).append('\n') }
                for (i in 0 until n.childCount) walk(n.getChild(i), depth + 1)
            }
            runCatching { walk(root, 0) }
            CatLog.i("screen: ${root.packageName}, ${out.length} chars")
            return out.toString().takeLast(max)
        }
    }
}
