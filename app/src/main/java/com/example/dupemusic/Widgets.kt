package com.example.dupemusic

import android.content.ContentResolver
import android.graphics.ImageDecoder
import android.net.Uri
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

fun formatSize(bytes: Long): String =
    String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))

fun problemTags(a: Analysis, blurLimit: Double): List<String> {
    val t = ArrayList<String>()
    if (a.sharpness < blurLimit) t.add(if (a.anisotropy >= 1.8) "Camera shake" else "Blurry")
    if (a.closedFaces > 0) {
        t.add(if (a.faces > 1) "Eyes closed (${a.closedFaces} of ${a.faces})" else "Eyes closed")
    }
    if (a.tooDark) t.add("Too dark")
    if (a.tooBright) t.add("Overexposed")
    return t
}

fun loadLarge(cr: ContentResolver, uri: Uri, maxSide: Int): ImageBitmap? {
    return try {
        val src = ImageDecoder.createSource(cr, uri)
        val bmp = ImageDecoder.decodeBitmap(src) { decoder, info, _ ->
            val w = info.size.width
            val h = info.size.height
            val big = max(w, h)
            if (big > maxSide) {
                val s = maxSide.toDouble() / big
                decoder.setTargetSize(max(1, (w * s).toInt()), max(1, (h * s).toInt()))
            }
        }
        bmp.asImageBitmap()
    } catch (e: Throwable) {
        null
    }
}

@Composable
fun Thumb(uri: Uri, px: Int, modifier: Modifier, fit: Boolean = false) {
    val context = LocalContext.current
    val bmp by produceState<ImageBitmap?>(null, uri, px) {
        value = withContext(Dispatchers.IO) {
            try {
                context.contentResolver.loadThumbnail(uri, Size(px, px), null).asImageBitmap()
            } catch (e: Exception) {
                null
            }
        }
    }
    val b = bmp
    if (b != null) {
        Image(
            bitmap = b,
            contentDescription = null,
            modifier = modifier,
            contentScale = if (fit) ContentScale.Fit else ContentScale.Crop
        )
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

@Composable
fun TabButton(label: String, selected: Boolean, onClick: () -> Unit) {
    if (selected) {
        Button(onClick = onClick) { Text(label) }
    } else {
        OutlinedButton(onClick = onClick) { Text(label) }
    }
}

@Composable
fun PhotoRow(
    s: Scored,
    best: Boolean,
    checked: Boolean,
    kept: Boolean,
    tags: List<String>,
    onCheck: (Boolean) -> Unit,
    onKeep: () -> Unit,
    onOpen: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheck, enabled = !kept)
        Thumb(
            uri = s.photo.uri,
            px = 256,
            modifier = Modifier
                .size(84.dp)
                .clickable { onOpen() }
        )
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(
                s.photo.name,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "Score ${s.a.score}/100" + if (best) "  (best)" else "",
                style = MaterialTheme.typography.titleSmall
            )
            Text(
                "${formatSize(s.photo.size)}  |  ${s.photo.width}x${s.photo.height}",
                style = MaterialTheme.typography.bodySmall
            )
            val faceLine = if (s.a.faces > 0) {
                "Faces ${s.a.faces}" +
                    (if (s.a.smile >= 0.0) "  |  smile ${(s.a.smile * 100).roundToInt()}%" else "")
            } else {
                "No faces"
            }
            Text(faceLine, style = MaterialTheme.typography.bodySmall)
            Text(
                if (tags.isEmpty()) "No problems found" else tags.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
                color = if (tags.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
            TextButton(onClick = onKeep, contentPadding = PaddingValues(0.dp)) {
                Text(if (kept) "Kept (tap to undo)" else "Keep this photo")
            }
        }
    }
}

class ZoomState {
    var scale by mutableStateOf(1f)
    var offset by mutableStateOf(Offset.Zero)

    fun reset() {
        scale = 1f
        offset = Offset.Zero
    }
}

@Composable
fun ZoomableImage(uri: Uri, state: ZoomState, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val img by produceState<ImageBitmap?>(null, uri) {
        value = withContext(Dispatchers.IO) { loadLarge(context.contentResolver, uri, 2400) }
    }
    var box by remember { mutableStateOf(IntSize.Zero) }
    Box(
        modifier
            .fillMaxSize()
            .onSizeChanged { box = it }
            .pointerInput(Unit) {
                detectTapGestures(onDoubleTap = {
                    if (state.scale > 1f) {
                        state.reset()
                    } else {
                        state.scale = 2.5f
                    }
                })
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2 || state.scale > 1f) {
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = true)
                            val old = state.scale
                            val ns = (old * zoom).coerceIn(1f, 6f)
                            if (ns <= 1f) {
                                state.scale = 1f
                                state.offset = Offset.Zero
                            } else {
                                val center = Offset(box.width / 2f, box.height / 2f)
                                val prev = centroid - pan
                                val raw = (centroid - center) - (prev - center - state.offset) * (ns / old)
                                val maxX = box.width * (ns - 1f) / 2f
                                val maxY = box.height * (ns - 1f) / 2f
                                state.scale = ns
                                state.offset = Offset(
                                    raw.x.coerceIn(-maxX, maxX),
                                    raw.y.coerceIn(-maxY, maxY)
                                )
                            }
                            event.changes.forEach { if (it.positionChanged()) it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val b = img
        if (b != null) {
            Image(
                bitmap = b,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        scaleX = state.scale
                        scaleY = state.scale
                        translationX = state.offset.x
                        translationY = state.offset.y
                    }
            )
        } else {
            CircularProgressIndicator()
        }
    }
}

// end of Widgets.kt
