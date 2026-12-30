package com.kalotrapezis.catboard

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What happened, to find why something went wrong: to logcat (tag Catboard) and to files/catboard.log, which outlives a crash.
 * Never the text typed or heard, only what Catboard did. Read it with:
 *   adb shell run-as com.kalotrapezis.catboard cat files/catboard.log
 */
object CatLog {
    private var file: File? = null
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.ROOT)
    private const val MAX = 256 * 1024L

    fun init(c: Context) {
        if (file != null) return
        file = File(c.applicationContext.filesDir, "catboard.log")
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e -> e("crash in ${t.name}", e); previous?.uncaughtException(t, e) }
        i("start ${c.packageManager.getPackageInfo(c.packageName, 0).versionName}, Android ${android.os.Build.VERSION.SDK_INT}")
    }

    fun i(m: String) { android.util.Log.i("Catboard", m); write("I", m) }
    fun e(m: String, t: Throwable? = null) { android.util.Log.e("Catboard", m, t); write("E", m + (t?.let { "\n" + android.util.Log.getStackTraceString(it) } ?: "")) }

    @Synchronized private fun write(level: String, m: String) {
        val f = file ?: return
        runCatching {
            if (f.length() > MAX) f.writeText(f.readText().takeLast((MAX / 2).toInt())) // keep the newer half
            f.appendText("${time.format(Date())} $level ${Thread.currentThread().name}: $m\n")
        }
    }
}
