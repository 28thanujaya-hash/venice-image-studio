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
data class ModelInfo(
    val id: String,
    val name: String,
    val uncensored: Boolean,
    val maxImages: Int = 1,
    /** Video only: allowed lengths such as "5s", "10s". */
    val durations: List<String> = emptyList(),
    /** USD per image / edit, when Venice lists it (video prices come from a quote). */
    val priceUsd: Double? = null,
    /** Video only: null = unknown, true = makes sound, false = silent. */
    val audio: Boolean? = null,
    /** Video only: sound can be switched on or off. */
    val audioConfigurable: Boolean = false,
    /** Video only: "text-to-video", "image-to-video", ... */
    val modelType: String = "",
    val resolutions: List<String> = emptyList(),
)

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

    // Wan 2.7 "enhanced" video models are Venice's uncensored video models.
    val FALLBACK_TEXT_VIDEO = listOf("wan-2-7-enhanced-text-to-video", "wan-2.5-preview-text-to-video")
    val FALLBACK_IMAGE_VIDEO = listOf("wan-2-7-enhanced-image-to-video", "wan-2.5-preview-image-to-video")

    fun isUncensoredId(id: String): Boolean {
        val l = id.lowercase()
        return "uncensored" in l || "lustify" in l || "nsfw" in l || ("video" in l && "enhanced" in l)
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
            val sets = spec?.optJSONArray("model_sets")
            val setText = if (sets == null) "" else (0 until sets.length()).joinToString(" ") { sets.optString(it) }
            val uncensored = isUncensoredId(id) || "uncensored" in name.lowercase() || "uncensored" in traitText.lowercase() ||
                spec?.optBoolean("uncensored") == true || "uncensored" in setText.lowercase()
            // Venice: constraints.maxInputImages; if missing, 3 (or 1 when combineImages is false).
            val c = spec?.optJSONObject("constraints")
            val maxImages = when {
                c == null -> 1
                c.has("maxInputImages") -> c.optInt("maxInputImages", 1).coerceAtLeast(1)
                c.has("combineImages") && !c.optBoolean("combineImages", true) -> 1
                type == "inpaint" -> 3
                else -> 1
            }
            val durArr = c?.optJSONArray("durations")
            val durations = if (durArr == null) emptyList()
            else (0 until durArr.length()).map { durArr.optString(it) }.filter { it.isNotBlank() }
            val pr = spec?.optJSONObject("pricing")
            fun usdOf(o: JSONObject?): Double? = o?.optDouble("usd")?.takeIf { !it.isNaN() }
            val price = usdOf(pr?.optJSONObject("resolutions")?.optJSONObject("1K"))
                ?: usdOf(pr?.optJSONObject("inpaint"))
                ?: usdOf(pr?.optJSONObject("generation"))
            val resArr = c?.optJSONArray("resolutions")
            val resolutions = if (resArr == null) emptyList() else (0 until resArr.length()).map { resArr.optString(it) }
            ModelInfo(
                id, name, uncensored, maxImages, durations,
                priceUsd = price,
                audio = if (c != null && c.has("audio")) c.optBoolean("audio") else null,
                audioConfigurable = c?.optBoolean("audio_configurable") == true,
                modelType = c?.optString("model_type").orEmpty(),
                resolutions = resolutions,
            )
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

    // ---------- Video ----------

    /** Price in USD of the shortest video of this model at 720p (or its lowest resolution). */
    fun videoQuote(m: ModelInfo): Double? {
        val duration = m.durations.firstOrNull { it.endsWith("s") } ?: return null
        val body = JSONObject().put("model", m.id).put("duration", duration)
        when {
            m.resolutions.isEmpty() -> {}
            "720p" in m.resolutions -> body.put("resolution", "720p")
            else -> body.put("resolution", m.resolutions.last())
        }
        val (code, bytes) = request("POST", "$BASE/video/quote", body)
        if (code !in 200..299) return null
        return JSONObject(String(bytes)).optDouble("quote").takeIf { !it.isNaN() }
    }

    /** Current balance in the currency Venice spends first. */
    suspend fun balance(): Pair<Double, String> = withContext(Dispatchers.IO) {
        val (code, bytes) = request("GET", "$BASE/billing/balance", null)
        if (code !in 200..299) throw VeniceException(errorText(code, bytes))
        val j = JSONObject(String(bytes))
        val b = j.optJSONObject("balances") ?: JSONObject()
        val cur = j.optString("consumptionCurrency").ifBlank { "USD" }.uppercase()
        val key = when (cur) {
            "DIEM" -> "diem"
            "BUNDLED_CREDITS" -> "bundledCredits"
            "EARNED_CREDITS" -> "earnedCredits"
            else -> "usd"
        }
        val v = b.optDouble(key).takeIf { !it.isNaN() } ?: b.optDouble("usd").takeIf { !it.isNaN() } ?: 0.0
        v to (if (key == "usd") "USD" else cur)
    }

    data class VideoJob(val queueId: String, val downloadUrl: String?)

    /** Starts a video. imageJpeg = first photo for image-to-video, or null for text-to-video. */
    suspend fun queueVideo(model: String, prompt: String, duration: String, imageJpeg: ByteArray?, audio: Boolean? = null): VideoJob =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("model", model)
                .put("prompt", prompt)
                .put("duration", duration)
            if (audio != null) body.put("audio", audio)
            if (imageJpeg != null) {
                body.put("image_url", "data:image/jpeg;base64," + Base64.encodeToString(imageJpeg, Base64.NO_WRAP))
            }
            val (code, bytes) = request("POST", "$BASE/video/queue", body)
            if (code !in 200..299) throw VeniceException(errorText(code, bytes))
            val j = JSONObject(String(bytes))
            VideoJob(j.getString("queue_id"), j.optString("download_url").ifBlank { null })
        }

    /** One status check. Returns video bytes when done, or null while it's still being made. */
    suspend fun pollVideo(job: VideoJob, onProgress: (elapsedMs: Long, expectedMs: Long) -> Unit): ByteArray? =
        withContext(Dispatchers.IO) {
            val body = JSONObject().put("queue_id", job.queueId).put("delete_media_on_completion", job.downloadUrl == null)
            val (code, type, bytes) = requestTyped("POST", "$BASE/video/retrieve", body)
            if (code !in 200..299) throw VeniceException(errorText(code, bytes))
            if (type.startsWith("video/")) return@withContext bytes
            val j = try { JSONObject(String(bytes)) } catch (e: Exception) { throw VeniceException("Unexpected reply from Venice") }
            val status = j.optString("status")
            if (status.equals("COMPLETED", ignoreCase = true)) {
                val url = job.downloadUrl ?: j.optString("download_url").ifBlank { null }
                    ?: throw VeniceException("Video finished but no download link was given")
                val (c2, _, video) = requestTyped("GET", url, null, key = "")
                if (c2 !in 200..299) throw VeniceException("Video download failed: HTTP $c2")
                return@withContext video
            }
            onProgress(j.optLong("execution_duration"), j.optLong("average_execution_time"))
            null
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
        val (code, _, bytes) = requestTyped(method, url, json, key)
        return code to bytes
    }

    /** Like request, but also returns the response content type. */
    private fun requestTyped(method: String, url: String, json: JSONObject?, key: String = apiKey): Triple<Int, String, ByteArray> {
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
            return Triple(code, conn.contentType ?: "", bytes)
        } finally {
            conn.disconnect()
        }
    }
}
