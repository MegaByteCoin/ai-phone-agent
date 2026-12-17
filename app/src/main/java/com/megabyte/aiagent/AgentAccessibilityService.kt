package com.megabyte.aiagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

class AgentAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: AgentAccessibilityService? = null
    }

    private val executor = Executors.newSingleThreadExecutor()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
    }

    override fun onInterrupt() {
    }

    override fun onDestroy() {
        instance = null
        super.onDestroy()
    }

    fun getScreenWidth(): Int = resources.displayMetrics.widthPixels
    fun getScreenHeight(): Int = resources.displayMetrics.heightPixels

    fun performTap(normX: Int, normY: Int) {
        val x = (normX.coerceIn(0, 1000) / 1000f) * getScreenWidth()
        val y = (normY.coerceIn(0, 1000) / 1000f) * getScreenHeight()
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 80)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    fun performSwipe(nx1: Int, ny1: Int, nx2: Int, ny2: Int) {
        val w = getScreenWidth()
        val h = getScreenHeight()
        val x1 = (nx1.coerceIn(0, 1000) / 1000f) * w
        val y1 = (ny1.coerceIn(0, 1000) / 1000f) * h
        val x2 = (nx2.coerceIn(0, 1000) / 1000f) * w
        val y2 = (ny2.coerceIn(0, 1000) / 1000f) * h
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, 350)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    fun performTypeText(text: String) {
        val root = rootInActiveWindow ?: return
        val focused = findFocusedNode(root)
        if (focused != null) {
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }
    }

    private fun findFocusedNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isFocused && node.isEditable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val res = findFocusedNode(child)
            if (res != null) return res
        }
        if (node.isEditable) return node
        return null
    }

    fun dumpScreenElements(): String {
        val root = rootInActiveWindow ?: return ""
        val sb = StringBuilder()
        val w = getScreenWidth().coerceAtLeast(1)
        val h = getScreenHeight().coerceAtLeast(1)
        traverseNodes(root, sb, w, h)
        return sb.toString()
    }

    private fun traverseNodes(node: AccessibilityNodeInfo, sb: StringBuilder, w: Int, h: Int) {
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        if (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            val cx = ((rect.centerX() * 1000f) / w).toInt().coerceIn(0, 1000)
            val cy = ((rect.centerY() * 1000f) / h).toInt().coerceIn(0, 1000)
            val label = if (text.isNotEmpty()) text else desc
            if (label.isNotEmpty() || node.isClickable) {
                sb.append("[$label] (${cx},${cy})\n")
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            traverseNodes(child, sb, w, h)
        }
    }

    fun openAppByName(target: String): Boolean {
        val pm = packageManager
        val clean = target.lowercase().trim()
        val directPkg = when {
            clean.contains("youtube") || clean.contains("ютуб") -> "com.google.android.youtube"
            clean.contains("telegram") || clean.contains("телеграм") -> "org.telegram.messenger"
            clean.contains("chrome") || clean.contains("браузер") || clean.contains("хром") -> "com.android.chrome"
            clean.contains("настройк") || clean.contains("settings") -> "com.android.settings"
            clean.contains("камер") || clean.contains("camera") -> "com.sec.android.app.camera"
            else -> null
        }

        if (directPkg != null) {
            val intent = pm.getLaunchIntentForPackage(directPkg)
            if (intent != null) {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                startActivity(intent)
                return true
            }
        }

        val apps = pm.getInstalledApplications(0)
        for (app in apps) {
            val appName = pm.getApplicationLabel(app).toString().lowercase()
            if (appName.contains(clean) || app.packageName.lowercase().contains(clean)) {
                val intent = pm.getLaunchIntentForPackage(app.packageName)
                if (intent != null) {
                    intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    startActivity(intent)
                    return true
                }
            }
        }
        return false
    }

    fun captureScreenBase64(callback: (String?) -> Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            takeScreenshot(Display.DEFAULT_DISPLAY, executor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    try {
                        val hwBuffer = screenshot.hardwareBuffer
                        val colorSpace = screenshot.colorSpace
                        val wrapBitmap = Bitmap.wrapHardwareBuffer(hwBuffer, colorSpace)
                        val softBitmap = wrapBitmap?.copy(Bitmap.Config.ARGB_8888, false)
                        hwBuffer.close()
                        wrapBitmap?.recycle()

                        if (softBitmap != null) {
                            val scaled = Bitmap.createScaledBitmap(softBitmap, 540, 1170, true)
                            softBitmap.recycle()
                            val baos = ByteArrayOutputStream()
                            scaled.compress(Bitmap.CompressFormat.JPEG, 70, baos)
                            scaled.recycle()
                            val b64 = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                            callback(b64)
                        } else {
                            callback(null)
                        }
                    } catch (_: Exception) {
                        callback(null)
                    }
                }

                override fun onFailure(errorCode: Int) {
                    callback(null)
                }
            })
        } else {
            callback(null)
        }
    }
}
