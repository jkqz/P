package app.prismo.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.prismo.EditorUiState
import app.prismo.EditorViewModel
import app.prismo.imagefx.BlurMode
import app.prismo.imagefx.DateStamp
import app.prismo.imagefx.Duotone
import app.prismo.imagefx.EditSettings
import app.prismo.imagefx.FacePrivacy
import app.prismo.imagefx.FlareStyle
import app.prismo.imagefx.FrameStyle
import app.prismo.imagefx.Look
import app.prismo.update.UpdateState
import app.prismo.update.UpdateViewModel

@Composable
fun EditorScreen(viewModel: EditorViewModel, updates: UpdateViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val updateState by updates.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.open(uri)
    }
    val pickPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TopBar(
                hasPhoto = state.original != null,
                saving = state.saving,
                onOpen = pickPhoto,
                onReset = viewModel::reset,
                onSave = viewModel::save,
            )
            UpdateBanner(updateState, onUpdate = updates::update, onDismiss = updates::dismiss)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (state.original == null && !state.loading) {
                    EmptyState(onPick = pickPhoto)
                } else {
                    PhotoPreview(state, onTap = { x, y ->
                        if (state.settings.flare != FlareStyle.OFF) {
                            viewModel.updateSettings { it.copy(flareX = x, flareY = y) }
                        }
                    })
                }
            }
            if (state.original != null) {
                ControlPanel(
                    state = state,
                    onLook = viewModel::selectLook,
                    onChange = viewModel::updateSettings,
                )
            }
        }
    }
}

@Composable
private fun TopBar(hasPhoto: Boolean, saving: Boolean, onOpen: () -> Unit, onReset: () -> Unit, onSave: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            "Prismo",
            modifier = Modifier.padding(start = 8.dp),
            fontWeight = FontWeight.Bold,
            fontSize = 22.sp,
            color = MaterialTheme.colorScheme.primary,
        )
        Spacer(Modifier.weight(1f))
        TextButton(onClick = onOpen) { Text("Open") }
        if (hasPhoto) {
            TextButton(onClick = onReset) { Text("Reset") }
            Button(onClick = onSave, enabled = !saving) {
                if (saving) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                    Spacer(Modifier.width(8.dp))
                }
                Text(if (saving) "Saving" else "Save")
            }
        }
    }
}

@Composable
private fun UpdateBanner(state: UpdateState, onUpdate: () -> Unit, onDismiss: () -> Unit) {
    if (state is UpdateState.None) return
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                when (state) {
                    is UpdateState.Available -> "Prismo ${state.info.versionName} is available"
                    is UpdateState.Downloading -> "Downloading ${state.info.versionName}…"
                    is UpdateState.NeedsPermission -> "Allow Prismo to install apps, then tap Update"
                    is UpdateState.Installing -> "Installing ${state.info.versionName}…"
                    is UpdateState.Failed -> "Update failed: ${state.reason}"
                    UpdateState.None -> ""
                },
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            when (state) {
                is UpdateState.Available, is UpdateState.NeedsPermission, is UpdateState.Failed -> {
                    TextButton(onClick = onDismiss) { Text("Later") }
                    Button(onClick = onUpdate) { Text(if (state is UpdateState.Failed) "Retry" else "Update") }
                }
                else -> Unit
            }
        }
        if (state is UpdateState.Downloading) {
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun EmptyState(onPick: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
        Text("Cinematic looks, neon glow, film grain", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(
            "Faces can be blurred for privacy. Everything runs on your phone.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onPick) { Text("Choose a photo") }
    }
}

@Composable
private fun PhotoPreview(state: EditorUiState, onTap: (Float, Float) -> Unit) {
    var showOriginal by remember { mutableStateOf(false) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val bitmap = if (showOriginal) state.original else state.rendered ?: state.original
    val currentOnTap by rememberUpdatedState(onTap)
    val currentBitmap by rememberUpdatedState(state.original)
    Box(
        Modifier
            .fillMaxSize()
            .padding(12.dp)
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        showOriginal = true
                        tryAwaitRelease()
                        showOriginal = false
                    },
                    onTap = { offset ->
                        // Map the tap from the letterboxed view into normalized photo coordinates.
                        val img = currentBitmap ?: return@detectTapGestures
                        val scale = minOf(boxSize.width.toFloat() / img.width, boxSize.height.toFloat() / img.height)
                        val left = (boxSize.width - img.width * scale) / 2f
                        val top = (boxSize.height - img.height * scale) / 2f
                        val x = (offset.x - left) / (img.width * scale)
                        val y = (offset.y - top) / (img.height * scale)
                        if (x in 0f..1f && y in 0f..1f) currentOnTap(x, y)
                    },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = if (showOriginal) "Original photo" else "Edited photo",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(12.dp)),
            )
        } else {
            CircularProgressIndicator()
        }
        Text(
            when {
                showOriginal -> "Original"
                state.settings.flare != FlareStyle.OFF -> "Tap to move the flare · hold to compare"
                else -> "Hold to compare"
            },
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(8.dp)
                .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
                .padding(horizontal = 12.dp, vertical = 4.dp),
            style = MaterialTheme.typography.labelMedium,
            color = Color.White,
        )
    }
}

