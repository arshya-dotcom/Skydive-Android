package com.skydive.assistant

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL

object Agent {

    private const val TAG = "SkydiveAgent"
    private const val MAX_STEPS = 20

    @Volatile
    var running: Boolean = false
        private set

    private val logLines = mutableListOf<String>()

    // Called on the main thread whenever the log or the running state changes.
    @Volatile
    var listener: (() -> Unit)? = null

    fun logText(): String = synchronized(logLines) { logLines.joinToString("\n") }

    private fun log(line: String) {
        synchronized(logLines) { logLines.add(line) }
        notifyChanged()
    }

    private fun notifyChanged() {
        val l = listener ?: return
        Handler(Looper.getMainLooper()).post { l() }
    }

    fun clearLog() {
        synchronized(logLines) { logLines.clear() }
        notifyChanged()
    }

    fun stop() {
        if (running) {
            running = false
            log("⏹ متوقف شد")
        }
    }

    fun start(context: Context, instruction: String) {
        if (running) return
        val service = AgentService.instance
        if (service == null) {
            log("⚠️ سرویس دسترسی فعال نیست. از دکمه «فعال‌سازی سرویس دسترسی» استفاده کنید.")
            return
        }
        if (Settings.apiKey(context).isBlank()) {
            log("⚠️ کلید API را در تنظیمات وارد کنید.")
            return
        }
        val appContext = context.applicationContext
        running = true
        log("▶️ دستور: $instruction")
        Thread {
            var outcome = ""
            try {
                outcome = runLoop(appContext, service, instruction)
            } catch (t: Throwable) {
                Log.e(TAG, "agent failed", t)
                val message = t.message ?: t.javaClass.simpleName
                log("❌ خطا: $message")
                outcome = "خطا: $message"
            } finally {
                running = false
                try {
                    if (outcome.isNotBlank()) History.add(appContext, instruction, outcome)
                } catch (t: Throwable) {
                    Log.e(TAG, "saving history failed", t)
                }
                notifyChanged()
            }
        }.start()
    }

    private fun runLoop(context: Context, service: AgentService, instruction: String): String {
        var lastResult = "none"
        for (step in 1..MAX_STEPS) {
            if (!running) return "متوقف شد"
            val shot = service.captureScreen() ?: run {
                log("❌ گرفتن اسکرین‌شات ناموفق بود")
                return "گرفتن اسکرین‌شات ناموفق بود"
            }
            val fullW = shot.width
            val fullH = shot.height
            val b64 = bitmapToBase64(scaleBitmap(shot, 768))
            log("📸 قدم $step — در حال فکر کردن…")
            val reply = callModel(context, instruction, lastResult, b64)
            if (!running) return "متوقف شد"
            val action = parseAction(reply)
            if (action == null) {
                log("⚠️ پاسخ مدل قابل خواندن نبود: ${reply.take(200)}")
                lastResult = "invalid reply: answer with only one JSON object"
                Thread.sleep(800)
                continue
            }
            val thought = action.optString("thought", "")
            val name = action.optString("action", "")
            if (thought.isNotBlank()) log("💭 $thought")
            if (name == "done") {
                val answer = action.optString("text", "")
                log(if (answer.isBlank()) "✅ تمام شد" else "✅ $answer")
                return if (answer.isBlank()) "انجام شد" else answer
            }
            if (!running) return "متوقف شد"
            val result = execute(service, action, fullW, fullH)
            var line = "▶️ $name"
            if (name == "type") line += " «${action.optString("text").take(60)}»"
            if (result.isNotBlank()) line += " — $result"
            log(line)
            lastResult = if (result.isBlank()) "$name sent" else "$name failed: $result"
            Thread.sleep(1200)
        }
        log("⏹ به سقف مراحل رسید")
        return "به سقف مراحل رسید"
    }

    private fun execute(service: AgentService, a: JSONObject, w: Int, h: Int): String {
        return when (a.optString("action")) {
            "tap" -> {
                val (x, y) = point(a, w, h)
                if (service.tap(x, y)) "" else "gesture was not dispatched"
            }
            "longpress" -> {
                val (x, y) = point(a, w, h)
                if (service.longPress(x, y)) "" else "gesture was not dispatched"
            }
            "swipe" -> {
                val x1 = norm(a.optDouble("x1", 500.0), w)
                val y1 = norm(a.optDouble("y1", 800.0), h)
                val x2 = norm(a.optDouble("x2", 500.0), w)
                val y2 = norm(a.optDouble("y2", 200.0), h)
                val duration = a.optLong("duration", 300).coerceIn(50, 3000)
                if (service.swipe(x1, y1, x2, y2, duration)) "" else "gesture was not dispatched"
            }
            "type" -> {
                val text = a.optString("text")
                if (text.isNotEmpty() && service.typeText(text)) "" else "no focused text field, tap the field first"
            }
            "open" -> {
                if (service.openApp(a.optString("text"))) "" else "app not found"
            }
            "back" -> if (service.global(AccessibilityService.GLOBAL_ACTION_BACK)) "" else "failed"
            "home" -> if (service.global(AccessibilityService.GLOBAL_ACTION_HOME)) "" else "failed"
            "recents" -> if (service.global(AccessibilityService.GLOBAL_ACTION_RECENTS)) "" else "failed"
            "wait" -> {
                Thread.sleep(1000)
                ""
            }
            else -> "unknown action"
        }
    }

