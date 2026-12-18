package com.venice.imagestudio

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class VeniceException(message: String) : IOException(message)

/** maxImages = how many photos an edit model can take at once (1 for create models). */
data class ModelInfo(val id: String, val name: String, val uncensored: Boolean, val maxImages: Int = 1)

/** Minimal client for the Venice image API. Uses only the Android SDK (no extra libraries). */
object VeniceApi {
    private const val BASE = "https://api.venice.ai/api/v1"

    /** Key typed in Settings. If empty, the key built in from the GitHub secret is used. */
    @Volatile var keyOverride: String = ""

    private val apiKey: String get() = cleanKey(keyOverride).ifBlank { BuildConfig.VENICE_API_KEY }

    /**
     * Cleans a pasted key: keeps only the first line, drops a "VENICE_API_KEY=" style prefix,
     * a "Bearer " prefix, quotes and spaces.
     */
    fun cleanKey(raw: String): String {
        var k = raw.trim().lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
        if (k.startsWith("VENICE_API_KEY", ignoreCase = true) && "=" in k) k = k.substringAfter("=")
        k = k.trim().removePrefix("Bearer ").trim().trim('"', '\'', '`').trim()
        return k.filterNot { it.isWhitespace() }
    }

    val hasBuiltInKey: Boolean get() = BuildConfig.VENICE_API_KEY.isNotBlank()

    val hasKey: Boolean get() = apiKey.isNotBlank()

    /** Fallbacks used if the model list can't be loaded. First entry is the default. */
    val FALLBACK_GENERATE = listOf("lustify-v8", "lustify-v7", "lustify-sdxl", "chroma", "venice-sd35", "qwen-image-2")
    val FALLBACK_EDIT = listOf("qwen-edit-uncensored", "firered-image-edit", "qwen-image-2-edit", "nano-banana-pro-edit")

    fun isUncensoredId(id: String): Boolean {
        val l = id.lowercase()
        return "uncensored" in l || "lustify" in l || "nsfw" in l
    }

    fun fallback(ids: List<String>, maxImages: Int = 1) = ids.map { ModelInfo(it, it, isUncensoredId(it), maxImages) }

    /**
     * Loads models for a type ("image" = create, "inpaint" = edit).
     * Uncensored models come first, then the rest alphabetically.
     */
    suspend fun listModels(type: String): List<ModelInfo> = withContext(Dispatchers.IO) {
        val (code, body) = request("GET", "$BASE/models?type=$type", null)
        if (code !in 200..299) throw VeniceException(errorText(code, body))
        val data = JSONObject(String(body)).optJSONArray("data") ?: JSONArray()
        val models = (0 until data.length()).mapNotNull { i ->
            val o = data.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id")
            if (id.isBlank()) return@mapNotNull null
            val spec = o.optJSONObject("model_spec")
            val name = spec?.optString("name")?.ifBlank { id } ?: id
            val traits = spec?.optJSONArray("traits")
            val traitText = if (traits == null) "" else (0 until traits.length()).joinToString(" ") { traits.optString(it) }
            val uncensored = isUncensoredId(id) || "uncensored" in name.lowercase() || "uncensored" in traitText.lowercase()
            // Venice: constraints.maxInputImages; if missing, 3 (or 1 when combineImages is false).
            val c = spec?.optJSONObject("constraints")
            val maxImages = when {
                c == null -> 1
                c.has("maxInputImages") -> c.optInt("maxInputImages", 1).coerceAtLeast(1)
                c.has("combineImages") && !c.optBoolean("combineImages", true) -> 1
                type == "inpaint" -> 3
                else -> 1
            }
            ModelInfo(id, name, uncensored, maxImages)
        }
        models.sortedWith(compareBy<ModelInfo>({ !it.uncensored }, { it.id }))
    }

    /** Shows what key the app will send, without revealing it all. */
    fun maskedKey(raw: String = keyOverride): String {
        val k = cleanKey(raw).ifBlank { BuildConfig.VENICE_API_KEY }
        if (k.isBlank()) return "(no key)"
        return if (k.length <= 12) "${k.length} characters" else "${k.take(8)}…${k.takeLast(4)} (${k.length} characters)"
    }

    /** Calls an endpoint that needs a valid key and returns a readable report. */
    suspend fun testKey(raw: String): String = withContext(Dispatchers.IO) {
        val k = cleanKey(raw).ifBlank { BuildConfig.VENICE_API_KEY }
        if (k.isBlank()) return@withContext "No key entered."
        val (code, body) = request("GET", "$BASE/api_keys/rate_limits", null, k)
        val text = String(body)
        val head = "Sending key ${maskedKey(raw)}\nVenice answered HTTP $code"
        if (code in 200..299) {
            val data = try { JSONObject(text).optJSONObject("data") } catch (e: Exception) { null }
            val bal = data?.optJSONObject("balances")?.toString() ?: ""
            val tier = data?.optJSONObject("apiTier")?.optString("id") ?: ""
            "$head: key works.\nTier: $tier\nBalances: $bal"
        } else {
            "$head\n${text.take(400)}"
        }
    }

