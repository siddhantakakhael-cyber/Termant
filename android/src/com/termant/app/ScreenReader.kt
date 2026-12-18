package com.termant.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.content.ComponentName
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

/**
 * Accessibility bridge for voice-controlled screen actions. Android only binds
 * this service after the user explicitly enables it in Accessibility settings.
 * The cache intentionally contains only clickable controls and editable fields;
 * no screenshots, full view hierarchy, or password text are retained.
 */
class ScreenReader : AccessibilityService() {
    data class UiElement(
        val id: Int,
        val label: String,
        val centerX: Int,
        val centerY: Int,
        val input: Boolean,
        val bounds: Rect
    )

    data class UiSnapshot(val generation: Long, val text: String)

    private data class UiCache(val elements: List<UiElement>, val generation: Long, val text: String)

    override fun onServiceConnected() {
        super.onServiceConnected()
        active.set(this)
        refreshUiCache()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        when (event.eventType) {
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED,
            AccessibilityEvent.TYPE_WINDOWS_CHANGED,
            AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED,
            AccessibilityEvent.TYPE_VIEW_SCROLLED,
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> scheduleRefresh()
        }
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (active.get() === this) active.set(null)
        val oldCache = cache.get()
        cache.set(UiCache(emptyList(), oldCache.generation + 1, ""))
        super.onDestroy()
    }

    private fun scheduleRefresh() {
        mainHandler.removeCallbacks(refreshTask)
        mainHandler.postDelayed(refreshTask, 90L)
    }

    private val refreshTask = Runnable { refreshUiCache() }

    /** Rebuilds a compact, numbered cache from the current application's window. */
    fun refreshUiCache() {
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: run {
            val old = cache.get()
            cache.set(UiCache(emptyList(), old.generation + 1, ""))
            return
        }
        val found = ArrayList<UiElement>(48)
        collect(root, found, 0)
        val elements = found.take(MAX_ELEMENTS)
        val generation = cache.get().generation + 1
        cache.set(UiCache(elements, generation, format(elements)))
    }

