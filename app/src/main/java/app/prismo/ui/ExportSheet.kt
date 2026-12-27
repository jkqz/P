package app.prismo.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.prismo.ExportFormat
import app.prismo.ExportOptions
import app.prismo.ExportSize
import kotlin.math.roundToInt

/** Size, format and quality for the saved photo. The choices are remembered. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportSheet(
    options: ExportOptions,
    saving: Boolean,
    onOptions: (ExportOptions) -> Unit,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onBatch: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.surface,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp)
                .navigationBarsPadding(),
        ) {
            Text("Export", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(16.dp))

            SectionTitle("Size")
            ChipRow(ExportSize.entries, options.size, { "${it.label} · ${it.maxEdge}px" }) {
                onOptions(options.copy(size = it))
            }
            Text(
                "Long edge. Smaller photos are never enlarged.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(14.dp))

            SectionTitle("Format")
            ChipRow(ExportFormat.entries, options.format, { it.label }) { onOptions(options.copy(format = it)) }
            Text(
                when (options.format) {
                    ExportFormat.JPEG -> "Works everywhere."
                    ExportFormat.PNG -> "Lossless, much larger files."
                    ExportFormat.WEBP -> "Smaller files at the same quality."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (options.format.lossy) {
                Spacer(Modifier.height(10.dp))
                LabeledSlider(
                    "Quality",
                    value = options.quality.toFloat(),
                    valueText = "${options.quality}",
                    valueRange = 60f..100f,
                    onReset = { onOptions(options.copy(quality = 95)) },
                ) { v -> onOptions(options.copy(quality = v.roundToInt())) }
            }
            Spacer(Modifier.height(20.dp))
            Button(onClick = onSave, enabled = !saving, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("Save to gallery", fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = onBatch, enabled = !saving, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                Text("Apply this edit to more photos")
            }
            Text(
                "Faces and people are found in each photo. Crops, drawn areas and cutout fixes stay with this one.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 6.dp),
            )
        }
    }
}
