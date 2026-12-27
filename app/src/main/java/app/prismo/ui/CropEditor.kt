package app.prismo.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.prismo.imagefx.AspectRatio
import app.prismo.imagefx.Box as CropBox
import app.prismo.imagefx.CropMath
import app.prismo.imagefx.Geometry
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Width / height of the crop in normalized frame units, or null when the shape is free. */
private fun normalizedRatio(aspect: AspectRatio, frameWidth: Int, frameHeight: Int): Float? = when (aspect) {
    AspectRatio.FREE -> null
    AspectRatio.ORIGINAL -> 1f
    else -> aspect.ratio!! * frameHeight / frameWidth
}

private sealed interface CropDrag {
    data class Corner(val corner: CropMath.Corner) : CropDrag
    data object Move : CropDrag
}

/**
 * The turned photo with a crop frame on top. Drag a corner to resize, or inside
 * the frame to move it. The rule-of-thirds grid helps with composition.
 */
@Composable
fun CropEditor(frame: Bitmap?, geometry: Geometry, onCrop: (CropBox) -> Unit) {
    if (frame == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val currentGeometry by rememberUpdatedState(geometry)
    val currentOnCrop by rememberUpdatedState(onCrop)
    val handleReach = with(LocalDensity.current) { 36.dp.toPx() }
    val accent = MaterialTheme.colorScheme.primary

    // Where the photo sits inside the view.
    fun imageRect(): Rect {
        if (size == IntSize.Zero) return Rect.Zero
        val scale = minOf(size.width.toFloat() / frame.width, size.height.toFloat() / frame.height)
        val w = frame.width * scale
        val h = frame.height * scale
        val left = (size.width - w) / 2f
        val top = (size.height - h) / 2f
        return Rect(left, top, left + w, top + h)
    }

    Box(
        Modifier
            .fillMaxSize()
            .padding(20.dp)
            .onSizeChanged { size = it }
            .pointerInput(frame) {
                var drag: CropDrag? = null
                var start = currentGeometry.crop
                var total = Offset.Zero
                detectDragGestures(
                    onDragStart = { touch ->
                        val img = imageRect()
                        start = currentGeometry.crop
                        total = Offset.Zero
                        val crop = start.toRect(img)
                        val corners = mapOf(
                            CropMath.Corner.TOP_LEFT to crop.topLeft,
                            CropMath.Corner.TOP_RIGHT to crop.topRight,
                            CropMath.Corner.BOTTOM_LEFT to crop.bottomLeft,
                            CropMath.Corner.BOTTOM_RIGHT to crop.bottomRight,
                        )
                        val nearest = corners.minByOrNull { (_, p) -> hypot(p.x - touch.x, p.y - touch.y) }!!
                        drag = when {
                            hypot(nearest.value.x - touch.x, nearest.value.y - touch.y) <= handleReach ->
                                CropDrag.Corner(nearest.key)
                            crop.contains(touch) -> CropDrag.Move
                            else -> null
                        }
                    },
                    onDragEnd = { drag = null },
                    onDragCancel = { drag = null },
                    onDrag = { change, amount ->
                        val mode = drag ?: return@detectDragGestures
                        change.consume()
                        total += amount
                        val img = imageRect()
                        if (img.width <= 0f || img.height <= 0f) return@detectDragGestures
                        val dx = total.x / img.width
                        val dy = total.y / img.height
                        val ratio = normalizedRatio(currentGeometry.aspect, frame.width, frame.height)
                        currentOnCrop(
                            when (mode) {
                                CropDrag.Move -> CropMath.move(start, dx, dy)
                                is CropDrag.Corner -> CropMath.resize(start, mode.corner, dx, dy, ratio)
                            },
                        )
                    },
                )
            },
    ) {
        Image(
            frame.asImageBitmap(),
            contentDescription = "Photo being cropped",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(Modifier.fillMaxSize()) {
            val img = imageRect()
            val crop = geometry.crop.toRect(img)
            // Dim everything outside the crop.
            val shade = Path().apply {
                fillType = PathFillType.EvenOdd
                addRect(img)
                addRect(crop)
            }
            drawPath(shade, Color.Black.copy(alpha = 0.62f))
            // Rule of thirds.
            val grid = Color.White.copy(alpha = 0.35f)
            for (i in 1..2) {
                val x = crop.left + crop.width * i / 3f
                val y = crop.top + crop.height * i / 3f
                drawLine(grid, Offset(x, crop.top), Offset(x, crop.bottom), strokeWidth = 1.dp.toPx())
                drawLine(grid, Offset(crop.left, y), Offset(crop.right, y), strokeWidth = 1.dp.toPx())
            }
            drawRect(Color.White, crop.topLeft, crop.size, style = Stroke(1.5.dp.toPx()))
            // L-shaped corner handles.
            val len = minOf(22.dp.toPx(), crop.width / 3f, crop.height / 3f)
            val w = 4.dp.toPx()
            for ((corner, sx, sy) in listOf(
                Triple(crop.topLeft, 1f, 1f),
                Triple(crop.topRight, -1f, 1f),
                Triple(crop.bottomLeft, 1f, -1f),
                Triple(crop.bottomRight, -1f, -1f),
            )) {
                drawLine(accent, corner, corner + Offset(len * sx, 0f), strokeWidth = w)
                drawLine(accent, corner, corner + Offset(0f, len * sy), strokeWidth = w)
            }
        }
    }
}

private fun CropBox.toRect(img: Rect) = Rect(
    img.left + left * img.width,
    img.top + top * img.height,
    img.left + right * img.width,
    img.top + bottom * img.height,
)

private operator fun Rect.contains(p: Offset) = p.x in left..right && p.y in top..bottom


/** Controls under the photo while cropping: shape, turn, mirror and straighten. */
@Composable
fun CropTab(
    geometry: Geometry,
    onAspect: (AspectRatio) -> Unit,
    onGeometry: ((Geometry) -> Geometry) -> Unit,
) {
    ChipRow(AspectRatio.entries, geometry.aspect, { it.label }, onAspect)
    Spacer(Modifier.height(10.dp))
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FilledTonalIconButton(onClick = { onGeometry { it.rotatedCounterClockwise() } }) {
            Icon(EditorIcons.RotateLeft, contentDescription = "Rotate left")
        }
        FilledTonalIconButton(onClick = { onGeometry { it.rotatedClockwise() } }) {
            Icon(EditorIcons.RotateRight, contentDescription = "Rotate right")
        }
        FilledTonalIconButton(onClick = { onGeometry { it.flipped() } }) {
            Icon(EditorIcons.Flip, contentDescription = "Mirror")
        }
        Spacer(Modifier.weight(1f))
        TextButton(
            onClick = { onGeometry { Geometry() } },
            enabled = !geometry.isIdentity || geometry.aspect != AspectRatio.FREE,
        ) { Text("Reset crop") }
    }
    Spacer(Modifier.height(6.dp))
    val degrees = geometry.straighten
    LabeledSlider(
        "Straighten",
        value = degrees,
        valueText = if (abs(degrees) < 0.05f) "0°" else "${(degrees * 10).roundToInt() / 10f}°",
        valueRange = -45f..45f,
        onReset = { onGeometry { it.copy(straighten = 0f) } },
    ) { v ->
        // Snap to level near zero, where it is hard to land by hand.
        val snapped = if (abs(v) < 0.6f) 0f else v
        onGeometry { it.copy(straighten = snapped) }
    }
}