    /** Creates a new image from a text description. Returns image bytes. */
    suspend fun generate(model: String, prompt: String): ByteArray = withContext(Dispatchers.IO) {
        val base = JSONObject()
            .put("model", model)
            .put("prompt", prompt)
            .put("safe_mode", false)
            .put("format", "png")
            .put("return_binary", true)

        // Models size images differently: some take width/height, others aspect_ratio.
        // Try each style in turn and keep the first one the model accepts.
        val attempts = listOf(
            JSONObject(base.toString()).put("width", 1024).put("height", 1024),
            JSONObject(base.toString()).put("aspect_ratio", "1:1"),
            JSONObject(base.toString()),
        )
        var lastError = "Unknown error"
        for (body in attempts) {
            val (code, bytes) = request("POST", "$BASE/image/generate", body)
            if (code in 200..299) return@withContext decodeImageResponse(bytes)
            lastError = errorText(code, bytes)
            if (code != 400) break
        }
        throw VeniceException(lastError)
    }

    /** Edits an existing image according to the prompt. Returns image bytes. */
    suspend fun edit(model: String, prompt: String, imageJpeg: ByteArray): ByteArray = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("model", model)
            .put("prompt", prompt)
            .put("image", Base64.encodeToString(imageJpeg, Base64.NO_WRAP))
            .put("safe_mode", false)
            .put("output_format", "png")
        val (code, bytes) = request("POST", "$BASE/image/edit", body)
        if (code !in 200..299) throw VeniceException(errorText(code, bytes))
        decodeImageResponse(bytes)
    }

    /** Edits using several photos: the first is the one changed, the others give extra details. */
    suspend fun multiEdit(model: String, prompt: String, images: List<ByteArray>): ByteArray = withContext(Dispatchers.IO) {
        val arr = JSONArray()
        images.forEach { arr.put(Base64.encodeToString(it, Base64.NO_WRAP)) }
        val body = JSONObject()
            .put("modelId", model)
            .put("prompt", prompt)
            .put("images", arr)
            .put("safe_mode", false)
            .put("output_format", "png")
        val (code, bytes) = request("POST", "$BASE/image/multi-edit", body)
        if (code !in 200..299) throw VeniceException(errorText(code, bytes))
        decodeImageResponse(bytes)
    }

    /** The API returns raw image bytes, but fall back to JSON {images:[base64]} just in case. */
    private fun decodeImageResponse(bytes: ByteArray): ByteArray {
        if (bytes.isNotEmpty() && bytes[0] == '{'.code.toByte()) {
            val json = JSONObject(String(bytes))
            val b64 = json.optJSONArray("images")?.optString(0)
                ?: throw VeniceException("No image in response")
            return Base64.decode(b64.substringAfter(","), Base64.DEFAULT)
        }
        return bytes
    }

    private fun errorText(code: Int, body: ByteArray): String {
        val msg = try {
            val j = JSONObject(String(body))
            j.optString("error").ifBlank { j.optString("message") }.ifBlank { j.toString() }
        } catch (e: Exception) {
            String(body).take(300)
        }
        val hint = when (code) {
            401 -> "Venice rejected the API key (sent ${maskedKey()}). Open Settings and tap Test key. "
            402 -> "Not enough Venice credits. "
            422 -> "Venice refused this request. "
            413 -> "Photos too large in total, use fewer. "
            429 -> "Too many requests, wait a moment. "
            503 -> "Model is busy, try again or pick another model. "
            else -> ""
        }
        return "$hint(HTTP $code) $msg".trim()
    }

    private fun request(method: String, url: String, json: JSONObject?, key: String = apiKey): Pair<Int, ByteArray> {
        val conn = URL(url).openConnection() as HttpURLConnection
        try {
            conn.requestMethod = method
            conn.connectTimeout = 30_000
            conn.readTimeout = 300_000
            if (key.isNotBlank()) conn.setRequestProperty("Authorization", "Bearer $key")
            conn.setRequestProperty("User-Agent", "VeniceStudio-Android/${BuildConfig.VERSION_NAME}")
            conn.setRequestProperty("Accept", "*/*")
            if (json != null) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Type", "application/json")
                conn.outputStream.use { it.write(json.toString().toByteArray()) }
            }
            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
            return code to bytes
        } finally {
            conn.disconnect()
        }
    }
}
