package com.venice.imagestudio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** The four things the app can do. Each has its own short "My models" list. */
enum class Task(val label: String, val apiType: String, val prefKey: String) {
    IMAGE("Picture from prompt", "image", "create_model"),
    EDIT("Edit a picture", "inpaint", "edit_model"),
    T2V("Video from prompt", "video", "text_video_model"),
    I2V("Picture to video", "video", "image_video_model"),
}

/**
 * Model lists, the user's short lists, prices and the Venice balance.
 * Idea taken from Inkdrift: keep a short "My models" list, browse the full list only when adding.
 */
class Catalog(private val prefs: Prefs) {

    private val defaults = mapOf(
        Task.IMAGE to listOf("lustify-v8", "lustify-sdxl", "chroma", "venice-sd35"),
        Task.EDIT to listOf("qwen-edit-uncensored", "firered-image-edit", "grok-imagine-edit", "nano-banana-pro-edit"),
        Task.T2V to listOf("wan-2-7-enhanced-text-to-video", "grok-imagine-text-to-video-private", "seedance-2-0-fast-text-to-video-basic"),
        Task.I2V to listOf("wan-2-7-enhanced-image-to-video", "grok-imagine-image-to-video-private", "wan-2-2-enhanced-image-to-video"),
    )

    /** Full model list per task. */
    val models = mutableStateMapOf<Task, List<ModelInfo>>().apply {
        put(Task.IMAGE, VeniceApi.fallback(VeniceApi.FALLBACK_GENERATE))
        put(Task.EDIT, VeniceApi.fallback(VeniceApi.FALLBACK_EDIT, 3))
        put(Task.T2V, VeniceApi.fallback(VeniceApi.FALLBACK_TEXT_VIDEO))
        put(Task.I2V, VeniceApi.fallback(VeniceApi.FALLBACK_IMAGE_VIDEO))
    }

    /** USD price per item (image, edit or video), by model id. */
    val prices = mutableStateMapOf<String, Double>()

    private val selectedMap = mutableStateMapOf<Task, String>().apply {
        Task.entries.forEach { put(it, prefs.get(it.prefKey) ?: defaults.getValue(it).first()) }
    }
    private val favMap = mutableStateMapOf<Task, List<String>>().apply {
        Task.entries.forEach { t ->
            val saved = prefs.get("fav_" + t.name)
            put(t, saved?.split(",")?.filter { it.isNotBlank() } ?: defaults.getValue(t))
        }
    }

    var loadError by mutableStateOf<String?>(null)

    /** The task whose model was last picked in Settings, so the main screen can switch to it. */
    var lastTask by mutableStateOf<Task?>(null)

    fun list(task: Task): List<ModelInfo> = models[task].orEmpty()
    fun info(task: Task, id: String): ModelInfo? = list(task).firstOrNull { it.id == id }

    fun selected(task: Task): String = selectedMap[task] ?: defaults.getValue(task).first()
    fun select(task: Task, id: String) {
        selectedMap[task] = id
        lastTask = task
        prefs.put(task.prefKey, id)
        if (id !in favorites(task)) addFavorite(task, id)
    }

    /** "My models": the user's short list, plus the one in use. */
    fun favorites(task: Task): List<String> {
        val f = favMap[task].orEmpty()
        val sel = selected(task)
        return if (sel in f) f else listOf(sel) + f
    }
    fun addFavorite(task: Task, id: String) {
        val f = favMap[task].orEmpty()
        if (id in f) return
        favMap[task] = f + id
        prefs.put("fav_" + task.name, favMap[task]!!.joinToString(","))
    }
    fun removeFavorite(task: Task, id: String) {
        favMap[task] = favMap[task].orEmpty() - id
        prefs.put("fav_" + task.name, favMap[task]!!.joinToString(","))
    }

    /** Cheap / Mid / Costly, by thirds of the known prices for that task. */
    fun tier(task: Task, id: String): String? {
        val p = prices[id] ?: return null
        val known = list(task).mapNotNull { prices[it.id] }.sorted()
        if (known.size < 3) return null
        val low = known[known.size / 3]
        val high = known[(known.size * 2) / 3]
        return when {
            p <= low -> "Cheap"
            p >= high -> "Costly"
            else -> "Mid"
        }
    }

    suspend fun load() {
        loadError = null
        runCatching { VeniceApi.listModels("image") }
            .onSuccess { if (it.isNotEmpty()) models[Task.IMAGE] = it }
            .onFailure { loadError = it.message }
        runCatching { VeniceApi.listModels("inpaint") }
            .onSuccess { if (it.isNotEmpty()) models[Task.EDIT] = it }
            .onFailure { loadError = it.message }
        runCatching { VeniceApi.listModels("video") }
            .onSuccess { all ->
                val t = all.filter { it.modelType == "text-to-video" || (it.modelType.isBlank() && "text-to-video" in it.id) }
                val i = all.filter { it.modelType == "image-to-video" || (it.modelType.isBlank() && "image-to-video" in it.id) }
                if (t.isNotEmpty()) models[Task.T2V] = t
                if (i.isNotEmpty()) models[Task.I2V] = i
            }
            .onFailure { loadError = it.message }
        // Image and edit prices come with the model list.
        (list(Task.IMAGE) + list(Task.EDIT)).forEach { m -> m.priceUsd?.let { prices[m.id] = it } }
        // Video prices need a quote each: do the short lists now, the rest when browsing.
        loadVideoPrices(Task.T2V, favorites(Task.T2V))
        loadVideoPrices(Task.I2V, favorites(Task.I2V))
    }

    /** Asks Venice for the price of the shortest video of each model (a few at a time). */
    suspend fun loadVideoPrices(task: Task, ids: List<String> = list(task).map { it.id }) = coroutineScope {
        val gate = Semaphore(6)
        ids.filter { it !in prices }.mapNotNull { id -> info(task, id) }.map { m ->
            async(Dispatchers.IO) {
                gate.withPermit {
                    runCatching { VeniceApi.videoQuote(m) }.getOrNull()?.let { prices[m.id] = it }
                }
            }
        }.awaitAll()
    }

    // ---------- Balance (same idea as Inkdrift's credit meter) ----------

    var balance by mutableStateOf<Double?>(null)
    var currency by mutableStateOf("USD")
    var full by mutableStateOf(prefs.get("balance_full")?.toDoubleOrNull())
    var balanceError by mutableStateOf<String?>(null)

    /** Percent left, measured against the "100%" amount (first balance seen, or the last top-up). */
    val percent: Int?
        get() {
            val b = balance ?: return null
            val f = full ?: return null
            if (f <= 0) return null
            return ((b / f) * 100).toInt().coerceIn(0, 100)
        }

    suspend fun refreshBalance() {
        runCatching { VeniceApi.balance() }
            .onSuccess { (value, cur) ->
                balanceError = null
                balance = value
                currency = cur
                val f = full
                if (f == null || value > f * 1.0001) setFull(value)
            }
            .onFailure { balanceError = it.message }
    }

    fun setFull(value: Double) {
        full = value
        prefs.put("balance_full", value.toString())
    }
}
