package com.kalotrapezis.catboard

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What hears the user: a provider over the internet ([Live]) or the phone's own recognizer ([AndroidLive]). Callbacks on the main thread. */
interface Ears {
    fun start()
    /** The phrase heard so far, taken as if the speaker had paused. */
    fun cut(): String
    /** Stop, with the rest of the phrase to [done] once it is in. */
    fun finish(done: (String) -> Unit)
    /** Stop outright: late words go nowhere. */
    fun end()
}

/**
 * The microphone streamed to a provider ([wire]) over a WebSocket that carries the key (Tetra's AssistantLive): [heard] gets the
 * phrase so far, [turn] the whole phrase when the speaker pauses. Callbacks run on the main thread.
 */
class Live(
    private val wire: Wire,
    private val heard: (String) -> Unit,
    private val turn: (String) -> Unit,
    private val level: (Float) -> Unit,
    private val failed: (String) -> Unit,
    private val ready: () -> Unit, // connected, and what was said while connecting sent
) : Ears {
    @Volatile private var open = true
    @Volatile private var finished = false // after finish(): nothing more from this session reaches the panel
    private var last: ((String) -> Unit)? = null // main thread: who gets the rest of the phrase once the provider is done
    private val flush = Runnable { finishNow() }
    private var socket: WebSocket? = null
    // main thread:
    private var text = ""  // the phrase so far
    private var taken = 0  // its words that Enter already took
    private var rest = ""  // phrases that came after the stop
    private val early = ArrayList<String>() // what was said while connecting, sent once the provider is set up (the user, 23 Nov)
    private var configured = false          // guarded by early
    private val main = Handler(Looper.getMainLooper())

    override fun start() {
        val request = Request.Builder().url(wire.url).header(wire.header.first, wire.header.second).build()
        socket = CLIENT.newWebSocket(request, object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { wire.read(JSONObject(text), !open) }.getOrNull()?.forEach { s ->
                    if (s is Said.Ready) synchronized(early) {
                        s.setup?.let(webSocket::send)
                        early.forEach(webSocket::send); early.clear(); configured = true
                    }
                    main.post { said(s) }
                }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); closed(null, reason) }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = closed(null, reason)
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = closed(response?.code)
        })
        Thread(::record, "catboard-mic").start() // at once: nothing said while connecting is lost
    }

    /** The provider hung up, or never answered: what is said from now on would be lost, so the mic stops and the user is told. */
    private fun closed(code: Int?, reason: String = "") { main.post {
        if (open) { end(); failed(if (reason.isBlank()) Brain.problem(wire.name, code) else "${wire.name}: $reason") } else finishNow()
    } }

    private fun said(s: Said) {
        if (finished) return
        when (s) {
            is Said.Ready -> if (open) ready()
            is Said.Partial -> { text = afterWords(s.text, taken); if (open) heard(text) }
            is Said.Phrase -> {
                val phrase = afterWords(s.text, taken)
                text = ""; taken = 0
                if (!open) rest = "$rest $phrase".trim() else if (phrase.isNotEmpty()) turn(phrase)
            }
            Said.Done -> finishNow()
            is Said.Failed -> if (open) { end(); failed(s.why) } else finishNow()
        }
    }

    @SuppressLint("MissingPermission") // asked in SettingsActivity; Live is only started once granted
    private fun record() {
        val rate = wire.rate
        val chunk = ShortArray(rate * 120 / 1000) // 120 ms
        val size = maxOf(AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), chunk.size * 4)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
        val bytes = ByteBuffer.allocate(chunk.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        val pause = Pause().takeIf { wire.pauses }
        try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IllegalStateException("Microphone busy")
            while (open) {
                var n = 0
                while (n < chunk.size) { val r = rec.read(chunk, n, chunk.size - n); if (r <= 0) return; n += r }
                val rms = Math.sqrt(chunk.sumOf { it.toDouble() * it } / chunk.size)
                main.post { level((rms / 3000).coerceIn(0.0, 1.0).toFloat()) }
                bytes.clear(); chunk.forEach { bytes.putShort(it) }
                send(wire.audio(Base64.encodeToString(bytes.array(), Base64.NO_WRAP)))
                if (pause?.ends(rms) == true) send(wire.commit())
            }
        } catch (e: Exception) {
            main.post { if (open) { end(); failed(e.message ?: "Microphone") } } // the socket closed too, not left open
        } finally { runCatching { rec.stop() }; rec.release() }
    }

    private fun send(m: String) { synchronized(early) { if (configured) socket?.send(m) else early.add(m) } }

    /** Takes the phrase heard so far, as if the speaker had paused (Enter pressed mid-phrase). */
    override fun cut(): String = text.also { taken += words(it); text = "" }

    /**
     * Stop (the user, 28 Nov: short sentences lost their end): the mic stops at once, but the provider, about half a second behind,
     * gets a little time to send the words still on their way; [done] then gets the whole rest of the phrase.
     */
    override fun finish(done: (String) -> Unit) {
        if (!open) { done(cut()); return }
        open = false; last = done
        send(wire.commit())
        main.postDelayed(flush, 2500)
    }

    private fun finishNow() {
        val d = last ?: return
        last = null; finished = true; main.removeCallbacks(flush)
        socket?.close(1000, null)
        d("$rest $text".trim())
    }

    override fun end() {
        if (!open) return
        open = false; finished = true // ended outright (the field closed): late words go nowhere
        socket?.send(wire.commit())
        socket?.close(1000, null)
    }

    companion object {
        private val CLIENT = OkHttpClient() // one for every session: each client keeps its own threads and connections
    }
}
