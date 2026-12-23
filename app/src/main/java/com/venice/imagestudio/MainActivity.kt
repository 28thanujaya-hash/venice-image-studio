package com.venice.imagestudio

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.launch

internal val Bg = Color(0xFF0B0C0E)
internal val Card = Color(0xFF15171A)
internal val Field = Color(0xFF1B1E22)
internal val Line = Color(0xFF2A2D33)
internal val TextMain = Color(0xFFECEDEF)
internal val TextDim = Color(0xFFA3A7AE)
internal val Accent = Color(0xFFF2A541)
internal val OnAccent = Color(0xFF1A1307)
internal val ErrorRed = Color(0xFFFF8A80)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(
                colorScheme = darkColorScheme(
                    primary = Accent, onPrimary = OnAccent, background = Bg,
                    surface = Card, onSurface = TextMain, onBackground = TextMain,
                )
            ) {
                Surface(modifier = Modifier.fillMaxSize(), color = Bg) { StudioScreen() }
            }
        }
    }
}

@Composable
fun StudioScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    // Input photo (null = create from description only)
    // Photos to edit: the first is the one changed, the rest give extra details.
    val inputs = remember { mutableStateListOf<Photo>() }
    val inputBitmap: Bitmap? = inputs.firstOrNull()?.bitmap
    // Result
    var resultBytes by remember { mutableStateOf<ByteArray?>(null) }
    var resultBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var showBefore by remember { mutableStateOf(false) }
    // Video result
    var resultVideo by remember { mutableStateOf<java.io.File?>(null) }
    var resultVideoBytes by remember { mutableStateOf<ByteArray?>(null) }
    var videoMode by rememberSaveable { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }

    var prompt by rememberSaveable { mutableStateOf("") }
    // Optional, only used when creating a picture from a description.
    var avoid by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    val prefs = remember { Prefs(context).also { VeniceApi.keyOverride = it.apiKey } }
    var showSettings by remember { mutableStateOf(!VeniceApi.hasKey) }
    val catalog = remember { Catalog(prefs) }
    var reloadTick by remember { mutableIntStateOf(0) }
    val editModels = catalog.list(Task.EDIT)
    val generateModel = catalog.selected(Task.IMAGE)
    val editModel = catalog.selected(Task.EDIT)
    val textVideoModel = catalog.selected(Task.T2V)
    val imageVideoModel = catalog.selected(Task.I2V)
    val textVideoModels = catalog.list(Task.T2V)
    val imageVideoModels = catalog.list(Task.I2V)
    var soundOn by rememberSaveable { mutableStateOf(true) }
    var videoDuration by rememberSaveable { mutableStateOf("") }

    val editMode = inputs.isNotEmpty()
    val maxPhotos = (editModels.firstOrNull { it.id == editModel }?.maxImages ?: 1).coerceIn(1, 10)

    LaunchedEffect(reloadTick) {
        catalog.load()
    }
    LaunchedEffect(Unit) { catalog.refreshBalance() }
    // Start every launch with an empty cache, so no old picture or video file is lying around.
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ImageUtils.clearCache(context) } }
    var sent by remember { mutableStateOf(VeniceApi.lastSent) }
    var showSent by remember { mutableStateOf(false) }

    if (showSettings) {
        SettingsScreen(
            prefs = prefs,
            catalog = catalog,
            onReloadModels = { reloadTick++ },
            onClose = {
                showSettings = false
                when (catalog.lastTask) {
                    Task.T2V, Task.I2V -> videoMode = true
                    Task.IMAGE, Task.EDIT -> videoMode = false
                    null -> {}
                }
                catalog.lastTask = null
                scope.launch { catalog.refreshBalance() }
            },
        )
        return
    }

    fun setInput(bytes: ByteArray) {
        inputs.clear()
        inputs.add(Photo(bytes, ImageUtils.decode(bytes)))
        resultBytes = null
        resultBitmap = null
        showBefore = false
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            try {
                if (resultBitmap != null || resultVideo != null) {
                    resultBytes = null; resultBitmap = null; showBefore = false
                    resultVideo = null; resultVideoBytes = null
                }
                val room = (10 - inputs.size).coerceAtLeast(0)
                uris.take(room).forEach { uri ->
                    val bytes = ImageUtils.loadForUpload(context, uri)
                    inputs.add(Photo(bytes, ImageUtils.decode(bytes)))
                }
                error = if (inputs.size > maxPhotos)
                    "The edit model $editModel takes up to $maxPhotos photo(s). Remove some, or pick another model in Settings." else null
            } catch (e: Exception) {
                error = "Could not open that photo: ${e.message}"
            }
        }
    }
    // Voice typing: Android's speech recogniser fills the description (adds to what's there).
    val speech = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val text = res.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!text.isNullOrBlank()) {
            val wants = Regex("\\b(video|videos|animate|animated|animation|clip)\\b", RegexOption.IGNORE_CASE)
            if (!videoMode && wants.containsMatchIn(text)) videoMode = true
            prompt = if (prompt.isBlank()) text else prompt.trimEnd() + " " + text
        }
    }
    fun speak() {
        val intent = android.content.Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, "Say what you want")
        }
        try {
            speech.launch(intent)
        } catch (e: Exception) {
            Toast.makeText(context, "No voice typing on this phone. Install Google app or Gboard voice.", Toast.LENGTH_LONG).show()
        }
    }

    fun pickPhoto() = picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))

    fun clearAll() {
        inputs.clear()
        resultBytes = null; resultBitmap = null
        resultVideo = null; resultVideoBytes = null
        showBefore = false; error = null
        VeniceApi.lastSent = null; sent = null
        ImageUtils.clearCache(context)
    }

    fun doSave() {
        resultVideoBytes?.let { video ->
            try {
                val name = ImageUtils.saveVideoToGallery(context, video)
                Toast.makeText(context, "Saved to your phone: Movies/VeniceStudio ($name)", Toast.LENGTH_LONG).show()
                clearAll()
            } catch (e: Exception) {
                Toast.makeText(context, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
            }
            return
        }
        val bytes = resultBytes ?: return
        try {
            val name = ImageUtils.saveToGallery(context, bytes)
            Toast.makeText(context, "Saved to your phone: Pictures/VeniceStudio ($name)", Toast.LENGTH_LONG).show()
            clearAll() // start fresh after downloading
        } catch (e: Exception) {
            Toast.makeText(context, "Save failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
    val storagePermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) doSave() else Toast.makeText(context, "Storage permission needed to save", Toast.LENGTH_LONG).show()
    }
    fun save() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        ) {
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        } else doSave()
    }

    fun startJob() {
        if (prompt.isBlank() || busy) return
        busy = true
        error = null
        VeniceApi.lastSent = null; sent = null
        scope.launch {
            if (videoMode) {
                try {
                    val photo = inputs.firstOrNull()?.bytes
                    val model = if (photo != null) imageVideoModel else textVideoModel
                    val list = if (photo != null) imageVideoModels else textVideoModels
                    val durations = list.firstOrNull { it.id == model }?.durations.orEmpty()
                    val duration = videoDuration.takeIf { it in durations } ?: durations.firstOrNull() ?: "5s"
                    progressText = "Sending to Venice…"
                    val info = list.firstOrNull { it.id == model }
                    if (soundOn && info?.audio == false) throw VeniceException(
                        "${info?.name} makes videos without sound. Turn Sound off, or pick a model marked Sound in Settings.")
                    val job = VeniceApi.queueVideo(model, prompt.trim(), duration, photo,
                        audio = if (info?.audioConfigurable == true) soundOn else null)
                    val started = System.currentTimeMillis()
                    var video: ByteArray? = null
                    while (video == null) {
                        if (System.currentTimeMillis() - started > 30 * 60_000L) throw VeniceException("Video took over 30 minutes, gave up")
                        kotlinx.coroutines.delay(5_000)
                        video = VeniceApi.pollVideo(job) { elapsed, expected ->
                            val e = (if (elapsed > 0) elapsed else System.currentTimeMillis() - started) / 1000
                            progressText = if (expected > 0) "Making video… ${e}s of about ${expected / 1000}s"
                            else "Making video… ${e}s"
                        }
                    }
                    resultVideoBytes = video
                    resultVideo = ImageUtils.videoToCache(context, video)
                    resultBytes = null; resultBitmap = null
                } catch (e: Exception) {
                    error = e.message ?: e.toString()
                } finally {
                    busy = false
                    sent = VeniceApi.lastSent
                    progressText = ""
                    catalog.refreshBalance()
                }
                return@launch
            }
            try {
                val photos = inputs.map { it.bytes }
                if (photos.size > maxPhotos) throw VeniceException(
                    "The edit model $editModel takes up to $maxPhotos photo(s). Remove some, or pick another model in Settings.")
                if (photos.isEmpty()) {
                    val limit = catalog.info(Task.IMAGE, generateModel)?.promptLimit ?: VeniceApi.MAX_PROMPT
                    if (avoid.trim().length > limit) throw VeniceException(
                        "\"Things to avoid\" is too long for this model. Keep it to $limit characters or fewer.")
                }
                val out = when {
                    photos.isEmpty() -> VeniceApi.generate(generateModel, prompt.trim(), avoid)
                    photos.size == 1 -> VeniceApi.edit(editModel, prompt.trim(), photos[0])
                    else -> VeniceApi.multiEdit(editModel, prompt.trim(), photos)
                }
                val bmp = ImageUtils.decode(out) ?: throw VeniceException("Got a file that isn't an image")
                resultBytes = out
                resultBitmap = bmp
                showBefore = false
            } catch (e: Exception) {
                error = e.message ?: e.toString()
            } finally {
                busy = false
                sent = VeniceApi.lastSent
                catalog.refreshBalance()
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .systemBarsPadding()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Venice Studio", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
            if (inputBitmap != null && resultBitmap != null) {
                SegmentToggle(showBefore) { showBefore = it }
            }
            if ((inputBitmap != null || resultBitmap != null || resultVideo != null) && !busy) {
                TextButton(onClick = { clearAll() }) { Text("Clear", color = Accent) }
            }
            catalog.percent?.let { pct ->
                Text(
                    "$pct%",
                    color = when { pct <= 5 -> ErrorRed; pct <= 20 -> Color(0xFFFFB74D); else -> TextDim },
                    fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { showSettings = true }
                        .border(1.dp, Line, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 4.dp)
                )
            }
            IconButton(onClick = { showSettings = true }) {
                Icon(Icons.Default.Settings, contentDescription = "Settings", tint = TextMain)
            }
        }

        if (!VeniceApi.hasKey) {
            Text(
                "No API key yet. Open Settings (gear icon) and paste your Venice key.",
                color = ErrorRed, fontSize = 14.sp
            )
        }

        // Image area
        val shown: Bitmap? = when {
            resultBitmap != null && !(showBefore && inputBitmap != null) -> resultBitmap
            else -> inputBitmap
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 280.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(Field)
                .border(
                    BorderStroke(if (shown == null) 2.dp else 1.dp, if (shown == null) Color(0xFF3A3E46) else Line),
                    RoundedCornerShape(22.dp)
                )
                .clickable(enabled = !busy && shown == null && resultVideo == null) { pickPhoto() },
            contentAlignment = Alignment.Center
        ) {
            val video = resultVideo
            if (video != null && !busy) {
                VideoPlayer(video)
            } else if (shown != null) {
                Image(
                    bitmap = shown.asImageBitmap(),
                    contentDescription = if (shown === resultBitmap) "Generated image" else "Your photo",
                    contentScale = ContentScale.FillWidth,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = Accent, modifier = Modifier.size(44.dp))
                    Text(if (videoMode) "Tap to add a photo to animate" else "Tap to add photos to edit",
                        color = TextMain, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (videoMode) "or skip it and just describe the video" else "or skip it and just describe a new image",
                        color = TextDim, fontSize = 14.sp)
                }
            }
            if (busy) {
                Box(Modifier.matchParentSize().background(Color(0x99000000)), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator(color = Accent)
                        Text(
                            if (videoMode) progressText.ifBlank { "Making video…" } else if (editMode) "Editing…" else "Creating…",
                            color = TextMain
                        )
                    }
                }
            }
        }

        // Photo strip: photo 1 is edited, the others add details
        if (inputs.isNotEmpty() && resultBitmap == null && resultVideo == null) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                inputs.forEachIndexed { i, photo ->
                    Box(Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(Field)
                        .border(1.dp, if (i == 0) Accent else Line, RoundedCornerShape(12.dp))) {
                        photo.bitmap?.let {
                            Image(it.asImageBitmap(), contentDescription = "Photo ${i + 1}",
                                contentScale = ContentScale.Crop, modifier = Modifier.matchParentSize())
                        }
                        if (!busy) {
                            Box(
                                Modifier.align(Alignment.TopEnd).padding(2.dp).size(24.dp)
                                    .clip(RoundedCornerShape(50)).background(Color(0xCC000000))
                                    .clickable { inputs.removeAt(i); error = null },
                                contentAlignment = Alignment.Center
                            ) { Icon(Icons.Default.Close, contentDescription = "Remove photo ${i + 1}", tint = TextMain, modifier = Modifier.size(16.dp)) }
                        }
                        Text("${i + 1}", color = TextMain, fontSize = 11.sp,
                            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                                .background(Color(0xCC000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp))
                    }
                }
                if (!busy && inputs.size < 10) {
                    Box(
                        Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)).background(Field)
                            .border(1.dp, Line, RoundedCornerShape(12.dp)).clickable { pickPhoto() },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Default.Add, contentDescription = "Add more photos", tint = Accent) }
                }
            }
            Text(
                if (videoMode) "Video mode: photo 1 is animated; other photos are not used."
                else if (maxPhotos > 1) "Photo 1 is the one edited. Others add details (this model takes up to $maxPhotos)."
                else "This edit model uses 1 photo. Pick a model that takes more in Settings to use several.",
                color = TextDim, fontSize = 12.sp
            )
        }

        // Result actions
        if ((resultBytes != null || resultVideoBytes != null) && !busy) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = { save() },
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent)
                ) { Text("Download", fontWeight = FontWeight.Bold, fontSize = 16.sp) }
                OutlinedIcon(Icons.Default.Share, "Share") {
                    val v = resultVideo
                    if (v != null) ImageUtils.shareVideo(context, v) else resultBytes?.let { ImageUtils.share(context, it) }
                }
                if (resultVideo == null) {
                    OutlinedIcon(Icons.Default.Edit, "Edit this result further") {
                        resultBytes?.let { bytes ->
                            val bmp = ImageUtils.decode(bytes)
                            if (bmp != null) setInput(ImageUtils.toJpeg(bmp))
                        }
                    }
                }
            }
        }

        ModeToggle(videoMode) { videoMode = it; error = null }

        Text(
            when {
                videoMode && editMode -> "Describe how photo 1 should move"
                videoMode -> "Describe the video to create"
                editMode -> "What should change in the photo?"
                else -> "Describe the image to create"
            },
            color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp
        )
        OutlinedTextField(
            value = prompt,
            onValueChange = { new ->
                // Mentioning a video switches to Video automatically.
                val wants = Regex("\\b(video|videos|animate|animated|animation|clip)\\b", RegexOption.IGNORE_CASE)
                if (!videoMode && wants.containsMatchIn(new) && !wants.containsMatchIn(prompt)) videoMode = true
                prompt = new
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp),
            trailingIcon = {
                IconButton(onClick = { speak() }, enabled = !busy) {
                    Icon(
                        androidx.compose.ui.res.painterResource(R.drawable.ic_mic),
                        contentDescription = "Speak the description", tint = Accent
                    )
                }
            },
            placeholder = {
                Text(
                    if (editMode) "e.g. make it a rainy night with neon reflections"
                    else "e.g. a portrait of a woman on a beach at sunset, photorealistic",
                    color = TextDim
                )
            },
            shape = RoundedCornerShape(16.dp),
            colors = fieldColors()
        )

        if (!videoMode && !editMode) {
            Text("Things to avoid (optional)", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            OutlinedTextField(
                value = avoid,
                onValueChange = { avoid = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("e.g. blurry, extra fingers, text, watermark", color = TextDim) },
                shape = RoundedCornerShape(16.dp),
                colors = fieldColors()
            )
            Text("Works with Lustify and some other models. The rest ignore it.", color = TextDim, fontSize = 12.sp)
        }

        val currentModel = when {
            videoMode && editMode -> imageVideoModel
            videoMode -> textVideoModel
            editMode -> editModel
            else -> generateModel
        }
        val currentTask = when {
            videoMode && editMode -> Task.I2V
            videoMode -> Task.T2V
            editMode -> Task.EDIT
            else -> Task.IMAGE
        }
        // Model picker right here: your short list for this task, plus a link to Settings for more.
        var modelMenu by remember { mutableStateOf(false) }
        Box {
            OutlinedButton(
                onClick = { modelMenu = true },
                shape = RoundedCornerShape(20.dp),
                border = BorderStroke(1.dp, Accent),
                modifier = Modifier.heightIn(min = 44.dp)
            ) {
                Text(currentTask.label + ": ", color = TextDim, fontSize = 14.sp)
                Text(catalog.info(currentTask, currentModel)?.name ?: currentModel, color = TextMain, fontSize = 14.sp)
                Icon(Icons.Default.ArrowDropDown, contentDescription = "Change model", tint = Accent)
            }
            DropdownMenu(expanded = modelMenu, onDismissRequest = { modelMenu = false }) {
                catalog.favorites(currentTask).forEach { id ->
                    val m = catalog.info(currentTask, id)
                    val price = catalog.prices[id]
                    val tags = listOfNotNull(
                        catalog.tier(currentTask, id),
                        price?.let { priceText(it) },
                        if (m?.uncensored == true || VeniceApi.isUncensoredId(id)) "uncensored" else null,
                        when (m?.audio) { true -> if (currentTask == Task.T2V || currentTask == Task.I2V) "sound" else null; false -> "no sound"; null -> null },
                    ).joinToString(" · ")
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text((if (id == currentModel) "✓ " else "") + (m?.name ?: id),
                                    fontWeight = if (id == currentModel) FontWeight.Bold else FontWeight.Normal)
                                if (tags.isNotBlank()) Text(tags, fontSize = 12.sp, color = TextDim)
                            }
                        },
                        onClick = { catalog.select(currentTask, id); modelMenu = false }
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(text = { Text("More models in Settings…", color = Accent) },
                    onClick = { modelMenu = false; showSettings = true })
            }
        }

        if (videoMode) {
            val vList = if (editMode) imageVideoModels else textVideoModels
            val durations = vList.firstOrNull { it.id == currentModel }?.durations.orEmpty().ifEmpty { listOf("5s", "10s") }
            val selectedDuration = videoDuration.takeIf { it in durations } ?: durations.first()
            Text("Length", color = TextDim, fontSize = 13.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                durations.forEach { d ->
                    val sel = d == selectedDuration
                    OutlinedButton(
                        onClick = { videoDuration = d },
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, if (sel) Accent else Line),
                        colors = ButtonDefaults.outlinedButtonColors(containerColor = if (sel) Color(0xFF2A2116) else Color.Transparent),
                        modifier = Modifier.heightIn(min = 44.dp)
                    ) { Text(d, color = if (sel) Accent else TextMain) }
                }
            }
        }

        if (videoMode) {
            val vInfo = (if (editMode) imageVideoModels else textVideoModels).firstOrNull { it.id == currentModel }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Sound", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                    Text(
                        when {
                            vInfo?.audio == false -> "This model makes silent videos only."
                            vInfo?.audio == true && vInfo?.audioConfigurable != true -> "This model always adds sound."
                            vInfo?.audio == true -> "This model can add sound."
                            else -> "Venice doesn't say if this model makes sound."
                        },
                        color = if (vInfo?.audio == false && soundOn) ErrorRed else TextDim, fontSize = 13.sp
                    )
                }
                Switch(
                    checked = soundOn,
                    onCheckedChange = {
                        soundOn = it
                        if (it && vInfo?.audio == false)
                            Toast.makeText(context, "${vInfo?.name} can't make sound. Pick a model marked Sound in Settings.", Toast.LENGTH_LONG).show()
                    },
                    colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = OnAccent)
                )
            }
        }

        error?.let { Text(it, color = ErrorRed, fontSize = 14.sp) }

        if (sent != null && !busy) {
            TextButton(onClick = { showSent = true }) { Text("What was sent to Venice", color = Accent) }
        }
        sent?.let { log -> if (showSent) SentDialog(log) { showSent = false } }

        Button(
            onClick = { startJob() },
            enabled = prompt.isNotBlank() && !busy,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Accent, contentColor = OnAccent,
                disabledContainerColor = Color(0xFF3A3E46), disabledContentColor = TextDim
            )
        ) {
            Text(
                when {
                    videoMode && editMode -> "Animate photo"
                    videoMode -> "Create video"
                    editMode -> "Edit photo"
                    else -> "Create image"
                }, fontSize = 17.sp, fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun OutlinedIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.size(52.dp),
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, Line),
        contentPadding = PaddingValues(0.dp)
    ) { Icon(icon, contentDescription = label, tint = TextMain) }
}

