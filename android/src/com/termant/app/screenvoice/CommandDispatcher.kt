package com.termant.app.screenvoice

import java.util.Locale
import kotlin.math.min

/**
 * Experimental, platform-independent command gate. It never touches Android UI itself.
 * The caller must still verify the foreground package, screen snapshot, editable target,
 * and user consent immediately before executing a returned action.
 */
class CommandDispatcher(
    private val stabilityMs: Long = 250,
    private val dedupMs: Long = 800,
) {
    sealed class Action {
        data class Scroll(val direction: String) : Action()
        data class SystemKey(val name: String) : Action()
        data class Tap(val label: String) : Action()
        data class Type(val text: String) : Action()
        data class Plan(val task: String) : Action()
        object Stop : Action()
    }

    private var turn: Long = Long.MIN_VALUE
    private var candidate = ""
    private var observedAt = 0L
    private var observations = 0
    private var consumed = false
    private var active = true
    private var lastKey = ""
    private var lastAt = Long.MIN_VALUE

    /** One turn ID per utterance; clockMs must be monotonic. */
    fun onPartial(turnId: Long, transcript: String, clockMs: Long): Action? {
        if (!begin(turnId) || consumed) return null
        val normalized = normalize(transcript)
        if (normalized.isEmpty()) {
            candidate = ""
            observations = 0
            return null
        }
        // A stop is deliberately not held behind stability or deduplication.
        if (isStop(normalized)) {
            consumed = true
            return Action.Stop
        }
        if (normalized != candidate || clockMs < observedAt) {
            candidate = normalized
            observedAt = clockMs
            observations = 1
            return null
        }
        observations++
        if (observations < 2 || clockMs - observedAt < stabilityMs) return null
        // Partial guesses must never click or inject text. Only a small explicit
        // set of navigation commands may be proposed before the final result.
        val action = navigation(normalized) ?: return null
        return emit(action, clockMs)
    }

    fun onFinal(turnId: Long, transcript: String, clockMs: Long): Action? {
        if (!begin(turnId) || consumed) return null
        val normalized = normalize(transcript)
        if (isStop(normalized)) {
            consumed = true
            return Action.Stop
        }
        val action = navigation(normalized) ?: parseFinal(transcript) ?: planFinal(transcript)
        if (action == null) { consumed = true; return null }
        return emit(action, clockMs)
    }

    /** Explicitly arm a new session. A cancelled session cannot be revived by a late callback. */
    fun start() {
        turn = Long.MIN_VALUE
        candidate = ""
        observations = 0
        consumed = false
        lastKey = ""
        lastAt = Long.MIN_VALUE
        active = true
    }

    /** Drop all pending recognition callbacks when the session loses mic ownership. */
    fun cancel() {
        active = false
        candidate = ""
        observations = 0
        consumed = true
    }

    // IDs must increase within a session. Reject callbacks from an older utterance.
    private fun begin(id: Long): Boolean {
        if (!active || id < turn) return false
        if (id == turn) return true
        turn = id
        candidate = ""
        observedAt = 0L
        observations = 0
        consumed = false
        return true
    }

    private fun emit(action: Action, now: Long): Action? {
        val key = action.toString()
        consumed = true // even a duplicate final may not re-trigger this utterance
        if (key == lastKey && now >= lastAt && now - lastAt < dedupMs) return null
        lastKey = key
        lastAt = now
        return action
    }

    private fun navigation(s: String): Action? = when (s) {
        "scroll down", "नीचे स्क्रॉल", "नीचे स्क्रॉल करो" -> Action.Scroll("down")
        "scroll up", "ऊपर स्क्रॉल", "ऊपर स्क्रॉल करो" -> Action.Scroll("up")
        "back", "go back", "पीछे" -> Action.SystemKey("back")
        "home", "go home", "होम" -> Action.SystemKey("home")
        "recents", "recent apps" -> Action.SystemKey("recents")
        else -> null
    }

    private fun parseFinal(raw: String): Action? {
        val s = raw.trim().trimEnd('.', '!', '?', '।').trim()
        if (s.isEmpty() || s.length > 240 || s.any { it == '\n' || it == '\r' || it.isISOControl() }) return null
        val type = Regex("(?iu)^(?:type|write|टाइप|लिखो|लिखें)\\s+(.+)$").matchEntire(s)
        if (type != null) {
            val text = type.groupValues[1].trim()
            // Never handle credentials or codes even when asked.
            if (text.isEmpty() || secret.containsMatchIn(text)) return null
            return Action.Type(text)
        }
        if (negative.containsMatchIn(s)) return null
        val tap = Regex("(?iu)^(?:tap|click|press|टैप|क्लिक)(?:\\s+on)?\\s+(.+)$").matchEntire(s)
            ?: Regex("(?iu)^(.+?)\\s+(?:पर\\s+)?(?:टैप|क्लिक|दबाओ|दबाएं)(?:\\s+(?:करो|करें|करिए))?$").matchEntire(s)
            ?: return null
        val label = tap.groupValues[1].trim()
        if (!safeTarget(label)) return null
        return Action.Tap(label)
    }

    /** Model fallback is limited to final explicit navigation requests, never speech partials. */
    private fun planFinal(raw: String): Action? {
        val s = raw.trim().trimEnd('.', '!', '?', '।').trim()
        if (s.length !in 4..240 || s.any { it.isISOControl() } || negative.containsMatchIn(s)
            || sensitive.containsMatchIn(s) || secret.containsMatchIn(s)) return null
        if (!Regex("(?iu)(?:^|[^\\p{L}\\p{N}])(?:open|find|search|select|show|खोलो|खोलें|चुनो|चुनें|ढूंढो|खोजो|chalo|kholo|dhundo)(?:$|[^\\p{L}\\p{N}])").containsMatchIn(s)) return null
        return Action.Plan(s)
    }

    companion object {
        private val negative = Regex("(?iu)(?:^|[^\\p{L}\\p{N}])(?:don't|dont|not|never|cancel|नहीं|नही|मत|nahi|nahin|mat)(?:$|[^\\p{L}\\p{N}])")
        private val sensitive = Regex("(?iu)(?:^|[^\\p{L}\\p{N}])(?:send|submit|post|publish|share|upload|call|dial|pay|payment|buy|order|transfer|delete|remove|erase|clear|confirm|allow|grant|install|uninstall|accept|agree|continue|next|yes|ok|send message|भेजो|भेजें|भेज|मिटाओ|हटाओ|भुगतान|कॉल|खरीदो|अनुमति|हाँ|bhejo|bhejna|hatao)(?:$|[^\\p{L}\\p{N}])")
        private val secret = Regex("(?iu)(?:^|[^\\p{L}\\p{N}])(?:password|passcode|pin|otp|पासवर्ड|ओटीपी)(?:$|[^\\p{L}\\p{N}])")

        private fun normalize(text: String): String = text.trim().trimEnd('.', '!', '?', '।')
            .replace(Regex("\\s+"), " ").lowercase(Locale.ROOT)

        private fun isStop(s: String): Boolean = s == "stop" || s == "stop listening" ||
            s == "रुको" || s == "बंद करो"

        /** No numeric coordinates, control chars, sensitive actions, or multi-step labels. */
        fun safeTarget(label: String): Boolean {
            val s = label.trim()
            if (s.length !in 2..80 || s.all { it.isDigit() } || s.any { it.isISOControl() }) return false
            if (sensitive.containsMatchIn(s) || secret.containsMatchIn(s) || negative.containsMatchIn(s)) return false
            if (Regex("(?iu)(?:\\b(?:and|then|after)\\b|और|फिर)").containsMatchIn(s)) return false
            return true
        }

        /** Extract only a single explicit navigation label for the local fast path. */
        fun directNavigationTarget(raw: String): String? {
            val s = raw.trim().trimEnd('.', '!', '?', '।').trim()
            if (s.length !in 4..240 || s.any { it.isISOControl() } ||
                negative.containsMatchIn(s) || sensitive.containsMatchIn(s) || secret.containsMatchIn(s)) return null
            val prefix = Regex("(?iu)^(?:open|select|show|खोलो|खोलें|चुनो|चुनें|kholo)\\s+(.+)$").matchEntire(s)
            val suffix = Regex("(?iu)^(.+?)\\s+(?:खोलो|खोलें|चुनो|चुनें|kholo)$").matchEntire(s)
            val label = (prefix ?: suffix)?.groupValues?.get(1)?.trim() ?: return null
            return if (safeTarget(label)) label else null
        }

        /** Unique low-edit-distance match only; ambiguity is never guessed. */
        fun fuzzyMatch(request: String, labels: List<String>): Int? {
            val index = fuzzyMatchIndex(request, labels)
            return if (index >= 0) index else null
        }

        /** -1 means no match; -2 means ambiguity and must not trigger a model fallback. */
        fun fuzzyMatchIndex(request: String, labels: List<String>): Int {
            val wanted = normalize(request)
            if (!safeTarget(wanted)) return -1
            var best = Int.MAX_VALUE
            var bestIndex: Int? = null
            var ambiguous = false
            for ((i, label) in labels.withIndex()) {
                val value = normalize(label)
                if (!safeTarget(value)) continue
                val shorter = min(value.length, wanted.length)
                // Short names are exact-only: one wrong letter could be another control.
                val maxDistance = if (shorter < 4) 0 else if (shorter >= 8) 2 else 1
                if (kotlin.math.abs(value.length - wanted.length) > maxDistance) continue
                val distance = editDistance(wanted, value)
                if (distance > maxDistance) continue
                if (distance < best) { best = distance; bestIndex = i; ambiguous = false }
                else if (distance == best) ambiguous = true
            }
            return if (ambiguous) -2 else bestIndex ?: -1
        }

        private fun editDistance(a: String, b: String): Int {
            var previous = IntArray(b.length + 1) { it }
            for (i in a.indices) {
                val current = IntArray(b.length + 1)
                current[0] = i + 1
                for (j in b.indices) current[j + 1] = minOf(
                    current[j] + 1, previous[j + 1] + 1,
                    previous[j] + if (a[i] == b[j]) 0 else 1
                )
                previous = current
            }
            return previous[b.length]
        }
    }
}
