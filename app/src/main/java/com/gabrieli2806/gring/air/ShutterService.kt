package com.gabrieli2806.gring.air

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.Path
import android.graphics.Rect
import android.provider.MediaStore
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Touches the screen for the ring. For a photo it looks only at the phone's own camera, and only to find its button.
 * To scroll it looks only at which app is in front and where. It keeps and sends nothing.
 * The class keeps its first name: with another one Android would take the permission away.
 */
class ShutterService : AccessibilityService() {
    override fun onServiceConnected() { instance = this }
    override fun onUnbind(intent: Intent?): Boolean { instance = null; return super.onUnbind(intent) }
    override fun onDestroy() { instance = null; super.onDestroy() }
    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    private fun camera(): AccessibilityNodeInfo? { val name = cameraPackage(this) ?: return null; return runCatching { rootInActiveWindow }.getOrNull()?.takeIf { it.packageName == name } }
    fun cameraInFront() = camera() != null

    fun shoot(): Boolean {
        val root = camera() ?: return false
        val button = find(root) ?: return false
        val r = Rect().also(button::getBoundsInScreen)
        if (r.isEmpty) return false
        // A real touch: many cameras do not listen to an accessibility click.
        val touch = Path().apply { moveTo(r.exactCenterX(), r.exactCenterY()) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(touch, 0, 60)).build(), null, null)
    }

    /** Moves what is in front one step. [next] is a finger that goes up. Not on GRing, the home screen or the system's own panels. */
    fun swipe(next: Boolean, short: Boolean): Boolean {
        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return false
        val name = root.packageName?.toString() ?: return false
        if (name == packageName || name == "com.android.systemui" || name == home()) return false
        val r = Rect().also(root::getBoundsInScreen)
        if (r.width() < 100 || r.height() < 200) return false
        // Far from the edges, where the system has its own gestures.
        val (low, high) = if (short) .64f to .4f else .72f to .3f
        val x = r.exactCenterX(); val a = r.top + r.height() * low; val b = r.top + r.height() * high
        val path = Path().apply { moveTo(x, if (next) a else b); lineTo(x, if (next) b else a) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, if (short) 260 else 170)).build(), null, null)
    }

    private fun home() = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName

    private fun find(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null; var top = 0; var looked = 0
        val queue = ArrayDeque(listOf(root))
        while (queue.isNotEmpty() && looked++ < 600) {
            val n = queue.removeFirst()
            for (i in 0 until n.childCount) n.getChild(i)?.let(queue::add)
            if (!n.isVisibleToUser) continue
            val id = n.viewIdResourceName.orEmpty().substringAfterLast('/').lowercase()
            val words = "${n.contentDescription ?: ""} ${n.text ?: ""}".lowercase()
            var score = when { id in IDS -> 6; "shutter" in id -> 3; else -> 0 } + if (WORDS.any { it in words }) 3 else 0
            if (score == 0) continue
            if (n.isClickable) score += 2
            if (NOT.any { it in id || it in words }) score -= 5
            if (score > top) { top = score; best = n }
        }
        return best
    }

    companion object {
        @Volatile var instance: ShutterService? = null; private set
        private val IDS = setOf("shutter_button", "center_button", "normal_center_button", "panorama_center_button", "bottom_background_shutter")
        private val WORDS = listOf("shutter", "take picture", "take photo", "take a photo", "capture", "obturador", "disparador", "tomar foto", "hacer foto", "sacar foto", "tomar una foto", "capturar")
        private val NOT = listOf("speed", "velocidad", "sound", "sonido", "setting", "ajuste", "mode", "modo", "video", "vídeo")

        /** The camera that came with the phone. */
        fun cameraPackage(c: Context): String? = c.packageManager.queryIntentActivities(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA), 0)
            .map { it.activityInfo.applicationInfo }.firstOrNull { it.flags and ApplicationInfo.FLAG_SYSTEM != 0 }?.packageName

        fun allowed(c: Context) = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().split(':').any { ComponentName.unflattenFromString(it) == ComponentName(c, ShutterService::class.java) }
    }
}
