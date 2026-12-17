package com.megabyte.aiagent

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.view.Gravity
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : AppCompatActivity(), TextToSpeech.OnInitListener {

    private lateinit var urlInput: EditText
    private lateinit var logText: TextView
    private lateinit var btnTalk: Button
    private lateinit var btnConnect: Button

    private var tts: TextToSpeech? = null
    private var speechRecognizer: SpeechRecognizer? = null
    private var webSocket: WebSocket? = null
    private val client = OkHttpClient.Builder().readTimeout(0, TimeUnit.MILLISECONDS).build()

    private val isConnected = AtomicBoolean(false)
    private val isStreaming = AtomicBoolean(false)
    private val isExecutingTask = AtomicBoolean(false)
    private var currentGoal = ""
    private var stepCount = 0
    private val mainHandler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        requestPermissionsIfNeeded()
        tts = TextToSpeech(this, this)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#101418"))
            setPadding(32, 36, 32, 36)
        }

        val title = TextView(this).apply {
            text = "AI PHONE AGENT (Qwen2.5-VL)"
            setTextColor(Color.parseColor("#00E5FF"))
            textSize = 20f
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, 24)
        }

        val prefs = getSharedPreferences("ai_agent_prefs", Context.MODE_PRIVATE)
        val savedUrl = prefs.getString("server_url", "") ?: ""

        urlInput = EditText(this).apply {
            hint = "Вставь ссылку pinggy..."
            setText(savedUrl)
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            textSize = 14f
            setPadding(24, 24, 24, 24)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1E242B"))
                cornerRadius = 20f
                setStroke(2, Color.parseColor("#37474F"))
            }
        }

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 20, 0, 20)
        }

        btnConnect = createBtn("ПОДКЛЮЧИТЬ", "#1976D2") {
            val rawUrl = urlInput.text.toString().trim()
            if (rawUrl.isNotEmpty()) {
                prefs.edit().putString("server_url", rawUrl).apply()
                urlInput.clearFocus()
                connectWebSocket(rawUrl)
            } else {
                appendLog("Вставь ссылку из Colab!")
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, 120, 1f).apply { marginEnd = 12 }
        }

        val btnAccess = createBtn("ДОСТУП К ЭКРАНУ", "#455A64") {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, 120, 1f).apply { marginStart = 12 }
        }

        btnRow.addView(btnConnect)
        btnRow.addView(btnAccess)

        btnTalk = createBtn("ГОВОРИТЬ КОМАНДУ", "#2E7D32") {
            urlInput.clearFocus()
            startVoiceListening()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                160
            ).apply { bottomMargin = 20 }
            textSize = 17f
        }

        val btnStop = createBtn("СТОП АГЕНТА", "#C62828") {
            isExecutingTask.set(false)
            appendLog("Задача остановлена вручную.")
            speakOut("Остановлено")
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                110
            ).apply { bottomMargin = 20 }
        }

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#161B22"))
                cornerRadius = 20f
            }
            setPadding(24, 24, 24, 24)
        }

        logText = TextView(this).apply {
            text = "1. Включи AI Phone Agent в ДОСТУП К ЭКРАНУ.\n2. Вставь ссылку из Colab и нажми ПОДКЛЮЧИТЬ.\n3. Нажми ГОВОРИТЬ КОМАНДУ.\n"
            setTextColor(Color.parseColor("#CFD8DC"))
            textSize = 14f
        }
        scroll.addView(logText)

        root.addView(title)
        root.addView(urlInput)
        root.addView(btnRow)
        root.addView(btnTalk)
        root.addView(btnStop)
        root.addView(scroll)
        setContentView(root)
    }

    private fun createBtn(label: String, colorHex: String, onClick: () -> Unit): Button {
        return Button(this).apply {
            text = label
            setTextColor(Color.WHITE)
            textSize = 14f
            background = GradientDrawable().apply {
                setColor(Color.parseColor(colorHex))
                cornerRadius = 24f
            }
            setOnClickListener { onClick() }
        }
    }

    private fun requestPermissionsIfNeeded() {
        val perms = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S) {
            perms.add(Manifest.permission.BLUETOOTH_CONNECT)
        }
        val missing = perms.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, missing.toTypedArray(), 101)
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.language = Locale("ru", "RU")
        }
    }

    private fun speakOut(text: String) {
        if (text.isNotBlank()) {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "agent_tts")
        }
    }

    private fun appendLog(msg: String) {
        mainHandler.post {
            logText.append("\n> $msg")
        }
    }

    private fun connectWebSocket(rawUrl: String) {
        webSocket?.close(1000, "reconnect")
        var wsUrl = rawUrl.replace("https://", "wss://").replace("http://", "ws://").trimEnd('/')
        if (!wsUrl.startsWith("ws")) {
            wsUrl = "wss://$wsUrl"
        }
        wsUrl += "/ws"

        appendLog("Подключаюсь к $wsUrl ...")
        val request = Request.Builder().url(wsUrl).build()
        webSocket = client.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                isConnected.set(true)
                appendLog("СЕРВЕР ПОДКЛЮЧЕН!")
                speakOut("Сервер подключен")
                startLiveScreenStream()
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                handleServerDecision(text)
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                isConnected.set(false)
                isStreaming.set(false)
                appendLog("Ошибка связи: ${t.message}")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                isConnected.set(false)
                isStreaming.set(false)
                appendLog("Соединение закрыто.")
            }
        })
    }

    private fun startLiveScreenStream() {
        if (isStreaming.getAndSet(true)) return
        Thread {
            while (isConnected.get() && isStreaming.get()) {
                val svc = AgentAccessibilityService.instance
                if (svc != null) {
                    svc.captureScreenBase64 { b64 ->
                        if (b64 != null && isConnected.get()) {
                            val json = JSONObject().apply {
                                put("type", "frame")
                                put("image", b64)
                                put("elements", svc.dumpScreenElements())
                            }
                            webSocket?.send(json.toString())
                        }
                    }
                }
                Thread.sleep(1500)
            }
        }.start()
    }

    private fun startVoiceListening() {
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.isBluetoothScoAvailableOffCall) {
                @Suppress("DEPRECATION")
                am.startBluetoothSco()
                @Suppress("DEPRECATION")
                am.isBluetoothScoOn = true
            }
        } catch (_: Exception) {
        }

        speechRecognizer?.destroy()
        speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this)
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
        }

        speechRecognizer?.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                btnTalk.text = "СЛУШАЮ..."
                appendLog("Слушаю команду...")
            }

            override fun onResults(results: Bundle?) {
                btnTalk.text = "ГОВОРИТЬ КОМАНДУ"
                val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                val spoken = list?.firstOrNull().orEmpty()
                if (spoken.isNotEmpty()) {
                    appendLog("Ты сказал: $spoken")
                    startAgentTask(spoken)
                }
            }

            override fun onError(error: Int) {
                btnTalk.text = "ГОВОРИТЬ КОМАНДУ"
                appendLog("Ошибка микрофона ($error), нажми еще раз.")
            }

            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        speechRecognizer?.startListening(intent)
    }

    private fun startAgentTask(goal: String) {
        if (!isConnected.get()) {
            appendLog("Сначала нажми ПОДКЛЮЧИТЬ!")
            speakOut("Сначала подключи сервер")
            return
        }
        currentGoal = goal
        stepCount = 0
        isExecutingTask.set(true)
        sendNextStepToServer()
    }

    private fun sendNextStepToServer() {
        if (!isExecutingTask.get() || !isConnected.get()) return
        if (stepCount >= 8) {
            isExecutingTask.set(false)
            appendLog("Задача завершена (8 шагов).")
            return
        }
        stepCount++

        val svc = AgentAccessibilityService.instance
        if (svc == null) {
            appendLog("Включи службу AI Phone Agent в настройках Спец. возможностей!")
            speakOut("Включи доступ к экрану в настройках")
            isExecutingTask.set(false)
            return
        }

        svc.captureScreenBase64 { b64 ->
            val payload = JSONObject().apply {
                put("type", "command")
                put("goal", "$currentGoal (шаг $stepCount)")
                if (b64 != null) put("image", b64)
                put("elements", svc.dumpScreenElements())
            }
            webSocket?.send(payload.toString())
        }
    }

    private fun handleServerDecision(rawJson: String) {
        try {
            val obj = JSONObject(rawJson)
            val action = obj.optString("action", "done")
            val speak = obj.optString("speak", "")
            appendLog("ИИ [$action]: $speak")
            if (speak.isNotEmpty()) {
                speakOut(speak)
            }

            val svc = AgentAccessibilityService.instance
            when (action) {
                "tap" -> {
                    val x = obj.optInt("x", 500)
                    val y = obj.optInt("y", 500)
                    svc?.performTap(x, y)
                    scheduleNextStep(1800)
                }
                "swipe" -> {
                    svc?.performSwipe(
                        obj.optInt("x1", 500),
                        obj.optInt("y1", 700),
                        obj.optInt("x2", 500),
                        obj.optInt("y2", 300)
                    )
                    scheduleNextStep(1800)
                }
                "type" -> {
                    val activePkg = svc?.rootInActiveWindow?.packageName?.toString().orEmpty()
                    if (activePkg == packageName) {
                        appendLog("Пропускаю ввод в окно самого агента.")
                        isExecutingTask.set(false)
                    } else {
                        val text = obj.optString("text", "")
                        svc?.performTypeText(text)
                        scheduleNextStep(1500)
                    }
                }
                "open_app" -> {
                    val target = obj.optString("target", "")
                    val opened = svc?.openAppByName(target) ?: false
                    if (!opened) {
                        appendLog("Не найдено приложение: $target")
                        speakOut("Не удалось открыть $target")
                        isExecutingTask.set(false)
                    } else {
                        scheduleNextStep(2500)
                    }
                }
                "back" -> {
                    svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                    scheduleNextStep(1500)
                }
                "home" -> {
                    svc?.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                    scheduleNextStep(1500)
                }
                else -> {
                    isExecutingTask.set(false)
                }
            }
        } catch (e: Exception) {
            appendLog("Ошибка разбора ответа: ${e.message}")
            isExecutingTask.set(false)
        }
    }

    private fun scheduleNextStep(delayMs: Long) {
        mainHandler.postDelayed({
            sendNextStepToServer()
        }, delayMs)
    }

    override fun onDestroy() {
        isConnected.set(false)
        isStreaming.set(false)
        tts?.shutdown()
        speechRecognizer?.destroy()
        super.onDestroy()
    }
}
