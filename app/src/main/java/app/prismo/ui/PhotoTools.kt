package app.prismo.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.drag
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.prismo.AndroidText
import app.prismo.EditorUiState
import app.prismo.imagefx.Box as PhotoBox
import app.prismo.imagefx.GeometryOps
import app.prismo.imagefx.TextLayer
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Where a picture of [width] x [height] sits when fitted into a view of size [view]. */
private fun fittedRect(view: IntSize, width: Int, height: Int): Rect {
    if (view == IntSize.Zero || width <= 0 || height <= 0) return Rect.Zero
    val scale = min(view.width.toFloat() / width, view.height.toFloat() / height)
    val w = width * scale
    val h = height * scale
    val left = (view.width - w) / 2f
    val top = (view.height - h) / 2f
    return Rect(left, top, left + w, top + h)
}

private fun Rect.normalized(p: Offset) =
    Offset(((p.x - left) / width).coerceIn(0f, 1f), ((p.y - top) / height).coerceIn(0f, 1f))

private fun PhotoBox.on(photo: Rect) = Rect(
    photo.left + left * photo.width,
    photo.top + top * photo.height,
    photo.left + right * photo.width,
    photo.top + bottom * photo.height,
)

/** The edited photo with something drawn on top. [gestures] gets a way to ask where the photo is on screen. */
@Composable
private fun PhotoWithTools(
    bitmap: Bitmap?,
    description: String,
    hint: String,
    gestures: Modifier.(photo: () -> Rect) -> Modifier,
    overlay: DrawScope.(photo: Rect) -> Unit,
) {
    if (bitmap == null) {
        CircularProgressIndicator()
        return
    }
    var size by remember { mutableStateOf(IntSize.Zero) }
    // The hint covers part of the photo, so it goes away once the tool is in use.
    var used by remember(hint) { mutableStateOf(false) }
    val markUsed by rememberUpdatedState { used = true }
    val current by rememberUpdatedState(bitmap)
    val photo = remember { { fittedRect(size, current.width, current.height) } }
    val touches = Modifier.pointerInput(Unit) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            markUsed()
        }
    }
    Box(Modifier.fillMaxSize().padding(12.dp).onSizeChanged { size = it }.then(touches).gestures(photo)) {
        Image(
            bitmap.asImageBitmap(),
            contentDescription = description,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxSize(),
        )
        Canvas(Modifier.fillMaxSize()) { overlay(photo()) }
        if (!used) Hint(hint, Modifier.align(Alignment.BottomCenter))
    }
}

