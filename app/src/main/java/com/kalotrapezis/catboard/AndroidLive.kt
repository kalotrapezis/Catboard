package com.kalotrapezis.catboard

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/**
 * The phone's own speech recognizer (Google's on most phones) in Voxtral's place: no key, nothing to Mistral. It hears one
 * phrase at a time, so it starts again after each. Everything runs on the main thread.
 */
class AndroidLive(
    private val context: Context,
    private val lang: String, // "el-GR", "en-US"
    private val heard: (String) -> Unit,
    private val turn: (String) -> Unit,
    private val level: (Float) -> Unit,
    private val failed: (String) -> Unit,
    private val ready: () -> Unit,
) : Ears, RecognitionListener {
    private var rec: SpeechRecognizer? = null
    private var partial = ""
    private var told = false // ready() once, not after every phrase
    private var last: ((String) -> Unit)? = null // stopping: who gets the rest of the phrase
    private val main = Handler(Looper.getMainLooper())
    private val flush = Runnable { finishNow() }

    override fun start() {
        // later: a caller sets its own state first, so a failure must not come before start() returns
        if (!SpeechRecognizer.isRecognitionAvailable(context)) { main.post { failed(context.getString(R.string.no_android_voice)) }; return }
        rec = SpeechRecognizer.createSpeechRecognizer(context).also { it.setRecognitionListener(this) }
        listen()
    }

    private fun listen() {
        partial = ""
        rec?.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true) // on the phone when the language is downloaded
            .putExtra("android.speech.extra.ENABLE_FORMATTING", "quality")) // punctuation, Android 13+, where the recognizer can
    }

    private fun best(b: Bundle?) = b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim()

    override fun onReadyForSpeech(params: Bundle?) { if (!told) { told = true; ready() } }
    override fun onRmsChanged(rmsdB: Float) = level((rmsdB / 10).coerceIn(0f, 1f))
    override fun onPartialResults(b: Bundle?) { best(b).takeIf { it.isNotEmpty() }?.let { partial = it; if (last == null) heard(it) } }
    override fun onResults(b: Bundle?) = phrase(best(b).ifEmpty { partial })
    override fun onError(error: Int) = when {
        last != null -> finishNow()
        error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> phrase(partial) // silence
        // the one before (the mic tapped off and on, the language changed) is still finishing
        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> { main.postDelayed(::listen, 300); Unit }
        else -> { val said = partial; end(); if (said.isNotEmpty()) turn(said); failed(problem(error)) } // what was heard is kept
    }

    /** The speaker paused: the phrase out, and on to the next (unless turn() ended the listening). */
    private fun phrase(s: String) {
        partial = s
        if (last != null) { finishNow(); return }
        partial = ""
        if (s.isNotEmpty()) turn(s)
        listen()
    }

    private fun problem(error: Int) = when (error) {
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Offline"
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> context.getString(R.string.no_mic)
        12, 13 -> context.getString(R.string.no_android_lang, lang) // ERROR_LANGUAGE_NOT_SUPPORTED, _UNAVAILABLE: Android 12+
        else -> "Android voice $error"
    }

    override fun cut(): String {
        val s = partial
        rec?.cancel(); listen() // else the next partial would bring the same words again
        return s
    }

    override fun finish(done: (String) -> Unit) {
        if (rec == null) { done(""); return }
        last = done
        rec?.stopListening()
        main.postDelayed(flush, 2500)
    }

    private fun finishNow() { val d = last ?: return; val s = partial; end(); d(s) }

    override fun end() {
        main.removeCallbacks(flush)
        last = null; partial = ""
        rec?.destroy(); rec = null
    }

    override fun onBeginningOfSpeech() {}
    override fun onBufferReceived(buffer: ByteArray?) {}
    override fun onEndOfSpeech() {}
    override fun onEvent(eventType: Int, params: Bundle?) {}
}
