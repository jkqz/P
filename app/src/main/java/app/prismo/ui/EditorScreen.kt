package app.prismo.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconToggleButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.prismo.BatchProgress
import app.prismo.EditorUiState
import app.prismo.EditorViewModel
import app.prismo.imagefx.BlurMode
import app.prismo.imagefx.DateStamp
import app.prismo.imagefx.Duotone
import app.prismo.imagefx.EditSettings
import app.prismo.imagefx.FacePrivacy
import app.prismo.imagefx.FaceTracking
import app.prismo.imagefx.FlareStyle
import app.prismo.imagefx.FrameStyle
import app.prismo.imagefx.Look
import app.prismo.imagefx.MoshStyle
import app.prismo.imagefx.Preset
import app.prismo.imagefx.RedrawStyle
import app.prismo.imagefx.SortDirection
import app.prismo.update.UpdateViewModel

@Composable
fun EditorScreen(viewModel: EditorViewModel, updates: UpdateViewModel) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val updateState by updates.state.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.open(uri)
    }
    val pickPhoto = { picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var comparing by rememberSaveable { mutableStateOf(false) }
    var exportOpen by rememberSaveable { mutableStateOf(false) }
    var blurTool by rememberSaveable { mutableStateOf(BlurTool.NONE) }
    var brushAdds by rememberSaveable { mutableStateOf(true) }
    var brushSize by rememberSaveable { mutableFloatStateOf(0.035f) }
    val batchPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MAX_BATCH)) { uris ->
        viewModel.saveBatch(uris)
    }
    val currentTab = PanelTab.entries[tab]
    val hasPhoto = state.original != null
    val cropping = currentTab == PanelTab.CROP && hasPhoto
    val tool = if (currentTab == PanelTab.PRIVACY && hasPhoto) blurTool else BlurTool.NONE

    LaunchedEffect(cropping) { viewModel.setCropping(cropping) }
    LaunchedEffect(tool) { viewModel.setBrushing(tool == BlurTool.CUTOUT) }
    BackHandler(enabled = cropping) { tab = PanelTab.LOOKS.ordinal }
    BackHandler(enabled = tool != BlurTool.NONE) { blurTool = BlurTool.NONE }

    LaunchedEffect(state.message) {
        val message = state.message ?: return@LaunchedEffect
        val shareUri = state.savedUri
        val result = snackbar.showSnackbar(
            message,
            actionLabel = if (shareUri != null) "Share" else null,
            duration = if (shareUri != null || message.length > 60) SnackbarDuration.Long else SnackbarDuration.Short,
        )
        viewModel.consumeMessage()
        if (result == SnackbarResult.ActionPerformed && shareUri != null) {
            val send = Intent(Intent.ACTION_SEND)
                .setType(context.contentResolver.getType(shareUri) ?: "image/*")
                .putExtra(Intent.EXTRA_STREAM, shareUri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            context.startActivity(Intent.createChooser(send, "Share photo"))
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TopBar(
                state = state,
                comparing = comparing,
                onOpen = pickPhoto,
                onUndo = viewModel::undo,
                onRedo = viewModel::redo,
                onCompare = { comparing = it },
                onReset = viewModel::reset,
                onExport = { exportOpen = true },
            )
            UpdateBanner(
                updateState,
                onUpdate = updates::update,
                onDismiss = updates::dismiss,
                onShowPrompt = updates::showPrompt,
            )
            state.batch?.let { BatchBanner(it, onCancel = viewModel::cancelBatch) }
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    state.original == null && !state.loading -> EmptyState(onPick = pickPhoto)
                    cropping -> CropEditor(state.cropFrame, state.settings.geometry) { crop ->
                        viewModel.updateGeometry { it.copy(crop = crop) }
                    }
                    comparing -> CompareView(state)
                    tool == BlurTool.FACES -> FaceEditor(
                        state,
                        onToggleFace = viewModel::toggleFace,
                        onHideArea = viewModel::hideArea,
                        onRemoveArea = viewModel::removeArea,
                    )
                    tool == BlurTool.CUTOUT -> CutoutEditor(state, brushAdds, brushSize, viewModel::paintCutout)
                    currentTab == PanelTab.TEXT -> TextEditor(state, viewModel::selectText, viewModel::updateText)
                    else -> PhotoPreview(state, onTap = { x, y ->
                        if (state.settings.flare != FlareStyle.OFF) {
                            viewModel.updateSettings { it.copy(flareX = x, flareY = y) }
                        }
                    })
                }
            }
            if (state.original != null) {
                ControlPanel(
                    state = state,
                    tab = tab,
                    onTab = {
                        tab = it
                        blurTool = BlurTool.NONE
                    },
                    viewModel = viewModel,
                    blurTools = {
                        PrivacyTab(
                            state = state,
                            tool = tool,
                            onTool = { picked ->
                                blurTool = picked
                                comparing = false
                                // Choosing faces only makes sense while faces are being hidden.
                                if (picked == BlurTool.FACES && state.settings.facePrivacy == FacePrivacy.OFF) {
                                    viewModel.updateSettings { it.copy(facePrivacy = FacePrivacy.BLUR) }
                                }
                            },
                            brushAdds = brushAdds,
                            onBrushAdds = { brushAdds = it },
                            brushSize = brushSize,
                            onBrushSize = { brushSize = it },
                            onClearBrush = viewModel::clearCutoutFixes,
                            onChange = viewModel::updateSettings,
                        )
                    },
                )
            }
        }
    }

    if (exportOpen) {
        ExportSheet(
            options = state.exportOptions,
            saving = state.saving,
            onOptions = viewModel::setExportOptions,
            onDismiss = { exportOpen = false },
            onSave = {
                exportOpen = false
                viewModel.save()
            },
            onBatch = {
                exportOpen = false
                batchPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            },
        )
    }
}