/** Tap a face to show or hide it, or draw a box over anything else that should be hidden. */
@Composable
fun FaceEditor(
    state: EditorUiState,
    onToggleFace: (Int) -> Unit,
    onHideArea: (PhotoBox) -> Unit,
    onRemoveArea: (Int) -> Unit,
) {
    val bitmap = state.rendered ?: state.base ?: state.original
    val source = state.original
    val g = state.settings.geometry
    val analysis = state.analysis
    // Boxes on the picture as shown, keeping their index; null when cropped away.
    val faces = remember(analysis, g, source) {
        if (source == null) emptyList()
        else analysis?.faces.orEmpty().map { GeometryOps.toOutput(it, g, source.width, source.height) }
    }
    val areas = remember(state.settings.hiddenAreas, g, source) {
        if (source == null) emptyList()
        else state.settings.hiddenAreas.map { GeometryOps.toOutput(it, g, source.width, source.height) }
    }
    val currentFaces by rememberUpdatedState(faces)
    val currentAreas by rememberUpdatedState(areas)
    val toggleFace by rememberUpdatedState(onToggleFace)
    val hideArea by rememberUpdatedState(onHideArea)
    val removeArea by rememberUpdatedState(onRemoveArea)
    var from by remember { mutableStateOf<Offset?>(null) }
    var to by remember { mutableStateOf(Offset.Zero) }
    val hidden = MaterialTheme.colorScheme.primary
    val drawn = MaterialTheme.colorScheme.secondary

    PhotoWithTools(
        bitmap,
        description = "Choose what to hide",
        hint = if (faces.any { it != null }) "Tap a face to show or hide it · drag to hide an area" else "Drag over anything you want to hide",
        gestures = { photo ->
            pointerInput(Unit) {
                detectTapGestures { tap ->
                    val rect = photo()
                    if (rect.width <= 0f) return@detectTapGestures
                    // A drawn area lies on top of a face, so it goes first.
                    val area = currentAreas.indexOfLast { it != null && it.on(rect).contains(tap) }
                    val face = currentFaces.indices
                        .filter { i -> currentFaces[i]?.on(rect)?.inflate(12.dp.toPx())?.contains(tap) == true }
                        .minByOrNull { i -> (currentFaces[i]!!.on(rect).center - tap).getDistance() }
                    when {
                        area >= 0 -> removeArea(area)
                        face != null -> toggleFace(face)
                    }
                }
            }.pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { start ->
                        from = start
                        to = start
                    },
                    onDragCancel = { from = null },
                    onDragEnd = {
                        val rect = photo()
                        val start = from
                        from = null
                        if (start != null && rect.width > 0f) {
                            val a = rect.normalized(start)
                            val b = rect.normalized(to)
                            val box = PhotoBox(min(a.x, b.x), min(a.y, b.y), max(a.x, b.x), max(a.y, b.y))
                            if (box.width > 0.01f && box.height > 0.01f) hideArea(box)
                        }
                    },
                ) { change, _ ->
                    change.consume()
                    to = change.position
                }
            }
        },
    ) { rect ->
        val line = 2.dp.toPx()
        val dashes = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx()))
        val corner = CornerRadius(6.dp.toPx())
        faces.forEachIndexed { i, face ->
            val r = face?.on(rect) ?: return@forEachIndexed
            val shown = i in state.settings.visibleFaces
            drawRoundRect(
                if (shown) Color.White else hidden, r.topLeft, r.size, corner,
                style = Stroke(line, pathEffect = if (shown) dashes else null),
            )
        }
        areas.forEach { area ->
            val r = area?.on(rect) ?: return@forEach
            drawRect(drawn, r.topLeft, r.size, style = Stroke(line))
        }
        from?.let { start ->
            val topLeft = Offset(min(start.x, to.x), min(start.y, to.y))
            val size = Size(abs(start.x - to.x), abs(start.y - to.y))
            drawRect(drawn.copy(alpha = 0.25f), topLeft, size)
            drawRect(drawn, topLeft, size, style = Stroke(line))
        }
    }
}

