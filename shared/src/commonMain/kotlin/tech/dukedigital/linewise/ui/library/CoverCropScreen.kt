package tech.dukedigital.linewise.ui.library

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.painterResource
import org.jetbrains.compose.resources.stringResource
import tech.dukedigital.linewise.model.CoverCrop
import tech.dukedigital.linewise.resources.*

/**
 * Which part of a cover picture shows (asked 2026-12-03, built 2026-12-05). The picture moves under a fixed 3:1 frame,
 * the library card's banner: pinch to zoom, drag to place. The square the car and lock screen show follows the same
 * crop and is drawn as a faint dashed outline. Buttons zoom too, and screen readers get move and zoom actions.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CoverCropScreen(
    title: String,
    picture: ImageBitmap?,
    initial: CoverCrop,
    onDone: (CoverCrop) -> Unit,
    onCancel: () -> Unit,
) {
    var crop by remember(initial) { mutableStateOf(initial) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(Res.string.crop_title), Modifier.semantics { heading() }) },
                navigationIcon = { IconButton(onClick = onCancel) { Icon(painterResource(Res.drawable.ic_close), stringResource(Res.string.action_cancel)) } },
                actions = { TextButton(onClick = { onDone(crop) }, enabled = picture != null) { Text(stringResource(Res.string.crop_done)) } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(Res.string.crop_hint, title), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                if (picture == null) CircularProgressIndicator()
                else CropArea(picture, crop) { crop = it }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { crop = crop.copy(zoom = (crop.zoom / ZOOM_STEP).coerceAtLeast(1f)) }, enabled = picture != null && crop.zoom > 1f) {
                    Icon(painterResource(Res.drawable.ic_zoom_out), stringResource(Res.string.crop_zoom_out))
                }
                IconButton(onClick = { crop = crop.copy(zoom = (crop.zoom * ZOOM_STEP).coerceAtMost(CoverCrop.MAX_ZOOM)) }, enabled = picture != null && crop.zoom < CoverCrop.MAX_ZOOM) {
                    Icon(painterResource(Res.drawable.ic_zoom_in), stringResource(Res.string.crop_zoom_in))
                }
                OutlinedButton(onClick = { crop = CoverCrop.CENTRE }, enabled = picture != null && crop != CoverCrop.CENTRE) { Text(stringResource(Res.string.crop_reset)) }
            }
            Text(stringResource(Res.string.crop_square_note), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private const val ZOOM_STEP = 1.25f

/** The picture under the banner frame, as large as fits with the whole picture in view when zoomed out. */
@Composable
private fun CropArea(picture: ImageBitmap, crop: CoverCrop, onCrop: (CoverCrop) -> Unit) {
    val w = picture.width
    val h = picture.height
    val current by rememberUpdatedState(crop)
    val change by rememberUpdatedState(onCrop)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val area = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        // The frame is as wide as fits while the whole picture, zoomed out, still fits the height (so on a wide screen
        // the square and the picture's edges stay in view); the picture is drawn so the crop's banner fills the frame.
        val widest = CoverCrop.CENTRE.region(w, h, CoverCrop.BANNER_ASPECT).width
        val frameW = minOf(area.width, area.height * widest / h)
        val frameH = frameW / CoverCrop.BANNER_ASPECT
        val frame = Rect(Offset((area.width - frameW) / 2, (area.height - frameH) / 2), Size(frameW, frameH))
        val label = stringResource(Res.string.crop_area_description)
        val moves = listOf(
            Res.string.crop_move_left to Offset(-1f, 0f), Res.string.crop_move_right to Offset(1f, 0f),
            Res.string.crop_move_up to Offset(0f, -1f), Res.string.crop_move_down to Offset(0f, 1f),
        ).map { (name, d) -> stringResource(name) to d }
        val zoomIn = stringResource(Res.string.crop_zoom_in)
        val zoomOut = stringResource(Res.string.crop_zoom_out)
        Canvas(
            Modifier.fillMaxSize()
                .pointerInput(w, h, frameW) {
                    detectTransformGestures { _, pan, zoom, _ ->
                        val c = current
                        val r = c.region(w, h, CoverCrop.BANNER_ASPECT)
                        val k = frameW / r.width // screen pixels per picture pixel
                        val z = (c.zoom * zoom).coerceIn(1f, CoverCrop.MAX_ZOOM)
                        // Dragging the picture right shows more of its left: the centre moves the other way.
                        val moved = c.copy(cx = c.cx - pan.x / k / w, cy = c.cy - pan.y / k / h, zoom = z)
                        change(moved.settled(w, h, CoverCrop.BANNER_ASPECT))
                    }
                }
                .semantics {
                    contentDescription = label
                    customActions = moves.map { (name, d) ->
                        CustomAccessibilityAction(name) {
                            val c = current
                            val r = c.region(w, h, CoverCrop.BANNER_ASPECT)
                            // A tenth of the frame at a time.
                            change(c.copy(cx = c.cx + d.x * r.width / 10 / w, cy = c.cy + d.y * r.height / 10 / h).settled(w, h, CoverCrop.BANNER_ASPECT)); true
                        }
                    } + listOf(
                        CustomAccessibilityAction(zoomIn) { change(current.copy(zoom = (current.zoom * ZOOM_STEP).coerceAtMost(CoverCrop.MAX_ZOOM)).settled(w, h, CoverCrop.BANNER_ASPECT)); true },
                        CustomAccessibilityAction(zoomOut) { change(current.copy(zoom = (current.zoom / ZOOM_STEP).coerceAtLeast(1f)).settled(w, h, CoverCrop.BANNER_ASPECT)); true },
                    )
                }
                .clipToBounds(),
        ) {
            val r = crop.region(w, h, CoverCrop.BANNER_ASPECT)
            val k = frameW / r.width
            val origin = Offset(frame.left - r.left * k, frame.top - r.top * k)
            drawImage(
                picture, srcOffset = IntOffset.Zero, srcSize = IntSize(w, h),
                dstOffset = IntOffset(origin.x.toInt(), origin.y.toInt()), dstSize = IntSize((w * k).toInt(), (h * k).toInt()),
            )
            // Outside the banner is dimmed, so what the card will show stands out.
            val dim = Color.Black.copy(alpha = 0.55f)
            drawRect(dim, Offset.Zero, Size(size.width, frame.top))
            drawRect(dim, Offset(0f, frame.bottom), Size(size.width, size.height - frame.bottom))
            drawRect(dim, Offset(0f, frame.top), Size(frame.left, frame.height))
            drawRect(dim, Offset(frame.right, frame.top), Size(size.width - frame.right, frame.height))
            drawRect(Color.White, frame.topLeft, frame.size, style = Stroke(2.dp.toPx()))
            // The square for the car and lock screen: the same crop's square region, faint and dashed.
            val q = crop.region(w, h, 1f)
            drawRect(
                Color.White.copy(alpha = 0.7f), Offset(origin.x + q.left * k, origin.y + q.top * k), Size(q.width * k, q.height * k),
                style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 6.dp.toPx()))),
            )
        }
    }
}
