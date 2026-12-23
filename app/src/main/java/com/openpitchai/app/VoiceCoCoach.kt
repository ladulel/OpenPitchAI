package com.openpitchai.app

import android.content.Context
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import java.util.Locale

class VoiceCoCoach(private val context: Context) : TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = TextToSpeech(context, this)
    private var isTtsReady: Boolean = false
    private val toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale.US
            isTtsReady = true
        }
    }

    fun speak(text: String) {
        if (isTtsReady) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, null)
        }
    }

    fun playSidelineWhistle() {
        try {
            toneGenerator.startTone(ToneGenerator.TONE_DTMF_P, 400)
        } catch (_: Exception) {
        }
    }

    fun playIntervalBeep() {
        try {
            toneGenerator.startTone(ToneGenerator.TONE_DTMF_1, 200)
        } catch (_: Exception) {
        }
    }

    fun shutdown() {
        try {
            tts?.stop()
            tts?.shutdown()
            toneGenerator.release()
        } catch (_: Exception) {
        }
    }
}
