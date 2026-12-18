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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Close
import androidx.compose.runtime.saveable.rememberSaveable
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
    fun get(key: String): String? = sp.getString(key, null)
    fun put(key: String, value: String) = sp.edit().putString(key, value).apply()

    var uncensoredOnly: Boolean
        get() = sp.getBoolean("uncensored_only", true)
        set(v) = sp.edit().putBoolean("uncensored_only", v).apply()
}

@Composable
fun SettingsScreen(
    prefs: Prefs,
    catalog: Catalog,
    onReloadModels: () -> Unit,
    onClose: () -> Unit,
) {
    var key by remember { mutableStateOf(prefs.apiKey) }
    val clipboard = LocalClipboardManager.current
    var showKey by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    fun saveAndClose() {
        val clean = VeniceApi.cleanKey(key)
        prefs.apiKey = clean
        VeniceApi.keyOverride = clean
        onClose()
    }

    // The phone's Back button also saves, same as Done.
    BackHandler { saveAndClose() }
    LaunchedEffect(Unit) { catalog.refreshBalance() }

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

        BalanceCard(catalog, onRefresh = { scope.launch { catalog.refreshBalance() } })

        HorizontalDivider(color = Line)

        ModelsSection(catalog)
        if (catalog.loadError != null) {
            Text("Couldn't load the model list: ${catalog.loadError}", color = ErrorRed, fontSize = 13.sp)
            OutlinedButton(onClick = onReloadModels, border = BorderStroke(1.dp, Line)) { Text("Try again", color = TextMain) }
        }

        HorizontalDivider(color = Line)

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

        UpdateSection()
        Spacer(Modifier.height(8.dp))
    }
}

/** Venice credit left, as a bar and a percentage (like Inkdrift's meter). */
@Composable
fun BalanceCard(catalog: Catalog, onRefresh: () -> Unit) {
    val pct = catalog.percent
    val barColor = when {
        pct == null -> Line
        pct <= 5 -> ErrorRed
        pct <= 20 -> Color(0xFFFFB74D)
        else -> Color(0xFF7BD88F)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Venice credit", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.weight(1f))
            Text(if (pct != null) "$pct% left" else "—", color = if (pct != null && pct <= 20) barColor else TextMain,
                fontWeight = FontWeight.Bold, fontSize = 15.sp)
        }
        Box(Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Field)) {
            Box(Modifier.fillMaxWidth((pct ?: 0) / 100f).fillMaxHeight().background(barColor))
        }
        val bal = catalog.balance
        Text(
            when {
                catalog.balanceError != null -> "Couldn't read the balance: ${catalog.balanceError}"
                bal == null -> "Loading…"
                else -> "${money(bal, catalog.currency)} left of ${money(catalog.full ?: bal, catalog.currency)} (100% = your balance after the last top-up)"
            },
            color = if (catalog.balanceError != null) ErrorRed else TextDim, fontSize = 13.sp
        )
        if (pct != null && pct <= 10) Text("Credit is low. Top up on venice.ai.", color = barColor, fontSize = 13.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onRefresh, border = BorderStroke(1.dp, Line), shape = RoundedCornerShape(12.dp),
                modifier = Modifier.heightIn(min = 44.dp)) { Text("Refresh", color = TextMain) }
            OutlinedButton(
                onClick = { catalog.balance?.let { catalog.setFull(it) } },
                border = BorderStroke(1.dp, Line), shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 44.dp)
            ) { Text("Count current as 100%", color = TextMain) }
        }
    }
}

fun money(v: Double, currency: String): String =
    if (currency == "USD") "$" + String.format(java.util.Locale.US, "%.2f", v)
    else String.format(java.util.Locale.US, "%.2f", v) + " " + currency.lowercase().replace('_', ' ')

fun priceText(p: Double): String =
    if (p < 0.1) "$" + String.format(java.util.Locale.US, "%.3f", p) else "$" + String.format(java.util.Locale.US, "%.2f", p)

/** Pick a task, see only its short list; open "+ Add models" to browse the rest. */
@Composable
private fun ModelsSection(catalog: Catalog) {
    var task by rememberSaveable { mutableStateOf(Task.IMAGE) }
    var taskMenu by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val isVideo = task == Task.T2V || task == Task.I2V

    Text("Models", color = TextMain, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
    Box {
        OutlinedButton(
            onClick = { taskMenu = true },
            border = BorderStroke(1.dp, Accent), shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
        ) {
            Text(task.label, color = TextMain, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Icon(Icons.Default.ArrowDropDown, contentDescription = "Choose what to set the model for", tint = Accent)
        }
        DropdownMenu(expanded = taskMenu, onDismissRequest = { taskMenu = false }) {
            Task.entries.forEach { t ->
                DropdownMenuItem(text = { Text(t.label) }, onClick = { task = t; taskMenu = false; adding = false })
            }
        }
    }

    Text("My models (tap to use, ✕ to remove)", color = TextDim, fontSize = 13.sp)
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, Line, RoundedCornerShape(16.dp))) {
        val favs = catalog.favorites(task)
        favs.forEachIndexed { i, id ->
            val m = catalog.info(task, id) ?: ModelInfo(id, id, VeniceApi.isUncensoredId(id))
            ModelRow(catalog, task, m, selected = id == catalog.selected(task),
                onClick = { catalog.select(task, id) },
                trailing = {
                    if (id != catalog.selected(task)) {
                        IconButton(onClick = { catalog.removeFavorite(task, id) }) {
                            Icon(Icons.Default.Close, contentDescription = "Remove ${m.name}", tint = TextDim)
                        }
                    }
                })
            if (i < favs.size - 1) HorizontalDivider(color = Line)
        }
    }

    OutlinedButton(
        onClick = {
            adding = !adding
            if (adding && isVideo) scope.launch { catalog.loadVideoPrices(task) }
        },
        border = BorderStroke(1.dp, Line), shape = RoundedCornerShape(12.dp), modifier = Modifier.heightIn(min = 44.dp)
    ) { Text(if (adding) "Close the full list" else "+ Add models", color = Accent) }

    if (adding) AddModels(catalog, task)
}