    private fun collect(node: AccessibilityNodeInfo, out: MutableList<UiElement>, depth: Int) {
        if (depth > MAX_DEPTH || out.size >= MAX_ELEMENTS) return
        val editable = node.isEditable && !node.isPassword
        if (node.isVisibleToUser && (node.isClickable || editable)) {
            val bounds = Rect()
            node.getBoundsInScreen(bounds)
            if (bounds.width() > 0 && bounds.height() > 0) {
                val raw = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val label = (raw.ifBlank { desc }).ifBlank { if (editable) "Message box" else "Button" }
                    .replace(Regex("\\s+"), " ")
                    .take(MAX_LABEL_CHARS)
                out += UiElement(out.size + 1, label, bounds.centerX(), bounds.centerY(), editable, bounds)
            }
        }
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            collect(child, out, depth + 1)
            child.recycle()
            if (out.size >= MAX_ELEMENTS) break
        }
    }

    /** Exact compact format sent to the intent router. */
    fun compactUiList(): String = cache.get().text

    private fun tapNodeByIdInternal(id: Int): Boolean {
        val item = cache.get().elements.firstOrNull { it.id == id } ?: return false
        val root = rootInActiveWindow ?: return fallbackTap(item.centerX, item.centerY)
        val target = findNodeAt(root, item.centerX, item.centerY, 0)
        var current = target
        var clicked = false
        while (current != null && !clicked) {
            clicked = try { current.isEnabled && current.performAction(AccessibilityNodeInfo.ACTION_CLICK) } catch (_: Exception) { false }
            val parent = if (!clicked) try { current.parent } catch (_: Exception) { null } else null
            if (current !== target) current.recycle()
            current = parent
        }
        if (target != null) target.recycle()
        val result = clicked || fallbackTap(item.centerX, item.centerY)
        refreshAfterAction()
        return result
    }

    /** Writes to the currently focused editable field; password fields are refused. */
    private fun typeTextInFocusedBoxInternal(text: String, append: Boolean): Boolean {
        if (text.isBlank() || text.length > MAX_TYPED_CHARS) return false
        val root = rootInActiveWindow ?: return false
        val node = findFocusedEditable(root, 0) ?: return false
        if (node.isPassword) {
            node.recycle()
            return false
        }
        val value = if (append) node.text?.toString().orEmpty() + text else text
        val args = android.os.Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value)
        }
        val ok = try { node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) } catch (_: Exception) { false }
        node.recycle()
        refreshAfterAction()
        return ok
    }

    /** Performs a vertical swipe using a short gesture path. */
    private fun scrollInternal(direction: String): Boolean {
        val normalized = direction.lowercase(Locale.ROOT)
        if (normalized != "up" && normalized != "down") return false
        val dm = resources.displayMetrics
        val x = dm.widthPixels / 2f
        val top = dm.heightPixels * 0.30f
        val bottom = dm.heightPixels * 0.76f
        val startY = if (normalized == "down") top else bottom
        val endY = if (normalized == "down") bottom else top
        val path = Path().apply { moveTo(x, startY); lineTo(x, endY) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 260L))
            .build()
        val accepted = dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) = refreshAfterAction()
            override fun onCancelled(gestureDescription: GestureDescription?) = refreshAfterAction()
        }, mainHandler)
        return accepted
    }

    private fun globalActionInternal(action: Int): Boolean {
        val ok = try { performGlobalAction(action) } catch (_: Exception) { false }
        refreshAfterAction()
        return ok
    }

    private fun findNodeAt(node: AccessibilityNodeInfo, x: Int, y: Int, depth: Int): AccessibilityNodeInfo? {
        if (depth > MAX_DEPTH) return null
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (!rect.contains(x, y)) return null
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            val found = findNodeAt(child, x, y, depth + 1)
            if (found != null) {
                child.recycle()
                return found
            }
            child.recycle()
        }
        return try { AccessibilityNodeInfo.obtain(node) } catch (_: Exception) { null }
    }

    private fun findFocusedEditable(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > MAX_DEPTH) return null
        if (node.isEditable && node.isFocused && !node.isPassword) return AccessibilityNodeInfo.obtain(node)
        for (i in 0 until node.childCount) {
            val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
            val found = findFocusedEditable(child, depth + 1)
            child.recycle()
            if (found != null) return found
        }
        return null
    }

    private fun fallbackTap(x: Int, y: Int): Boolean {
        val path = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
        return dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0L, 60L)).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) = refreshAfterAction()
                override fun onCancelled(gestureDescription: GestureDescription?) = refreshAfterAction()
            }, mainHandler
        )
    }

    private fun refreshAfterAction() {
        mainHandler.postDelayed({ refreshUiCache() }, ACTION_REFRESH_MS)
    }

    companion object {
        private const val MAX_ELEMENTS = 80
        private const val MAX_DEPTH = 40
        private const val MAX_LABEL_CHARS = 120
        private const val MAX_TYPED_CHARS = 4000
        private const val ACTION_REFRESH_MS = 160L
        private val mainHandler = Handler(Looper.getMainLooper())
        private val active = AtomicReference<ScreenReader?>(null)
        private val cache = AtomicReference(UiCache(emptyList(), 0L, ""))

        @JvmStatic fun current(): ScreenReader? = active.get()

        /** True only when Android has actually bound the dedicated voice-control accessibility service. */
        @JvmStatic fun isEnabled(context: android.content.Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ).orEmpty()
            val expected = ComponentName(context, ScreenReader::class.java)
            return enabled.split(':').any { ComponentName.unflattenFromString(it) == expected }
        }
        @JvmStatic fun cachedUiList(): String = cache.get().text
        @JvmStatic fun uiSnapshot(): UiSnapshot {
            val current = cache.get()
            return UiSnapshot(current.generation, current.text)
        }
        @JvmStatic fun cacheGeneration(): Long = cache.get().generation
        @JvmStatic fun tapNodeById(id: Int): Boolean = active.get()?.tapNodeByIdInternal(id) ?: false
        @JvmStatic fun typeTextInFocusedBox(text: String, append: Boolean): Boolean =
            active.get()?.typeTextInFocusedBoxInternal(text, append) ?: false
        @JvmStatic fun scroll(direction: String): Boolean = active.get()?.scrollInternal(direction) ?: false
        @JvmStatic fun globalAction(action: Int): Boolean = active.get()?.globalActionInternal(action) ?: false
        @JvmStatic fun refreshCachedUi() { active.get()?.refreshUiCache() }

        private fun format(elements: List<UiElement>): String = elements.joinToString("\n") { item ->
            val safe = item.label.replace("\\", "\\\\").replace("\"", "\\\"")
            "[${item.id}] \"$safe\" (${item.centerX}, ${item.centerY})${if (item.input) " [input]" else ""}"
        }
    }
}