@Composable
private fun TopBar(
    state: EditorUiState,
    comparing: Boolean,
    onOpen: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onCompare: (Boolean) -> Unit,
    onReset: () -> Unit,
    onExport: () -> Unit,
) {
    val hasPhoto = state.original != null
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = onOpen) { Icon(EditorIcons.Photo, contentDescription = "Open a photo") }
        if (!hasPhoto) {
            Text(
                "przm",
                fontWeight = FontWeight.Bold,
                fontSize = 22.sp,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Spacer(Modifier.weight(1f))
        if (hasPhoto) {
            IconButton(onClick = onUndo, enabled = state.canUndo) {
                Icon(EditorIcons.Undo, contentDescription = "Undo")
            }
            IconButton(onClick = onRedo, enabled = state.canRedo) {
                Icon(EditorIcons.Redo, contentDescription = "Redo")
            }
            IconToggleButton(checked = comparing, onCheckedChange = onCompare) {
                Icon(
                    EditorIcons.Compare,
                    contentDescription = "Compare before and after",
                    tint = if (comparing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
            IconButton(onClick = onReset) { Icon(Icons.Filled.Refresh, contentDescription = "Clear all effects") }
            Button(onClick = onExport, enabled = !state.saving, contentPadding = PaddingValues(horizontal = 14.dp)) {
                if (state.saving) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = Color.Black)
                    Spacer(Modifier.width(8.dp))
                    Text("Saving")
                } else {
                    Text("Export", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

@Composable
private fun BatchBanner(progress: BatchProgress, onCancel: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 4.dp)
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(12.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Saving photo ${minOf(progress.done + 1, progress.total)} of ${progress.total}. Keep przm open.",
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
            )
            TextButton(onClick = onCancel) { Text("Stop") }
        }
        LinearProgressIndicator(
            progress = { progress.done.toFloat() / progress.total },
            modifier = Modifier.fillMaxWidth(),
        )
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
    val edited = state.rendered ?: state.base ?: state.original
    val bitmap = if (showOriginal) state.base ?: state.original else edited
    val currentOnTap by rememberUpdatedState(onTap)
    val currentBitmap by rememberUpdatedState(edited)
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
        Hint(
            when {
                showOriginal -> "Original"
                state.settings.flare != FlareStyle.OFF -> "Tap to move the flare · hold to compare"
                else -> "Hold to compare"
            },
            Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
internal fun Hint(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier = modifier
            .padding(8.dp)
            .background(Color.Black.copy(alpha = 0.55f), RoundedCornerShape(50))
            .padding(horizontal = 12.dp, vertical = 4.dp),
        style = MaterialTheme.typography.labelMedium,
        color = Color.White,
    )
}

/** Before on the left, after on the right, split by a line you can drag. */
@Composable
private fun CompareView(state: EditorUiState) {
    val before = state.base ?: state.original
    val after = state.rendered
    if (before == null || after == null) {
        CircularProgressIndicator()
        return
    }
    var split by remember { mutableFloatStateOf(0.5f) }
    var boxSize by remember { mutableStateOf(IntSize.Zero) }
    val accent = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .fillMaxSize()
            .padding(12.dp)
            .onSizeChanged { boxSize = it }
            .pointerInput(Unit) {
                detectTapGestures { offset -> if (boxSize.width > 0) split = (offset.x / boxSize.width).coerceIn(0f, 1f) }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, amount ->
                    change.consume()
                    if (boxSize.width > 0) split = (split + amount / boxSize.width).coerceIn(0f, 1f)
                }
            },
    ) {
        Image(
            before.asImageBitmap(),
            contentDescription = "Before",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        Image(
            after.asImageBitmap(),
            contentDescription = "After",
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .fillMaxSize()
                .drawWithContent {
                    clipRect(left = size.width * split) { this@drawWithContent.drawContent() }
                },
        )
        val density = LocalDensity.current
        val x = with(density) { (boxSize.width * split).toDp() }
        Box(
            Modifier
                .offset(x = x - 1.dp)
                .width(2.dp)
                .fillMaxHeight()
                .background(Color.White),
        )
        Box(
            Modifier
                .align(Alignment.CenterStart)
                .offset(x = x - 14.dp)
                .size(28.dp)
                .background(accent, CircleShape)
                .border(2.dp, Color.White, CircleShape),
        )
        Hint("Before", Modifier.align(Alignment.TopStart))
        Hint("After", Modifier.align(Alignment.TopEnd))
    }
}

private enum class PanelTab(val label: String) {
    LOOKS("Looks"), ADJUST("Adjust"), CROP("Crop"), PRIVACY("Blur"), LIGHT("Light"), EFFECTS("Effects"), TEXT("Text")
}

/** What touching the photo does while the Blur tab is open. */
private enum class BlurTool { NONE, FACES, CUTOUT }

/** Most photos one batch takes. */
private const val MAX_BATCH = 30

@Composable
private fun ControlPanel(
    state: EditorUiState,
    tab: Int,
    onTab: (Int) -> Unit,
    viewModel: EditorViewModel,
    blurTools: @Composable () -> Unit,
) {
    val onChange = viewModel::updateSettings
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)),
    ) {
        ScrollableTabRow(
            selectedTabIndex = tab,
            containerColor = Color.Transparent,
            edgePadding = 8.dp,
            divider = {},
        ) {
            PanelTab.entries.forEachIndexed { i, t ->
                Tab(
                    selected = tab == i,
                    onClick = { onTab(i) },
                    text = { Text(t.label, fontWeight = if (tab == i) FontWeight.SemiBold else FontWeight.Normal) },
                    selectedContentColor = MaterialTheme.colorScheme.onSurface,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Column(
            Modifier
                .heightIn(max = 300.dp)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
        ) {
            when (PanelTab.entries[tab]) {
                PanelTab.LOOKS -> LooksTab(state, viewModel)
                PanelTab.CROP -> CropTab(state.settings.geometry, viewModel::setAspect, viewModel::updateGeometry)
                PanelTab.ADJUST -> AdjustTab(state.settings, onChange)
                PanelTab.PRIVACY -> blurTools()
                PanelTab.LIGHT -> LightTab(state.settings, onChange)
                PanelTab.EFFECTS -> EffectsTab(state, onChange)
                PanelTab.TEXT -> TextTab(state, viewModel)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun LooksTab(state: EditorUiState, viewModel: EditorViewModel) {
    var naming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<Preset?>(null) }
    SurpriseRow(state, viewModel::surprise)
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        items(Look.entries) { look ->
            LookTile(
                label = look.label,
                thumb = state.thumbnails[look],
                selected = state.settings.look == look,
                modifier = Modifier.clickable { viewModel.selectLook(look) },
            )
        }
    }
    if (state.settings.look != Look.NONE) {
        Spacer(Modifier.height(8.dp))
        LabeledSlider(
            "Look intensity",
            state.settings.lookStrength,
            onReset = { viewModel.setLookIntensity(1f) },
        ) { v -> viewModel.setLookIntensity(v) }
    }
    Spacer(Modifier.height(8.dp))
    DuotoneControls(state, viewModel::updateSettings)
    Spacer(Modifier.height(10.dp))
    SectionTitle("Your looks")
    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), contentPadding = PaddingValues(vertical = 4.dp)) {
        item {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.clickable { naming = true },
            ) {
                Box(
                    Modifier
                        .size(64.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Filled.Add, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
                Spacer(Modifier.height(4.dp))
                Text("Save", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
        }
        items(state.presets, key = { it.name }) { preset ->
            LookTile(
                label = preset.name,
                thumb = state.presetThumbnails[preset.name],
                selected = false,
                size = 64,
                modifier = Modifier.combinedClickable(
                    onClick = { viewModel.applyPreset(preset) },
                    onLongClick = { deleting = preset },
                ),
            )
        }
    }
    if (state.presets.isEmpty()) {
        Text(
            "Save your current edit to reuse it on other photos. Long-press one to delete it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (naming) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { naming = false },
            title = { Text("Save this look") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(24) },
                    singleLine = true,
                    placeholder = { Text("My look") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.savePreset(name.ifBlank { "Look ${state.presets.size + 1}" })
                        naming = false
                    },
                ) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { naming = false }) { Text("Cancel") } },
        )
    }
    deleting?.let { preset ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete “${preset.name}”?") },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.deletePreset(preset)
                    deleting = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }
}

/** The one-tap edit, with what it chose and why next to it. */
@Composable
private fun SurpriseRow(state: EditorUiState, onSurprise: () -> Unit) {
    val picked = state.surprise?.takeIf { it.settings.look == state.settings.look && state.settings != state.settings.cleared() }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Button(onClick = onSurprise, enabled = !state.surprising, contentPadding = PaddingValues(horizontal = 14.dp)) {
            if (state.surprising) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(EditorIcons.Surprise, contentDescription = null, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text("Surprise me", fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            when {
                state.surprising -> "Looking at your photo…"
                picked != null -> "${picked.name}: ${picked.reason}. Tap again for another."
                else -> "Picks the edits that suit this photo"
            },
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LookTile(
    label: String,
    thumb: android.graphics.Bitmap?,
    selected: Boolean,
    modifier: Modifier = Modifier,
    size: Int = 76,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = modifier.width(size.dp)) {
        val shape = RoundedCornerShape(12.dp)
        Box(
            Modifier
                .size(size.dp)
                .clip(shape)
                .border(
                    if (selected) BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
                    else BorderStroke(1.dp, Color.White.copy(alpha = 0.10f)),
                    shape,
                )
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            if (thumb != null) {
                Image(
                    thumb.asImageBitmap(),
                    contentDescription = label,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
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
private fun PrivacyTab(
    state: EditorUiState,
    tool: BlurTool,
    onTool: (BlurTool) -> Unit,
    brushAdds: Boolean,
    onBrushAdds: (Boolean) -> Unit,
    brushSize: Float,
    onBrushSize: (Float) -> Unit,
    onClearBrush: () -> Unit,
    onChange: ((EditSettings) -> EditSettings) -> Unit,
) {
    val s = state.settings
    val analysis = state.analysis
    // While a tool is on, show only its own controls, so they fit without scrolling.
    if (tool != BlurTool.CUTOUT) {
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
        if (s.facePrivacy.eyesOnly) {
            LabeledSlider("Eye cover size", s.eyeSize) { v -> onChange { it.copy(eyeSize = v) } }
        }
        if (s.facePrivacy.hasStrength) {
            LabeledSlider("Strength", s.faceStrength) { v -> onChange { it.copy(faceStrength = v) } }
        }
        ToolChip("Choose faces or draw areas", tool == BlurTool.FACES) { on -> onTool(if (on) BlurTool.FACES else BlurTool.NONE) }
    }
    if (tool == BlurTool.FACES) return
    if (tool == BlurTool.NONE) {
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
    }
    ToolChip("Fix the cutout by hand", tool == BlurTool.CUTOUT) { on -> onTool(if (on) BlurTool.CUTOUT else BlurTool.NONE) }
    if (tool == BlurTool.CUTOUT) {
        Text(
            "Pink stays sharp. Everything else is background.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f)) {
                ChipRow(listOf(true, false), brushAdds, { if (it) "Keep sharp" else "Background" }, onBrushAdds)
            }
            TextButton(onClick = onClearBrush, enabled = s.maskStrokes.isNotEmpty()) { Text("Start over") }
        }
        LabeledSlider("Brush size", brushSize, valueRange = 0.008f..0.12f, valueText = "${(brushSize * 100 / 0.12f).toInt()}") { v ->
            onBrushSize(v)
        }
        return
    }
    LabeledSlider("Dreamy haze", s.haze) { v -> onChange { it.copy(haze = v) } }
}

@Composable
private fun EffectsTab(state: EditorUiState, onChange: ((EditSettings) -> EditSettings) -> Unit) {
    val s = state.settings
    LabeledSlider("Film grain", s.grain) { v -> onChange { it.copy(grain = v) } }
    LabeledSlider("Dust & scratches", s.dust) { v -> onChange { it.copy(dust = v) } }
    LabeledSlider("Chromatic aberration", s.chromatic) { v -> onChange { it.copy(chromatic = v) } }
    LabeledSlider("Prism split", s.prism) { v -> onChange { it.copy(prism = v) } }
    LabeledSlider("Glitch", s.glitch) { v -> onChange { it.copy(glitch = v) } }
    StreakControls(s, state.analysis?.personMask != null, onChange)
    LabeledSlider("Vignette", s.vignette) { v -> onChange { it.copy(vignette = v) } }
    LabeledSlider("Scanlines", s.scanlines) { v -> onChange { it.copy(scanlines = v) } }
    LabeledSlider("Rain on glass", s.rain) { v -> onChange { it.copy(rain = v) } }
    LabeledSlider("VHS tape", s.vhs) { v -> onChange { it.copy(vhs = v) } }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Redraw the photo")
    ChipRow(RedrawStyle.entries, s.redraw, { it.label }) { style -> onChange { it.copy(redraw = style) } }
    if (s.redraw != RedrawStyle.OFF) {
        val name = if (s.redraw == RedrawStyle.ASCII || s.redraw == RedrawStyle.TYPEWRITER) "Character size" else "Dot size"
        LabeledSlider(name, s.redrawSize) { v -> onChange { it.copy(redrawSize = v) } }
    }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Date stamp")
    ChipRow(DateStamp.entries, s.dateStamp, { it.label }) { style -> onChange { it.copy(dateStamp = style) } }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Face tracking")
    if (s.faceTracking != FaceTracking.OFF && !state.analyzing && state.analysis?.faces.isNullOrEmpty()) {
        Text(
            "No faces found in this photo, so there is nothing to track",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    ChipRow(FaceTracking.entries, s.faceTracking, { it.label }) { style -> onChange { it.copy(faceTracking = style) } }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Frame")
    ChipRow(FrameStyle.entries, s.frame, { it.label }) { style -> onChange { it.copy(frame = style) } }
    Spacer(Modifier.height(8.dp))
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Text("Cinema bars", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
        Switch(checked = s.letterbox, onCheckedChange = { on -> onChange { it.copy(letterbox = on) } })
    }
}

/** Datamosh and pixel sort. Their options show up once the effect is on. */
@Composable
private fun StreakControls(s: EditSettings, hasPerson: Boolean, onChange: ((EditSettings) -> EditSettings) -> Unit) {
    LabeledSlider("Datamosh", s.datamosh) { v -> onChange { it.copy(datamosh = v) } }
    if (s.datamosh > 0f) {
        ChipRow(MoshStyle.entries, s.moshStyle, { it.label }) { style -> onChange { it.copy(moshStyle = style) } }
    }
    LabeledSlider("Pixel sort", s.pixelSort) { v -> onChange { it.copy(pixelSort = v) } }
    if (s.pixelSort > 0f) {
        ChipRow(SortDirection.entries, s.sortDirection, { it.label }) { d -> onChange { it.copy(sortDirection = d) } }
    }
    if (hasPerson && (s.datamosh > 0f || s.pixelSort > 0f)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            Text("Keep the person clear", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Switch(
                checked = s.streaksBackgroundOnly,
                onCheckedChange = { on -> onChange { it.copy(streaksBackgroundOnly = on) } },
            )
        }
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
private fun ToolChip(label: String, active: Boolean, onActive: (Boolean) -> Unit) {
    FilterChip(
        selected = active,
        onClick = { onActive(!active) },
        label = { Text(if (active) "Done" else label) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = MaterialTheme.colorScheme.primary,
            selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
        ),
    )
}

@Composable
internal fun <T> ChipRow(options: List<T>, selected: T, label: (T) -> String, onSelect: (T) -> Unit) {
    Row(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.horizontalScroll(rememberScrollState()),
    ) {
        options.forEach { option ->
            FilterChip(
                selected = option == selected,
                onClick = { onSelect(option) },
                label = { Text(label(option)) },
                colors = FilterChipDefaults.filterChipColors(
                    selectedContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
                    selectedLabelColor = MaterialTheme.colorScheme.primary,
                ),
            )
        }
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(bottom = 4.dp))
}

/**
 * A slider with its name and value. With [onReset], double-tapping the row
 * returns the slider to its default.
 */
@Composable
internal fun LabeledSlider(
    label: String,
    value: Float,
    valueText: String = "${(value * 100).toInt()}",
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    onReset: (() -> Unit)? = null,
    onValueChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.then(
                if (onReset != null) Modifier.pointerInput(onReset) { detectTapGestures(onDoubleTap = { onReset() }) }
                else Modifier,
            ),
        ) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(
                valueText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.height(32.dp),
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = MaterialTheme.colorScheme.primary,
                inactiveTrackColor = MaterialTheme.colorScheme.surfaceVariant,
            ),
        )
    }
}
