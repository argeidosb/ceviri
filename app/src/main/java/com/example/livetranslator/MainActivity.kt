package com.example.livetranslator

import android.Manifest
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.text.Html
import android.widget.Button
import android.widget.TextView
import android.app.Activity
import android.content.pm.PackageManager
import android.speech.tts.UtteranceProgressListener
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URLEncoder
import java.net.URL
import java.util.Locale
import java.util.concurrent.Executors

class MainActivity : Activity(), TextToSpeech.OnInitListener {
    private lateinit var statusText: TextView
    private lateinit var sourceText: TextView
    private lateinit var translatedText: TextView
    private lateinit var historyText: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var speechRecognizer: SpeechRecognizer
    private lateinit var tts: TextToSpeech
    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var isRunning = false
    private var isSpeaking = false
    private var ttsReady = false
    private var recognizerReady = false
    private val history = mutableListOf<String>()

    companion object { private const val REQUEST_MIC = 1001 }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        statusText = findViewById(R.id.statusText)
        sourceText = findViewById(R.id.sourceText)
        translatedText = findViewById(R.id.translatedText)
        historyText = findViewById(R.id.historyText)
        startButton = findViewById(R.id.startButton)
        stopButton = findViewById(R.id.stopButton)
        tts = TextToSpeech(this, this)

        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            statusText.text = "Bu cihazda konuşma tanıma servisi bulunamadı. Google uygulamasını güncelleyin."
            startButton.isEnabled = false
        } else {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
            speechRecognizer.setRecognitionListener(listener)
            recognizerReady = true
        }

        startButton.setOnClickListener { requestAndStart() }
        stopButton.setOnClickListener { stopTranslation() }
        findViewById<Button>(R.id.clearButton).setOnClickListener {
            sourceText.text = ""
            translatedText.text = ""
            history.clear()
            historyText.text = ""
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) { }
                override fun onDone(utteranceId: String?) {
                    runOnUiThread {
                        isSpeaking = false
                        if (isRunning) { statusText.text = "Dinleniyor…"; scheduleRestart(450) }
                    }
                }
                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) {
                    runOnUiThread { isSpeaking = false; scheduleRestart(500) }
                }
            })
            val result = tts.setLanguage(Locale("tr", "TR"))
            ttsReady = result != TextToSpeech.LANG_MISSING_DATA && result != TextToSpeech.LANG_NOT_SUPPORTED
            tts.setSpeechRate(1.0f)
            if (!ttsReady) runOnUiThread { statusText.text = "Türkçe ses paketi bulunamadı. Android ayarlarından Türkçe TTS sesini yükleyin." }
        }
    }

    private fun requestAndStart() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST_MIC)
        } else startTranslation()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_MIC) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startTranslation()
            else statusText.text = "Mikrofon izni olmadan çeviri yapılamaz."
        }
    }

    private fun startTranslation() {
        if (!recognizerReady) return
        isRunning = true
        startButton.isEnabled = false
        stopButton.isEnabled = true
        statusText.text = "Dinleniyor… İngilizce konuşabilirsiniz."
        startListening()
    }

    private fun stopTranslation() {
        isRunning = false
        isSpeaking = false
        handler.removeCallbacksAndMessages(null)
        if (recognizerReady) try { speechRecognizer.cancel() } catch (_: Exception) {}
        if (::tts.isInitialized) tts.stop()
        startButton.isEnabled = true
        stopButton.isEnabled = false
        statusText.text = "Durduruldu"
    }

    private fun startListening() {
        if (!isRunning || isSpeaking || !recognizerReady) return
        try {
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "en-US")
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            }
            speechRecognizer.startListening(intent)
        } catch (e: Exception) {
            statusText.text = "Mikrofon başlatılamadı: ${e.localizedMessage ?: "Bilinmeyen hata"}"
            scheduleRestart(1200)
        }
    }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { runOnUiThread { statusText.text = "Dinleniyor…" } }
        override fun onBeginningOfSpeech() { }
        override fun onRmsChanged(rmsdB: Float) { }
        override fun onBufferReceived(buffer: ByteArray?) { }
        override fun onEndOfSpeech() { }
        override fun onError(error: Int) {
            if (!isRunning || isSpeaking) return
            val delay = if (error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY) 1000L else 450L
            scheduleRestart(delay)
        }
        override fun onResults(results: Bundle?) {
            val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            if (text.isNotBlank()) {
                sourceText.text = text
                translate(text)
            } else scheduleRestart(350)
        }
        override fun onPartialResults(partialResults: Bundle?) {
            val text = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
            if (!text.isNullOrBlank()) runOnUiThread { sourceText.text = text }
        }
        override fun onEvent(eventType: Int, params: Bundle?) { }
    }

    private fun translate(text: String) {
        isSpeaking = true
        runOnUiThread { statusText.text = "Türkçeye çevriliyor…" }
        executor.execute {
            try {
                val encoded = URLEncoder.encode(text, "UTF-8")
                val url = URL("https://api.mymemory.translated.net/get?q=$encoded&langpair=en|tr")
                val connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10000
                    readTimeout = 15000
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "AnlikCeviriAndroid/1.0")
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                connection.disconnect()
                if (code !in 200..299) throw Exception("Çeviri servisi HTTP $code")
                val json = JSONObject(body)
                val translated = json.optJSONObject("responseData")?.optString("translatedText", "")?.trim().orEmpty()
                if (translated.isBlank()) throw Exception("Çeviri servisi boş yanıt verdi")
                val clean = Html.fromHtml(translated, Html.FROM_HTML_MODE_LEGACY).toString()
                runOnUiThread {
                    translatedText.text = clean
                    history.add("EN: $text\nTR: $clean")
                    historyText.text = history.takeLast(8).asReversed().joinToString("\n\n────────────\n\n")
                    if (ttsReady && isRunning) {
                        statusText.text = "Türkçe seslendiriliyor…"
                        val result = tts.speak(clean, TextToSpeech.QUEUE_FLUSH, null, "translation_${System.currentTimeMillis()}")
                        if (result == TextToSpeech.ERROR) {
                            isSpeaking = false
                            statusText.text = "Türkçe ses başlatılamadı. TTS ayarlarını kontrol edin."
                            scheduleRestart(700)
                        }
                    } else {
                        isSpeaking = false
                        statusText.text = if (isRunning) "Dinleniyor…" else "Hazır"
                        scheduleRestart(350)
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    translatedText.text = "Çeviri hatası: ${e.localizedMessage ?: "Bağlantı kurulamadı"}"
                    isSpeaking = false
                    statusText.text = "Bağlantı/servis hatası. Yeniden deneniyor…"
                    scheduleRestart(900)
                }
            }
        }
    }

    private fun scheduleRestart(delay: Long) {
        if (!isRunning) return
        handler.removeCallbacksAndMessages(null)
        handler.postDelayed({ if (isRunning && !isSpeaking) startListening() }, delay)
    }

    override fun onDestroy() {
        isRunning = false
        handler.removeCallbacksAndMessages(null)
        if (recognizerReady) speechRecognizer.destroy()
        if (::tts.isInitialized) { tts.stop(); tts.shutdown() }
        executor.shutdownNow()
        super.onDestroy()
    }
}
