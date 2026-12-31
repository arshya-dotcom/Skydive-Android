package com.skydive.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.provider.Settings as AndroidSettings
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var logView: TextView
    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var sendButton: Button
    private lateinit var micButton: Button
    private lateinit var settingsPanel: LinearLayout
    private lateinit var apiKeyField: EditText
    private lateinit var modelField: EditText
    private lateinit var baseUrlField: EditText
    private lateinit var historyPanel: LinearLayout
    private lateinit var historyScroll: ScrollView
    private lateinit var historyList: LinearLayout

    private var recognizer: SpeechRecognizer? = null

    private val refresh: () -> Unit = {
        statusView.text =
            if (AgentService.instance != null) "سرویس دسترسی: فعال ✅"
            else "سرویس دسترسی: غیرفعال ❌"
        logView.text = Agent.logText().ifBlank {
            "آماده است. یک دستور بنویسید یا دکمه میکروفون را بزنید."
        }
        sendButton.text = if (Agent.running) "توقف" else "ارسال"
        refreshHistory()
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(this)
        root.orientation = LinearLayout.VERTICAL
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setPadding(dp(12), dp(16), dp(12), dp(12))
        root.setBackgroundColor(Color.parseColor("#F5F5F7"))
        root.fitsSystemWindows = true

        statusView = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.parseColor("#333333"))
        }
        root.addView(statusView)

        val serviceButton = button("فعال‌سازی سرویس دسترسی") {
            startActivity(Intent(AndroidSettings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        root.addView(serviceButton)

        settingsPanel = buildSettingsPanel()
        settingsPanel.visibility = View.GONE
        root.addView(settingsPanel)

        val settingsButton = button("تنظیمات (کلید API و مدل)") {
            settingsPanel.visibility =
                if (settingsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        root.addView(settingsButton)

        scroll = ScrollView(this)
        logView = TextView(this).apply {
            textSize = 13f
            setTextColor(Color.parseColor("#1C1C1E"))
            setTextIsSelectable(true)
        }
        scroll.addView(logView)
        root.addView(
            scroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        )

        historyPanel = buildHistoryPanel()
        root.addView(historyPanel)

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        input = EditText(this).apply {
            hint = "دستور خود را بنویسید…"
            inputType = InputType.TYPE_CLASS_TEXT
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        micButton = button("🎤") { onMicPressed() }
        sendButton = button("ارسال") { onSendPressed() }
        inputRow.addView(input)
        inputRow.addView(micButton)
        inputRow.addView(sendButton)
        root.addView(inputRow)

        setContentView(root)
    }

    private fun buildSettingsPanel(): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FFFFFF"))
            setPadding(dp(8), dp(8), dp(8), dp(8))
        }
        apiKeyField = editField("کلید API (مثلاً OpenRouter)", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD)
        modelField = editField("نام مدل (مثلاً google/gemini-2.5-flash)", InputType.TYPE_CLASS_TEXT)
        baseUrlField = editField("آدرس پایه API", InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI)
        apiKeyField.setText(Settings.apiKey(this))
        modelField.setText(Settings.model(this))
        baseUrlField.setText(Settings.baseUrl(this))
        panel.addView(apiKeyField)
        panel.addView(modelField)
        panel.addView(baseUrlField)
        panel.addView(button("ذخیره") {
            Settings.setApiKey(this, apiKeyField.text.toString().trim())
            Settings.setModel(this, modelField.text.toString().trim())
            Settings.setBaseUrl(this, baseUrlField.text.toString().trim())
            toast("ذخیره شد")
            settingsPanel.visibility = View.GONE
        })
        return panel
    }

    private fun editField(hintText: String, type: Int): EditText =
        EditText(this).apply {
            hint = hintText
            inputType = type
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

    private fun button(label: String, onClick: () -> Unit): Button =
        Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { onClick() }
        }

    private fun onSendPressed() {
        if (Agent.running) {
            Agent.stop()
            return
        }
        val command = input.text.toString().trim()
        if (command.isEmpty()) {
            toast("یک دستور بنویسید")
            return
        }
        input.setText("")
        Agent.start(this, command)
    }

    private fun onMicPressed() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        } else {
            startListening()
        }
    }

    private fun startListening() {
        val rec = recognizer ?: SpeechRecognizer.createSpeechRecognizer(this).also { recognizer = it }
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                micButton.text = "🎙"
            }

            override fun onBeginningOfSpeech() {}

            override fun onRmsChanged(rmsdB: Float) {}

            override fun onBufferReceived(buffer: ByteArray?) {}

            override fun onEndOfSpeech() {
                micButton.text = "🎤"
            }

            override fun onError(error: Int) {
                micButton.text = "🎤"
                toast("متوجه نشدم، دوباره تلاش کنید")
            }

            override fun onResults(results: Bundle?) {
                val text = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    .orEmpty()
                    .trim()
                if (text.isNotEmpty() && !Agent.running) {
                    Agent.start(this@MainActivity, text)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}

            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "fa-IR")
        }
        try {
            rec.startListening(intent)
            micButton.text = "⏺"
        } catch (t: Throwable) {
            toast("تشخیص گفتار در این گوشی در دسترس نیست")
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startListening()
        }
    }

    override fun onResume() {
        super.onResume()
        Agent.listener = { refresh() }
        refresh()
    }

    override fun onPause() {
        Agent.listener = null
        super.onPause()
    }

    override fun onDestroy() {
        recognizer?.destroy()
        recognizer = null
        super.onDestroy()
    }

    private fun buildHistoryPanel(): LinearLayout {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "تاریخچه دستورها"
            textSize = 14f
            setTextColor(Color.parseColor("#333333"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        headerRow.addView(title)
        headerRow.addView(button("پاک کردن تاریخچه") {
            History.clear(this)
            refreshHistory()
        })
        panel.addView(headerRow)
        historyScroll = ScrollView(this)
        historyList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        historyScroll.addView(historyList)
        panel.addView(
            historyScroll,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(120))
        )
        return panel
    }

    private fun refreshHistory() {
        val entries = History.load(this)
        historyList.removeAllViews()
        historyPanel.visibility = if (entries.isEmpty()) View.GONE else View.VISIBLE
        val format = SimpleDateFormat("MM/dd HH:mm", Locale.getDefault())
        for (entry in entries) {
            val time = format.format(Date(entry.time))
            val row = TextView(this).apply {
                text = "${entry.command}\n$time • ${entry.result.take(80)}"
                textSize = 13f
                setTextColor(Color.parseColor("#1C1C1E"))
                setPadding(dp(8), dp(6), dp(8), dp(6))
                setBackgroundColor(Color.parseColor("#FFFFFF"))
                setOnClickListener { rerun(entry.command) }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(4) }
            }
            historyList.addView(row)
        }
    }

    private fun rerun(command: String) {
        if (Agent.running) {
            toast("دستیار مشغول است")
            return
        }
        input.setText(command)
        Agent.start(this, command)
    }

    private fun toast(message: String) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
