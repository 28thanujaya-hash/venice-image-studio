package com.venice.imagestudio

import android.content.Context
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.activity.compose.BackHandler
import kotlinx.coroutines.launch
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Small wrapper around SharedPreferences for the settings. */
class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString("api_key", "") ?: ""
        set(v) = sp.edit().putString("api_key", v).apply()
    var createModel: String
        get() = sp.getString("create_model", VeniceApi.FALLBACK_GENERATE.first()) ?: VeniceApi.FALLBACK_GENERATE.first()
        set(v) = sp.edit().putString("create_model", v).apply()
    var editModel: String
        get() = sp.getString("edit_model", VeniceApi.FALLBACK_EDIT.first()) ?: VeniceApi.FALLBACK_EDIT.first()
        set(v) = sp.edit().putString("edit_model", v).apply()
    var textVideoModel: String
        get() = sp.getString("text_video_model", VeniceApi.FALLBACK_TEXT_VIDEO.first()) ?: VeniceApi.FALLBACK_TEXT_VIDEO.first()
        set(v) = sp.edit().putString("text_video_model", v).apply()
    var imageVideoModel: String
        get() = sp.getString("image_video_model", VeniceApi.FALLBACK_IMAGE_VIDEO.first()) ?: VeniceApi.FALLBACK_IMAGE_VIDEO.first()
        set(v) = sp.edit().putString("image_video_model", v).apply()
    var uncensoredOnly: Boolean
        get() = sp.getBoolean("uncensored_only", true)
        set(v) = sp.edit().putBoolean("uncensored_only", v).apply()
}

