package com.termant.app

import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Minimal Gemini Flash JSON router. Only the spoken clause and compact UI labels leave the device. */
object AiClient {
    private const val MODEL = "gemini-2.5-flash"
    private const val API_BASE = "https://generativelanguage.googleapis.com/v1beta/models/"
    private const val MAX_CLAUSE_CHARS = 500
    private const val MAX_UI_CHARS = 10_000
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    // Shared connection pool keeps a warmed TLS connection alive across clauses.
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(4, TimeUnit.SECONDS)
        .writeTimeout(3, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    /** Result is null on transport, HTTP, or JSON errors. */
    fun route(apiKey: String, spokenClause: String, compactUi: String, callback: (JSONObject?) -> Unit) {
        val clause = spokenClause.trim().take(MAX_CLAUSE_CHARS)
        if (apiKey.isBlank() || clause.isBlank()) {
            callback(null)
            return
        }
        val prompt = buildString {
            append(SYSTEM_PROMPT)
            append("\n\nSpoken text: ")
            append(JSONObject.quote(clause))
            append("\nOn-screen elements:\n")
            append(compactUi.take(MAX_UI_CHARS).ifBlank { "(none)" })
        }
        val payload = JSONObject()
            .put("contents", org.json.JSONArray().put(JSONObject()
                .put("role", "user")
                .put("parts", org.json.JSONArray().put(JSONObject().put("text", prompt)))))
            .put("generationConfig", JSONObject()
                .put("temperature", 0)
                .put("maxOutputTokens", 64)
                .put("responseMimeType", "application/json"))
        val request = Request.Builder()
            .url("$API_BASE$MODEL:generateContent?key=${java.net.URLEncoder.encode(apiKey, "UTF-8")}")
            .header("Content-Type", "application/json")
            .post(payload.toString().toRequestBody(jsonType))
            .build()
        client.newCall(request).enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) = callback(null)

            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                response.use {
                    if (!it.isSuccessful) {
                        callback(null)
                        return
                    }
                    val raw = it.body?.string().orEmpty()
                    val result = try {
                        val root = JSONObject(raw)
                        val candidate = root.optJSONArray("candidates")?.optJSONObject(0)
                            ?.optJSONObject("content")?.optJSONArray("parts")?.optJSONObject(0)
                            ?.optString("text")?.trim().orEmpty()
                        parseAction(candidate)
                    } catch (_: Exception) { null }
                    callback(result)
                }
            }
        })
    }

    /** Whitelist the tiny protocol: reject malformed or extra actions rather than guessing. */
    private fun parseAction(text: String): JSONObject? {
        if (text.length > 256) return null
        val obj = try { JSONObject(text) } catch (_: Exception) { return null }
        val keys = obj.keys().asSequence().toList()
        if (keys.size != 1) return null
        return when (keys.single()) {
            "t" -> if (obj.optInt("t", -1) > 0) JSONObject().put("t", obj.getInt("t")) else null
            "type" -> obj.optString("type").takeIf { it.isNotBlank() && it.length <= 4000 }
                ?.let { JSONObject().put("type", it) }
            "scroll" -> obj.optString("scroll").takeIf { it == "up" || it == "down" }
                ?.let { JSONObject().put("scroll", it) }
            "sys" -> obj.optString("sys").takeIf { it in setOf("back", "home", "recents") }
                ?.let { JSONObject().put("sys", it) }
            "none" -> if (obj.optBoolean("none")) JSONObject().put("none", true) else null
            else -> null
        }
    }

    private const val SYSTEM_PROMPT = """
You are a fast Android UI action router. Given the user's spoken text and a numbered list of on-screen elements, respond ONLY with a single compact JSON object and nothing else:
- To tap an element: {"t": <id>}
- To type text into the active input box: {"type": "<exact cleaned text>"}
- To scroll: {"scroll": "up" | "down"}
- To press system button: {"sys": "back" | "home" | "recents"}
- If the spoken phrase is incomplete or just noise, respond: {"none": true}
"""
}
