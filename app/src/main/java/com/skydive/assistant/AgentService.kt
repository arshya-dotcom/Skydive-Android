package com.skydive.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class AgentService : AccessibilityService() {

    override fun onServiceConnected() {
        instance = this
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    private val screenshotExecutor: Executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    fun captureScreen(): Bitmap? {
        val latch = CountDownLatch(1)
        var bitmap: Bitmap? = null
        mainHandler.post {
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    screenshotExecutor,
                    object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                            try {
                                val hb = screenshot.hardwareBuffer
                                val wrapped = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                                bitmap = wrapped?.copy(Bitmap.Config.ARGB_8888, false)
                                hb.close()
                            } catch (t: Throwable) {
                                bitmap = null
                            } finally {
                                latch.countDown()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            latch.countDown()
                        }
                    }
                )
            } catch (t: Throwable) {
                latch.countDown()
            }
        }
        latch.await(8, TimeUnit.SECONDS)
        return bitmap
    }

    fun tap(x: Float, y: Float): Boolean {
        val path = Path()
        path.moveTo(x, y)
        return gesture(path, 60)
    }

    fun longPress(x: Float, y: Float): Boolean {
        val path = Path()
        path.moveTo(x, y)
        return gesture(path, 700)
    }

    fun swipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path()
        path.moveTo(x1, y1)
        path.lineTo(x2, y2)
        return gesture(path, durationMs)
    }

    private fun gesture(path: Path, durationMs: Long): Boolean {
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        val description = GestureDescription.Builder().addStroke(stroke).build()
        return dispatchGestureSync(description)
    }

    private fun dispatchGestureSync(description: GestureDescription): Boolean {
        val latch = CountDownLatch(1)
        var dispatched = false
        mainHandler.post {
            try {
                dispatched = dispatchGesture(
                    description,
                    object : AccessibilityService.GestureResultCallback() {
                        override fun onCompleted(gestureDescription: GestureDescription?) {
                            latch.countDown()
                        }

                        override fun onCancelled(gestureDescription: GestureDescription?) {
                            latch.countDown()
                        }
                    },
                    null
                )
            } catch (t: Throwable) {
                dispatched = false
            }
            if (!dispatched) latch.countDown()
        }
        latch.await(10, TimeUnit.SECONDS)
        return dispatched
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow
        val focused = root?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (focused != null && focused.isEditable) {
            val args = Bundle()
            args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            if (focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return true
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
        clipboard.setPrimaryClip(ClipData.newPlainText("skydive", text))
        if (focused != null) {
            return focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }
        return false
    }

    fun global(action: Int): Boolean = performGlobalAction(action)

    fun openApp(name: String): Boolean {
        val wanted = name.trim().lowercase()
        if (wanted.isEmpty()) return false
        val pm = packageManager
        val intent = Intent(Intent.ACTION_MAIN, null)
        intent.addCategory(Intent.CATEGORY_LAUNCHER)
        val activities = pm.queryIntentActivities(intent, 0)
        var best: String? = null
        for (info in activities) {
            val label = (info.loadLabel(pm) ?: "").toString().lowercase()
            val pkg = info.activityInfo.packageName
            if (label == wanted || pkg.lowercase() == wanted) {
                best = pkg
                break
            }
            if (best == null && (label.contains(wanted) || pkg.lowercase().contains(wanted))) {
                best = pkg
            }
        }
        val pkgName = best ?: return false
        val launch = pm.getLaunchIntentForPackage(pkgName) ?: return false
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        return true
    }

    companion object {
        @Volatile
        var instance: AgentService? = null
    }
}
