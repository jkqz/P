package app.prismo.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.prismo.EditorUiState
import app.prismo.EditorViewModel
import app.prismo.imagefx.EditSettings
import app.prismo.imagefx.TextFont
import app.prismo.imagefx.TextStyle
import kotlin.math.abs
import kotlin.math.roundToInt

/** Basic corrections. They apply before the look, so any look can be used on top. */
@Composable
fun AdjustTab(s: EditSettings, onChange: ((EditSettings) -> EditSettings) -> Unit) {
    SectionTitle("Light")
    SignedSlider("Exposure", s.exposure) { v -> onChange { it.copy(exposure = v) } }
    SignedSlider("Contrast", s.contrast) { v -> onChange { it.copy(contrast = v) } }
    SignedSlider("Highlights", s.highlights) { v -> onChange { it.copy(highlights = v) } }
    SignedSlider("Shadows", s.shadows) { v -> onChange { it.copy(shadows = v) } }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Colour")
    SignedSlider("Warmth", s.warmth) { v -> onChange { it.copy(warmth = v) } }
    SignedSlider("Tint", s.tint) { v -> onChange { it.copy(tint = v) } }
    SignedSlider("Saturation", s.saturation) { v -> onChange { it.copy(saturation = v) } }
    Spacer(Modifier.height(8.dp))
    SectionTitle("Detail")
    SignedSlider("Clarity", s.clarity) { v -> onChange { it.copy(clarity = v) } }
    LabeledSlider("Sharpen", s.sharpen, onReset = { onChange { it.copy(sharpen = 0f) } }) { v -> onChange { it.copy(sharpen = v) } }
    LabeledSlider("Fade", s.fade, onReset = { onChange { it.copy(fade = 0f) } }) { v -> onChange { it.copy(fade = v) } }
    Text(
        "Double-tap a name to set it back to zero.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** -100..100 with zero in the middle, which it snaps to. */
@Composable
private fun SignedSlider(label: String, value: Float, onValue: (Float) -> Unit) {
    val shown = (value * 100).roundToInt()
    LabeledSlider(
        label,
        value,
        valueText = if (shown > 0) "+$shown" else "$shown",
        valueRange = -1f..1f,
        onReset = { onValue(0f) },
    ) { v -> onValue(if (abs(v) < 0.03f) 0f else v) }
}

private val textColors = listOf(
    "Pink" to 0xFFFF3DCB, "Cyan" to 0xFF3DF5FF, "White" to 0xFFFFFFFF, "Yellow" to 0xFFFFE03D,
    "Orange" to 0xFFFF7A2E, "Red" to 0xFFFF2E4C, "Green" to 0xFF4DFF88, "Violet" to 0xFF9A5CFF, "Black" to 0xFF0B0B11,
)

@Composable
fun TextTab(state: EditorUiState, viewModel: EditorViewModel) {
    var adding by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    val index = state.selectedText ?: -1
    // Undo can take away the selected text.
    val layer = state.settings.texts.getOrNull(index)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Button(onClick = { adding = true }) { Text("Add text") }
        if (layer != null) {
            TextButton(onClick = { editing = true }) { Text("Edit words") }
            TextButton(onClick = { viewModel.removeText(index) }) { Text("Delete") }
        }
    }
    if (layer == null) {
        Text(
            if (state.settings.texts.isEmpty()) "Neon signs, captions and labels in your own words."
            else "Touch a text on the photo to change it.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    } else {
        Spacer(Modifier.height(6.dp))
        SectionTitle("Style")
        ChipRow(TextStyle.entries, layer.style, { it.label }) { v -> viewModel.updateText(index) { it.copy(style = v) } }
        SectionTitle("Font")
        ChipRow(TextFont.entries, layer.font, { it.label }) { v -> viewModel.updateText(index) { it.copy(font = v) } }
        SectionTitle("Colour")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for ((name, argb) in textColors) {
                val selected = layer.color == argb.toInt()
                Box(
                    Modifier
                        .size(36.dp)
                        .clip(CircleShape)
                        .background(Color(argb.toInt()))
                        .border(
                            if (selected) 3.dp else 1.dp,
                            if (selected) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.outline,
                            CircleShape,
                        )
                        .selectable(selected) { viewModel.updateText(index) { it.copy(color = argb.toInt()) } }
                        .semantics { contentDescription = name },
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        LabeledSlider("Size", layer.size, valueRange = MIN_TEXT_SIZE..MAX_TEXT_SIZE) { v ->
            viewModel.updateText(index) { it.copy(size = v) }
        }
        LabeledSlider(
            "Rotation",
            layer.rotation,
            valueText = "${layer.rotation.roundToInt()}°",
            valueRange = -180f..180f,
            onReset = { viewModel.updateText(index) { it.copy(rotation = 0f) } },
        ) { v -> viewModel.updateText(index) { it.copy(rotation = if (abs(v) < 3f) 0f else v) } }
    }

    if (adding) TextDialog("Add text", "", { adding = false }) { viewModel.addText(it) }
    if (editing && layer != null) {
        TextDialog("Edit words", layer.text, { editing = false }) { words -> viewModel.updateText(index) { it.copy(text = words) } }
    }
}

@Composable
private fun TextDialog(title: String, initial: String, onClose: () -> Unit, onDone: (String) -> Unit) {
    var words by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = words,
                onValueChange = { words = it.take(120) },
                maxLines = 4,
                placeholder = { Text("Your words") },
            )
        },
        confirmButton = {
            TextButton(
                enabled = words.isNotBlank(),
                onClick = {
                    onDone(words.trim())
                    onClose()
                },
            ) { Text("Done") }
        },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}