    private fun norm(value: Double, size: Int): Float =
        (value / 1000.0 * size).toFloat().coerceIn(0f, (size - 1).toFloat())

    private fun point(a: JSONObject, w: Int, h: Int): Pair<Float, Float> {
        val x = norm(a.optDouble("x", 500.0), w)
        val y = norm(a.optDouble("y", 500.0), h)
        return Pair(x, y)
    }

    private fun scaleBitmap(src: Bitmap, targetWidth: Int): Bitmap {
        if (src.width <= targetWidth) return src
        val ratio = targetWidth.toFloat() / src.width
        val height = (src.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, targetWidth, height, true)
    }

    private fun bitmapToBase64(bmp: Bitmap): String {
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 60, out)
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP)
    }

    private fun parseAction(reply: String): JSONObject? {
        val start = reply.indexOf('{')
        val end = reply.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return try {
            JSONObject(reply.substring(start, end + 1))
        } catch (t: Throwable) {
            null
        }
    }

    private fun callModel(
        context: Context,
        instruction: String,
        lastResult: String,
        imageBase64: String
    ): String {
        val baseUrl = Settings.baseUrl(context).trimEnd('/')
        val url = URL("$baseUrl/chat/completions")
        val body = JSONObject()
        body.put("model", Settings.model(context))
        body.put("temperature", 0.2)
        val messages = JSONArray()
        messages.put(JSONObject().put("role", "system").put("content", SYSTEM_PROMPT))
        val content = JSONArray()
        content.put(
            JSONObject()
                .put("type", "text")
                .put(
                    "text",
                    "User instruction: $instruction\nResult of previous action: $lastResult\nGive the next single action."
                )
        )
        content.put(
            JSONObject()
                .put("type", "image_url")
                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$imageBase64"))
        )
        messages.put(JSONObject().put("role", "user").put("content", content))
        body.put("messages", messages)

        val conn = url.openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = 30000
        conn.readTimeout = 90000
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Authorization", "Bearer ${Settings.apiKey(context)}")
        conn.setRequestProperty("X-Title", "Skydive Android")
        OutputStreamWriter(conn.outputStream, Charsets.UTF_8).use { it.write(body.toString()) }
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = stream.bufferedReader().use { it.readText() }
        conn.disconnect()
        if (code !in 200..299) throw RuntimeException("HTTP $code: ${text.take(200)}")
        val json = JSONObject(text)
        return json.getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content", "")
    }

    private const val SYSTEM_PROMPT = """You are Skydive, an AI agent that operates an Android phone for the user.
On every step you get a screenshot of the current screen and the user's instruction.
Reply with ONLY one JSON object and nothing else (no markdown).

Coordinates are normalized numbers from 0 to 1000 relative to the screenshot:
(0,0) is the top-left corner and (1000,1000) is the bottom-right corner.

Available actions (use exactly this format):
{"thought":"why","action":"tap","x":500,"y":500}
{"thought":"why","action":"longpress","x":500,"y":500}
{"thought":"why","action":"swipe","x1":500,"y1":800,"x2":500,"y2":200,"duration":300}
{"thought":"why","action":"type","text":"text to type"}   (types into the focused text field: tap the field first, then type)
{"thought":"why","action":"open","text":"app name"}       (opens an app by its name, e.g. Telegram, Chrome, Settings)
{"thought":"why","action":"back"}
{"thought":"why","action":"home"}
{"thought":"why","action":"recents"}
{"thought":"why","action":"wait"}
{"thought":"why","action":"done","text":"final answer for the user"}

Rules:
- Do only ONE action per step and wait for the result screenshot.
- Read the screen carefully before acting; coordinates must hit the right button.
- After opening an app or tapping, use wait or re-read the screenshot instead of repeating the same tap.
- Prefer open for launching apps instead of searching the home screen.
- Answer in the user's language. When the task is finished, or you only need to answer the user, use done."""
}
