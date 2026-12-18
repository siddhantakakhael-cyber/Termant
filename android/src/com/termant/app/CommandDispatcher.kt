package com.termant.app

import android.accessibilityservice.AccessibilityService
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Offline fast path plus asynchronous Gemini routing for completed clauses. */
class CommandDispatcher(
    private val apiKey: () -> String,
    private val onActionExecuted: () -> Unit,
    private val onStopListening: () -> Unit,
    private val onProblem: (String) -> Unit = {}
) {
    private val main = Handler(Looper.getMainLooper())
    private val recentlyDispatched = ConcurrentHashMap<String, Long>()

    /** Partial hypotheses are used only for exact local commands; never send them to the network. */
    fun onPartial(text: String) {
        val command = normalize(text)
        val action = offlineAction(command) ?: return
        if (ScreenReader.current() == null) {
            main.post { onProblem("screen-access") }
            return
        }
        if (command == "stop") {
            if (claim(command)) main.post { onStopListening() }
        } else if (claim(command)) {
            main.post { execute(action) }
        }
    }

    /** Final Vosk segment: instant local command if known, otherwise one small AI request. */
    fun onFinal(text: String) {
        val clause = text.trim().take(MAX_CLAUSE_CHARS)
        if (clause.isBlank()) return
        if (ScreenReader.current() == null) {
            main.post { onProblem("screen-access") }
            return
        }
        val normalized = normalize(clause)
        val action = offlineAction(normalized)
        if (action != null) {
            if (!claim(normalized)) return // final often repeats the already executed partial
            main.post {
                if (normalized == "stop") onStopListening() else execute(action)
            }
            return
        }
        if (!claim(normalized)) return
        val uiSnapshot = ScreenReader.uiSnapshot()
        AiClient.route(apiKey(), clause, uiSnapshot.text) { result ->
            if (result == null) {
                main.post { onProblem("Voice command could not be routed. Check the API key and network.") }
                return@route
            }
            main.post {
                // Element ids are meaningful only for the exact screen snapshot sent to Gemini.
                if (ScreenReader.cacheGeneration() == uiSnapshot.generation) apply(result)
            }
        }
    }

    private fun apply(action: JSONObject) {
        if (action.optBoolean("none")) return
        val success = when {
            action.has("t") -> ScreenReader.tapNodeById(action.optInt("t", -1))
            action.has("type") -> ScreenReader.typeTextInFocusedBox(action.optString("type"), append = false)
            action.has("scroll") -> ScreenReader.scroll(action.optString("scroll"))
            action.has("sys") -> ScreenReader.globalAction(when (action.optString("sys")) {
                "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                else -> return
            })
            else -> false
        }
        if (success) onActionExecuted()
    }

    private fun execute(action: LocalAction) {
        val success = when (action) {
            LocalAction.SCROLL_UP -> ScreenReader.scroll("up")
            LocalAction.SCROLL_DOWN -> ScreenReader.scroll("down")
            LocalAction.BACK -> ScreenReader.globalAction(AccessibilityService.GLOBAL_ACTION_BACK)
            LocalAction.HOME -> ScreenReader.globalAction(AccessibilityService.GLOBAL_ACTION_HOME)
            else -> false
        }
        if (success) onActionExecuted()
    }

    @Synchronized
    private fun claim(phrase: String): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        val previous = recentlyDispatched[phrase]
        if (previous != null && now - previous < DEDUPE_WINDOW_MS) return false
        recentlyDispatched[phrase] = now
        // Drop stale keys so repeated use doesn't grow the map indefinitely.
        if (recentlyDispatched.size > 64) {
            recentlyDispatched.entries.removeIf { now - it.value > DEDUPE_WINDOW_MS }
        }
        return true
    }

    private fun normalize(text: String): String = text.lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
        .trim().replace(Regex("\\s+"), " ")

    private fun offlineAction(text: String): LocalAction? = when (text) {
        "scroll down" -> LocalAction.SCROLL_DOWN
        "scroll up" -> LocalAction.SCROLL_UP
        "back" -> LocalAction.BACK
        "home" -> LocalAction.HOME
        "stop" -> LocalAction.STOP
        else -> null
    }

    private enum class LocalAction { SCROLL_DOWN, SCROLL_UP, BACK, HOME, STOP }

    companion object {
        private const val DEDUPE_WINDOW_MS = 2400L
        private const val MAX_CLAUSE_CHARS = 500
    }
}