@Composable
private fun ModelRow(
    catalog: Catalog, task: Task, m: ModelInfo, selected: Boolean,
    onClick: () -> Unit, trailing: @Composable () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .background(if (selected) Color(0xFF2A2116) else Field)
            .clickable { onClick() }
            .heightIn(min = 56.dp)
            .padding(start = 6.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        RadioButton(selected = selected, onClick = onClick, colors = RadioButtonDefaults.colors(selectedColor = Accent))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(m.name, color = TextMain, fontSize = 15.sp)
            if (m.name != m.id) Text(m.id, color = TextDim, fontSize = 11.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val price = catalog.prices[m.id]
                val tier = catalog.tier(task, m.id)
                if (tier != null) Tag(tier, tierColor(tier))
                if (price != null) Text(priceText(price) + if (task == Task.T2V || task == Task.I2V) " min" else "", color = TextDim, fontSize = 12.sp)
                if (m.uncensored) Tag("Uncensored", Accent)
                if (task == Task.T2V || task == Task.I2V) {
                    when (m.audio) {
                        true -> Tag(if (m.audioConfigurable) "Sound on/off" else "Sound", Color(0xFF7FB3FF))
                        false -> Tag("No sound", TextDim)
                        null -> {}
                    }
                }
                if (task == Task.EDIT && m.maxImages > 1) Text("${m.maxImages} photos", color = TextDim, fontSize = 12.sp)
            }
        }
        trailing()
    }
}

fun tierColor(tier: String) = when (tier) {
    "Cheap" -> Color(0xFF7BD88F)
    "Costly" -> Color(0xFFFF8A80)
    else -> Color(0xFFFFD27F)
}

@Composable
fun Tag(text: String, color: Color) {
    Text(
        text, color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier.border(1.dp, color, RoundedCornerShape(10.dp)).padding(horizontal = 7.dp, vertical = 2.dp)
    )
}

/** The full list for one task: search, filters, grouped by price. */
@Composable
private fun AddModels(catalog: Catalog, task: Task) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("All") }
    val isVideo = task == Task.T2V || task == Task.I2V
    val filters = if (isVideo) listOf("All", "Uncensored", "Cheapest", "With sound") else listOf("All", "Uncensored", "Cheapest")

    OutlinedTextField(
        value = query, onValueChange = { query = it }, singleLine = true,
        placeholder = { Text("Search models…", color = TextDim) },
        modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp), colors = fieldColors()
    )
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        filters.forEach { f ->
            val sel = f == filter
            OutlinedButton(
                onClick = { filter = f },
                border = BorderStroke(1.dp, if (sel) Accent else Line), shape = RoundedCornerShape(18.dp),
                modifier = Modifier.heightIn(min = 40.dp)
            ) { Text(f, color = if (sel) Accent else TextMain, fontSize = 13.sp) }
        }
    }

    var list = catalog.list(task).filter {
        query.isBlank() || it.name.contains(query, true) || it.id.contains(query, true)
    }
    if (filter == "Uncensored") list = list.filter { it.uncensored }
    if (filter == "With sound") list = list.filter { it.audio == true }
    val favs = catalog.favorites(task)

    @Composable
    fun group(title: String, items: List<ModelInfo>) {
        if (items.isEmpty()) return
        Text(title, color = if (title in listOf("Cheap", "Mid", "Costly")) tierColor(title) else TextDim,
            fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).border(1.dp, Line, RoundedCornerShape(16.dp))) {
            items.forEachIndexed { i, m ->
                val added = m.id in favs
                ModelRow(catalog, task, m, selected = m.id == catalog.selected(task),
                    onClick = { catalog.select(task, m.id) },
                    trailing = {
                        TextButton(onClick = { if (added) catalog.removeFavorite(task, m.id) else catalog.addFavorite(task, m.id) }) {
                            Text(if (added) "Added" else "+ Add", color = if (added) TextDim else Accent)
                        }
                    })
                if (i < items.size - 1) HorizontalDivider(color = Line)
            }
        }
    }

    if (filter == "Cheapest") {
        group("Cheapest first", list.sortedBy { catalog.prices[it.id] ?: Double.MAX_VALUE })
    } else {
        val byTier = list.groupBy { catalog.tier(task, it.id) ?: "Price unknown" }
        listOf("Cheap", "Mid", "Costly", "Price unknown").forEach { t ->
            group(t, byTier[t].orEmpty().sortedWith(compareBy<ModelInfo>({ !it.uncensored }, { catalog.prices[it.id] ?: 0.0 })))
        }
    }
    if (isVideo && catalog.prices.isEmpty()) Text("Getting video prices from Venice…", color = TextDim, fontSize = 12.sp)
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