/** Paint over the photo to correct which parts count as the person. */
@Composable
fun CutoutEditor(
    state: EditorUiState,
    adding: Boolean,
    radius: Float,
    onStroke: (points: List<Float>, radius: Float, add: Boolean) -> Unit,
) {
    val path = remember { mutableStateListOf<Offset>() }
    val currentAdding by rememberUpdatedState(adding)
    val currentRadius by rememberUpdatedState(radius)
    val stroke by rememberUpdatedState(onStroke)
    val tint = MaterialTheme.colorScheme.primary
    // Work on the plain photo: on the blurred one you can't see what to paint.
    PhotoWithTools(
        state.base ?: state.original,
        description = "Fix the cutout",
        hint = if (adding) "Paint what should stay sharp" else "Paint what should be background",
        gestures = { photo ->
            pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    path.clear()
                    path.add(down.position)
                    val finished = drag(down.id) { change ->
                        change.consume()
                        if ((change.position - path.last()).getDistance() > 2.dp.toPx()) path.add(change.position)
                    }
                    val rect = photo()
                    if (finished && rect.width > 0f) {
                        val points = path.flatMap { p ->
                            listOf((p.x - rect.left) / rect.width, (p.y - rect.top) / rect.height)
                        }
                        stroke(points, currentRadius, currentAdding)
                    }
                    path.clear()
                }
            }
        },
    ) { rect ->
        state.cutout?.let { cutout ->
            drawImage(
                cutout.asImageBitmap(),
                dstOffset = androidx.compose.ui.unit.IntOffset(rect.left.toInt(), rect.top.toInt()),
                dstSize = IntSize(rect.width.toInt(), rect.height.toInt()),
            )
        }
        if (path.isNotEmpty()) {
            val color = (if (adding) tint else Color.Black).copy(alpha = 0.5f)
            val r = radius * max(rect.width, rect.height)
            if (path.size == 1) {
                drawCircle(color, r, path[0])
            } else {
                val line = Path().apply {
                    moveTo(path[0].x, path[0].y)
                    for (p in path.drop(1)) lineTo(p.x, p.y)
                }
                drawPath(line, color, style = Stroke(r * 2, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

/** Drag text to move it, pinch to resize and turn it. Touching another text selects it. */
@Composable
fun TextEditor(
    state: EditorUiState,
    onSelect: (Int?) -> Unit,
    onChange: (Int, (TextLayer) -> TextLayer) -> Unit,
) {
    val texts by rememberUpdatedState(state.settings.texts)
    val selected by rememberUpdatedState(state.selectedText)
    val select by rememberUpdatedState(onSelect)
    val change by rememberUpdatedState(onChange)
    val accent = MaterialTheme.colorScheme.secondary
    PhotoWithTools(
        state.rendered ?: state.base ?: state.original,
        description = "Edit text",
        hint = if (state.settings.texts.isEmpty()) "Add text below" else "Drag to move · pinch to resize and turn",
        gestures = { photo ->
            pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val rect = photo()
                    // Keep the current text when the touch lands on it, even if another one overlaps.
                    val hits = texts.indices.filter { texts[it].covers(down.position, rect, 14.dp.toPx()) }
                    if (hits.isNotEmpty() && selected !in hits) select(hits.last())
                }
            }.pointerInput(Unit) {
                detectTransformGestures { _, pan, zoom, turn ->
                    val index = selected ?: return@detectTransformGestures
                    val rect = photo()
                    if (rect.width <= 0f) return@detectTransformGestures
                    change(index) {
                        it.copy(
                            x = (it.x + pan.x / rect.width).coerceIn(0f, 1f),
                            y = (it.y + pan.y / rect.height).coerceIn(0f, 1f),
                            size = (it.size * zoom).coerceIn(MIN_TEXT_SIZE, MAX_TEXT_SIZE),
                            rotation = wrapDegrees(it.rotation + turn),
                        )
                    }
                }
            }
        },
    ) { rect ->
        val layer = state.selectedText?.let { state.settings.texts.getOrNull(it) } ?: return@PhotoWithTools
        if (rect.width <= 0f) return@PhotoWithTools
        val (w, h) = AndroidText.measure(layer, rect.width.toInt(), rect.height.toInt())
        val center = Offset(rect.left + layer.x * rect.width, rect.top + layer.y * rect.height)
        val margin = 8.dp.toPx()
        rotate(layer.rotation, center) {
            drawRoundRect(
                accent,
                center - Offset(w / 2 + margin, h / 2 + margin),
                Size(w + margin * 2, h + margin * 2),
                CornerRadius(6.dp.toPx()),
                style = Stroke(
                    1.5.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 5.dp.toPx())),
                ),
            )
        }
    }
}

const val MIN_TEXT_SIZE = 0.03f
const val MAX_TEXT_SIZE = 0.6f

internal fun wrapDegrees(d: Float): Float = ((d + 180f) % 360f + 360f) % 360f - 180f

/** Whether [touch] lands on this text when the photo is shown at [photo]. */
private fun TextLayer.covers(touch: Offset, photo: Rect, slack: Float): Boolean {
    if (photo.width <= 0f) return false
    val (w, h) = AndroidText.measure(this, photo.width.toInt(), photo.height.toInt())
    val dx = touch.x - (photo.left + x * photo.width)
    val dy = touch.y - (photo.top + y * photo.height)
    val rad = Math.toRadians(rotation.toDouble())
    val c = cos(rad).toFloat()
    val s = sin(rad).toFloat()
    return abs(dx * c + dy * s) <= w / 2 + slack && abs(dy * c - dx * s) <= h / 2 + slack
}