@Composable
private fun SegmentToggle(showBefore: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(18.dp)).border(1.dp, Line, RoundedCornerShape(18.dp))
    ) {
        listOf("Before" to true, "After" to false).forEach { (label, value) ->
            val selected = showBefore == value
            Box(
                Modifier
                    .background(if (selected) Line else Color.Transparent)
                    .clickable { onChange(value) }
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) { Text(label, color = if (selected) TextMain else TextDim, fontSize = 13.sp) }
        }
    }
}


/** A photo picked for editing. */
class Photo(val bytes: ByteArray, val bitmap: Bitmap?)

@Composable
private fun ModeToggle(video: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(1.dp, Line, RoundedCornerShape(14.dp))
    ) {
        listOf("Image" to false, "Video" to true).forEach { (label, value) ->
            val selected = video == value
            Box(
                Modifier
                    .weight(1f)
                    .background(if (selected) Accent else Color.Transparent)
                    .clickable { onChange(value) }
                    .padding(vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(label, color = if (selected) OnAccent else TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
            }
        }
    }
}

/** Plays the made video on a loop. */
@Composable
private fun VideoPlayer(file: java.io.File) {
    androidx.compose.ui.viewinterop.AndroidView(
        factory = { ctx ->
            android.widget.VideoView(ctx).apply {
                setMediaController(android.widget.MediaController(ctx).also { it.setAnchorView(this) })
                setOnPreparedListener { mp -> mp.isLooping = true; start() }
                setVideoPath(file.absolutePath)
            }
        },
        update = { view ->
            if (view.tag != file.absolutePath + file.lastModified()) {
                view.tag = file.absolutePath + file.lastModified()
                view.setVideoPath(file.absolutePath)
            }
        },
        modifier = Modifier.fillMaxWidth().aspectRatio(9f / 16f, matchHeightConstraintsFirst = false)
    )
}

/** Shows exactly what the last job sent: read back from the request body, not from the screen. */
@Composable
private fun SentDialog(log: SentLog, onClose: () -> Unit) {
    val time = remember(log) { java.text.SimpleDateFormat("d MMM HH:mm:ss", java.util.Locale.getDefault()).format(java.util.Date(log.time)) }
    val thumbs = remember(log) {
        log.images.map { bytes ->
            val opts = android.graphics.BitmapFactory.Options().apply { inSampleSize = 4 }
            val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val hash = java.security.MessageDigest.getInstance("SHA-256").digest(bytes)
                .take(6).joinToString("") { "%02x".format(it) }
            Triple(bmp, "${bounds.outWidth}×${bounds.outHeight}, ${bytes.size / 1024} KB", hash)
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onClose) { Text("Close", color = Accent) } },
        title = { Text("What was sent to Venice") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Read back from the exact data the app sent at $time. Nothing else went with it.",
                    color = TextDim, fontSize = 13.sp)
                Text("Sent to: ${log.endpoint}  (${log.bodyBytes / 1024} KB in total)", fontSize = 13.sp)
                Text("Photos sent: ${log.images.size}", fontWeight = FontWeight.SemiBold)
                thumbs.forEachIndexed { i, (bmp, size, hash) ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (bmp != null) Image(bmp.asImageBitmap(), contentDescription = "Sent photo ${i + 1}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(96.dp).clip(RoundedCornerShape(10.dp)))
                        Column {
                            Text("Photo ${i + 1}" + if (i == 0 && log.images.size > 1) " (edited)" else "", fontSize = 13.sp)
                            Text(size, color = TextDim, fontSize = 12.sp)
                            Text("ID $hash", color = TextDim, fontSize = 12.sp)
                        }
                    }
                }
                Text("Everything else in the request", fontWeight = FontWeight.SemiBold)
                log.fields.forEach { (k, v) ->
                    Text("$k: $v", fontSize = 13.sp)
                }
                Text("Venice replied: HTTP ${log.responseCode}", fontWeight = FontWeight.SemiBold)
                log.responseHeaders.forEach { (k, v) ->
                    Text("$k: ${runCatching { java.net.URLDecoder.decode(v, "UTF-8") }.getOrDefault(v)}", color = TextDim, fontSize = 12.sp)
                }
            }
        }
    )
}