@Composable
fun SettingsScreen(
    prefs: Prefs,
    createModels: List<ModelInfo>,
    editModels: List<ModelInfo>,
    textVideoModels: List<ModelInfo>,
    imageVideoModels: List<ModelInfo>,
    modelsError: String?,
    onReloadModels: () -> Unit,
    onClose: () -> Unit,
) {
    var key by remember { mutableStateOf(prefs.apiKey) }
    val clipboard = LocalClipboardManager.current
    var showKey by remember { mutableStateOf(false) }
    var uncensoredOnly by remember { mutableStateOf(prefs.uncensoredOnly) }
    var createModel by remember { mutableStateOf(prefs.createModel) }
    var editModel by remember { mutableStateOf(prefs.editModel) }
    var textVideoModel by remember { mutableStateOf(prefs.textVideoModel) }
    var imageVideoModel by remember { mutableStateOf(prefs.imageVideoModel) }

    fun saveAndClose() {
        val clean = VeniceApi.cleanKey(key)
        prefs.apiKey = clean
        VeniceApi.keyOverride = clean
        prefs.uncensoredOnly = uncensoredOnly
        prefs.createModel = createModel
        prefs.editModel = editModel
        prefs.textVideoModel = textVideoModel
        prefs.imageVideoModel = imageVideoModel
        onClose()
    }

    // The phone's Back button also saves, same as Done.
    BackHandler { saveAndClose() }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().imePadding()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Settings", fontSize = 22.sp, fontWeight = FontWeight.Bold, color = TextMain, modifier = Modifier.weight(1f))
            Button(
                onClick = { saveAndClose() },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent)
            ) { Text("Done", fontWeight = FontWeight.Bold) }
        }

        // API key
        Text("Venice API key", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(
            if (VeniceApi.hasBuiltInKey) "A key is built into this app. Leave this empty to use it, or paste another key to use that instead."
            else "No key is built into this app. Paste your Venice API key here.",
            color = TextDim, fontSize = 13.sp
        )
        // A normal text field: long-press gives Select all, Cut, Copy, Paste.
        OutlinedTextField(
            value = key,
            onValueChange = { key = it },
            placeholder = { Text(if (VeniceApi.hasBuiltInKey) "Using built-in key" else "Paste key", color = TextDim) },
            // Hidden as ••••• by default; Show reveals it.
            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation('*'),
            trailingIcon = {
                TextButton(onClick = { showKey = !showKey }) { Text(if (showKey) "Hide" else "Show", color = Accent) }
            },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp),
            colors = fieldColors(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                onClick = { clipboard.getText()?.text?.let { key = VeniceApi.cleanKey(it) } },
                border = BorderStroke(1.dp, Line), shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 44.dp)
            ) { Text("Paste", color = TextMain) }
            OutlinedButton(
                onClick = { if (key.isNotBlank()) clipboard.setText(AnnotatedString(key)) },
                border = BorderStroke(1.dp, Line), shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 44.dp)
            ) { Text("Copy", color = TextMain) }
            OutlinedButton(
                onClick = { key = "" },
                border = BorderStroke(1.dp, Line), shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 44.dp)
            ) { Text("Clear", color = TextMain) }
        }
        KeyTester(key)

        HorizontalDivider(color = Line)

        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Uncensored models only", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
                Text("Hide the other models in the lists below", color = TextDim, fontSize = 13.sp)
            }
            Switch(
                checked = uncensoredOnly,
                onCheckedChange = { uncensoredOnly = it; prefs.uncensoredOnly = it },
                colors = SwitchDefaults.colors(checkedTrackColor = Accent, checkedThumbColor = OnAccent)
            )
        }

        if (modelsError != null) {
            Text("Couldn't load the model list: $modelsError", color = ErrorRed, fontSize = 13.sp)
            OutlinedButton(onClick = onReloadModels, border = BorderStroke(1.dp, Line)) { Text("Try again", color = TextMain) }
        }

        UpdateSection()

        HorizontalDivider(color = Line)

        ModelList("Model for creating from a description", createModels, uncensoredOnly, createModel) { createModel = it; prefs.createModel = it }
        ModelList("Model for editing a photo", editModels, uncensoredOnly, editModel) { editModel = it; prefs.editModel = it }
        ModelList("Model for video from a description", textVideoModels, uncensoredOnly, textVideoModel) { textVideoModel = it; prefs.textVideoModel = it }
        ModelList("Model for video from a photo", imageVideoModels, uncensoredOnly, imageVideoModel) { imageVideoModel = it; prefs.imageVideoModel = it }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun ModelList(
    title: String,
    all: List<ModelInfo>,
    uncensoredOnly: Boolean,
    selected: String,
    onSelect: (String) -> Unit,
) {
    val filtered = all.filter { !uncensoredOnly || it.uncensored || it.id == selected }
    val shown = if (filtered.isEmpty()) all else filtered
    Text(title, color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, Line, RoundedCornerShape(16.dp))
    ) {
        shown.forEachIndexed { i, m ->
            val isSel = m.id == selected
            Row(
                Modifier.fillMaxWidth()
                    .background(if (isSel) Color(0xFF2A2116) else Field)
                    .clickable { onSelect(m.id) }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 14.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = isSel, onClick = { onSelect(m.id) }, colors = RadioButtonDefaults.colors(selectedColor = Accent))
                Column(Modifier.weight(1f)) {
                    Text(m.name, color = TextMain, fontSize = 15.sp)
                    if (m.name != m.id) Text(m.id, color = TextDim, fontSize = 12.sp)
                    if (m.maxImages > 1) Text("Up to ${m.maxImages} photos", color = Accent, fontSize = 12.sp)
                    if (m.durations.isNotEmpty()) Text("Lengths: ${m.durations.joinToString(", ")}", color = TextDim, fontSize = 12.sp)
                }
                if (m.uncensored) {
                    Text(
                        "Uncensored", color = Accent, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.border(1.dp, Accent, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            if (i < shown.size - 1) HorizontalDivider(color = Line)
        }
    }
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = Accent, unfocusedBorderColor = Color(0xFF3A3E46),
    focusedContainerColor = Field, unfocusedContainerColor = Field,
    focusedTextColor = TextMain, unfocusedTextColor = TextMain, cursorColor = Accent,
)

@Composable
private fun UpdateSection() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("You have build ${Updater.currentBuild}.") }
    var working by remember { mutableStateOf(false) }

    Text("App update", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    Text(status, color = TextDim, fontSize = 13.sp)
    OutlinedButton(
        onClick = {
            if (working) return@OutlinedButton
            working = true
            scope.launch {
                try {
                    status = "Checking GitHub…"
                    val rel = Updater.fetchLatest()
                    if (rel.build <= Updater.currentBuild) {
                        status = "You're up to date (build ${Updater.currentBuild})."
                    } else {
                        status = "Downloading build ${rel.build}…"
                        val apk = Updater.download(context, rel.apkUrl)
                        status = if (Updater.install(context, apk)) "Installing build ${rel.build}…"
                        else "Allow installs from this app, then tap Check for update again."
                    }
                } catch (e: Exception) {
                    status = "Update failed: ${e.message}"
                } finally {
                    working = false
                }
            }
        },
        border = BorderStroke(1.dp, Line),
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.heightIn(min = 48.dp)
    ) { Text(if (working) "Working…" else "Check for update", color = TextMain) }
}

@Composable
private fun KeyTester(key: String) {
    val scope = rememberCoroutineScope()
    var result by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    Button(
        onClick = {
            if (working) return@Button
            working = true
            result = "Testing…"
            scope.launch {
                result = try { VeniceApi.testKey(key) } catch (e: Exception) { "Test failed: ${e.message}" }
                working = false
            }
        },
        shape = RoundedCornerShape(12.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Accent, contentColor = OnAccent),
        modifier = Modifier.heightIn(min = 44.dp)
    ) { Text("Test key", fontWeight = FontWeight.Bold) }
    result?.let {
        SelectionContainerText(it)
    }
}

@Composable
private fun SelectionContainerText(text: String) {
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(text, color = TextDim, fontSize = 13.sp)
    }
}