private enum class PanelTab(val label: String) { LOOKS("Looks"), PRIVACY("Blur"), LIGHT("Light"), EFFECTS("Effects") }

@Composable
private fun ControlPanel(
    state: EditorUiState,
    onLook: (Look) -> Unit,
    onChange: ((EditSettings) -> EditSettings) -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)),
    ) {
        TabRow(selectedTabIndex = tab, containerColor = Color.Transparent) {
            PanelTab.entries.forEachIndexed { i, t ->
                Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t.label) })
            }
        }
        Column(
            Modifier
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            when (PanelTab.entries[tab]) {
                PanelTab.LOOKS -> LooksTab(state, onLook, onChange)
                PanelTab.PRIVACY -> PrivacyTab(state, onChange)
                PanelTab.LIGHT -> LightTab(state.settings, onChange)
                PanelTab.EFFECTS -> EffectsTab(state.settings, onChange)
            }
        }
    }
}

@Composable
private fun LooksTab(state: EditorUiState, onLook: (Look) -> Unit, onChange: ((EditSettings) -> EditSettings) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        items(Look.entries) { look ->
            val selected = state.settings.look == look
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { onLook(look) },
            ) {
                val thumb = state.thumbnails[look]
                val shape = RoundedCornerShape(10.dp)
                Box(
                    Modifier
                        .size(76.dp)
                        .clip(shape)
                        .border(
                            if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                            else BorderStroke(1.dp, Color.White.copy(alpha = 0.12f)),
                            shape,
                        )
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    if (thumb != null) {
                        Image(
                            thumb.asImageBitmap(),
                            contentDescription = look.label,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    look.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
    if (state.settings.look != Look.NONE) {
        Spacer(Modifier.height(8.dp))
        LabeledSlider("Strength", state.settings.lookStrength) { v -> onChange { it.copy(lookStrength = v) } }
    }
    Spacer(Modifier.height(8.dp))
    DuotoneControls(state, onChange)
}

@Composable
private fun DuotoneControls(state: EditorUiState, onChange: ((EditSettings) -> EditSettings) -> Unit) {
    val s = state.settings
    SectionTitle("Duotone")
    ChipRow(Duotone.entries, s.duotone, { it.label }) { style -> onChange { it.copy(duotone = style) } }
    if (s.duotone != Duotone.OFF) {
        LabeledSlider("Duotone strength", s.duotoneAmount) { v -> onChange { it.copy(duotoneAmount = v) } }
        val hasPerson = state.analysis?.personMask != null
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.weight(1f)) {
                Text("Background only", style = MaterialTheme.typography.bodyMedium)
                Text(
                    if (hasPerson) "The person keeps their own colours" else "Needs a person in the photo",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = s.duotoneBackgroundOnly,
                enabled = hasPerson,
                onCheckedChange = { on -> onChange { it.copy(duotoneBackgroundOnly = on) } },
            )
        }
    }
}

@Composable
private fun PrivacyTab(state: EditorUiState, onChange: ((EditSettings) -> EditSettings) -> Unit) {
    val s = state.settings
    val analysis = state.analysis
    SectionTitle("Hide faces")
    Text(
        when {
            state.analyzing -> "Looking for faces…"
            analysis == null || analysis.faces.isEmpty() -> "No faces found in this photo"
            analysis.faces.size == 1 -> "1 face found"
            else -> "${analysis.faces.size} faces found"
        },
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    ChipRow(FacePrivacy.entries, s.facePrivacy, { it.label }) { mode -> onChange { it.copy(facePrivacy = mode) } }
    if (s.facePrivacy != FacePrivacy.OFF) {
        LabeledSlider("Strength", s.faceStrength) { v -> onChange { it.copy(faceStrength = v) } }
    }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Background")
    val noPerson = !state.analyzing && analysis?.personMask == null
    if (noPerson) {
        Text(
            "No person found, so blur softens the whole photo",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    ChipRow(BlurMode.entries, s.blurMode, { it.label }) { mode -> onChange { it.copy(blurMode = mode) } }
    LabeledSlider("Background blur", s.backgroundBlur) { v -> onChange { it.copy(backgroundBlur = v) } }
    if (s.blurMode == BlurMode.MOTION) {
        LabeledSlider("Direction", s.blurAngle, valueText = "${(s.blurAngle * 180).toInt()}°") { v ->
            onChange { it.copy(blurAngle = v) }
        }
    }
    LabeledSlider("Dreamy haze", s.haze) { v -> onChange { it.copy(haze = v) } }
}

@Composable
private fun EffectsTab(s: EditSettings, onChange: ((EditSettings) -> EditSettings) -> Unit) {
    LabeledSlider("Film grain", s.grain) { v -> onChange { it.copy(grain = v) } }
    LabeledSlider("Dust & scratches", s.dust) { v -> onChange { it.copy(dust = v) } }
    LabeledSlider("Chromatic aberration", s.chromatic) { v -> onChange { it.copy(chromatic = v) } }
    LabeledSlider("Prism split", s.prism) { v -> onChange { it.copy(prism = v) } }
    LabeledSlider("Glitch", s.glitch) { v -> onChange { it.copy(glitch = v) } }
    LabeledSlider("Vignette", s.vignette) { v -> onChange { it.copy(vignette = v) } }
    LabeledSlider("Scanlines", s.scanlines) { v -> onChange { it.copy(scanlines = v) } }
    LabeledSlider("Rain on glass", s.rain) { v -> onChange { it.copy(rain = v) } }
    LabeledSlider("VHS tape", s.vhs) { v -> onChange { it.copy(vhs = v) } }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Date stamp")
    ChipRow(DateStamp.entries, s.dateStamp, { it.label }) { style -> onChange { it.copy(dateStamp = style) } }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Frame")
    ChipRow(FrameStyle.entries, s.frame, { it.label }) { style -> onChange { it.copy(frame = style) } }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Cinema bars", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = s.letterbox, onCheckedChange = { on -> onChange { it.copy(letterbox = on) } })
    }
}

@Composable
private fun LightTab(s: EditSettings, onChange: ((EditSettings) -> EditSettings) -> Unit) {
    SectionTitle("Lens flare")
    ChipRow(FlareStyle.entries, s.flare, { it.label }) { style -> onChange { it.copy(flare = style) } }
    if (s.flare != FlareStyle.OFF) {
        LabeledSlider("Flare strength", s.flareAmount) { v -> onChange { it.copy(flareAmount = v) } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (s.flareX == null) "Placed on the brightest spot. Tap the photo to move it."
                else "Placed where you tapped.",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (s.flareX != null) {
                TextButton(onClick = { onChange { it.copy(flareX = null, flareY = null) } }) { Text("Auto") }
            }
        }
    }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Glow & light")
    LabeledSlider("Neon glow", s.glow) { v -> onChange { it.copy(glow = v) } }
    LabeledSlider("Halation", s.halation) { v -> onChange { it.copy(halation = v) } }
    LabeledSlider("Light leak", s.lightLeak) { v -> onChange { it.copy(lightLeak = v) } }
    LabeledSlider("Holographic", s.holo) { v -> onChange { it.copy(holo = v) } }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Dreamy")
    LabeledSlider("Sparkles", s.sparkle) { v -> onChange { it.copy(sparkle = v) } }
    LabeledSlider("Bokeh orbs", s.bokeh) { v -> onChange { it.copy(bokeh = v) } }
    LabeledSlider("Double exposure", s.echo) { v -> onChange { it.copy(echo = v) } }
}

@Composable
private fun <T> ChipRow(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
        options.forEach { option ->
            FilterChip(selected = option == selected, onClick = { onSelect(option) }, label = { Text(label(option)) })
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 4.dp))
}

@Composable
private fun LabeledSlider(
    label: String,
    value: Float,
    valueText: String = "${(value * 100).toInt()}",
    onValueChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(
                valueText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(value = value, onValueChange = onValueChange, modifier = Modifier.height(32.dp))
    }
}
