package com.example.dupemusic

import android.content.ContentResolver
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class ExifInfo(val camera: String, val settings: String, val slowShutter: Boolean)

fun readExif(cr: ContentResolver, uri: Uri): ExifInfo {
    try {
        cr.openInputStream(uri)?.use { input ->
            val ex = ExifInterface(input)
            val make = ex.getAttribute(ExifInterface.TAG_MAKE) ?: ""
            val model = ex.getAttribute(ExifInterface.TAG_MODEL) ?: ""
            val cam = (if (model.startsWith(make, ignoreCase = true)) model else "$make $model").trim()
            val iso = ex.getAttributeInt(ExifInterface.TAG_ISO_SPEED_RATINGS, 0)
            val fNum = ex.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0.0)
            val exp = ex.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0.0)
            val focal = ex.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0.0)
            val parts = ArrayList<String>()
            if (iso > 0) parts.add("ISO $iso")
            if (fNum > 0.0) parts.add("f/" + String.format(Locale.US, "%.1f", fNum))
            if (exp > 0.0) {
                parts.add(
                    if (exp < 1.0) "1/" + Math.round(1.0 / exp) + " s"
                    else String.format(Locale.US, "%.1f s", exp)
                )
            }
            if (focal > 0.0) parts.add(String.format(Locale.US, "%.1f mm", focal))
            return ExifInfo(cam, parts.joinToString("  |  "), exp > 1.0 / 30.0)
        }
    } catch (e: Exception) {
        // no EXIF available
    }
    return ExifInfo("", "", false)
}

@Composable
fun InfoPanel(state: AppState, s: Scored, modifier: Modifier, compact: Boolean) {
    val context = LocalContext.current
    val id = s.photo.id
    val tags = problemTags(s.a, state.blurLimit.toDouble())
    val exif by produceState<ExifInfo?>(null, id) {
        value = withContext(Dispatchers.IO) { readExif(context.contentResolver, s.photo.uri) }
    }
    val ticked = state.selected[id] == true
    val kept = state.isKept(id)
    val white = Color.White
    Column(modifier.background(Color(0xCC000000)).padding(12.dp)) {
        Text(
            s.photo.name,
            color = white,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.bodyMedium
        )
        Text(
            "Score ${s.a.score}/100  |  Sharpness ${s.a.sharpness.roundToInt()}",
            color = white,
            style = MaterialTheme.typography.titleSmall
        )
        if (!compact) {
            val date = SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()).format(Date(s.photo.takenMs))
            Text(
                "$date  |  Brightness ${s.a.meanLum.roundToInt()}/255  |  ${formatSize(s.photo.size)}",
                color = white,
                style = MaterialTheme.typography.bodySmall
            )
        }
        val faceLine = if (s.a.faces > 0) {
            "Faces ${s.a.faces}  |  eyes closed ${s.a.closedFaces}" +
                (if (s.a.smile >= 0.0) "  |  smile ${(s.a.smile * 100).roundToInt()}%" else "")
        } else {
            "No faces found"
        }
        Text(faceLine, color = white, style = MaterialTheme.typography.bodySmall)
        val ex = exif
        if (!compact && ex != null) {
            if (ex.camera.isNotEmpty()) Text(ex.camera, color = white, style = MaterialTheme.typography.bodySmall)
            if (ex.settings.isNotEmpty()) Text(ex.settings, color = white, style = MaterialTheme.typography.bodySmall)
            if (ex.slowShutter && tags.contains("Camera shake")) {
                Text(
                    "A slow shutter speed likely caused the shake.",
                    color = Color(0xFFFFCC80),
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
        Text(
            if (tags.isEmpty()) "No problems found" else tags.joinToString(", "),
            color = if (tags.isEmpty()) white else Color(0xFFFF8A80),
            style = MaterialTheme.typography.bodySmall
        )
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { state.setTick(id, !ticked) }, enabled = !kept) {
                Text(
                    if (ticked) {
                        if (compact) "Unmark" else "Unmark trash"
                    } else {
                        if (compact) "Trash" else "Mark for trash"
                    }
                )
            }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { state.setKeep(id, !kept) }) {
                Text(if (kept) "Unkeep" else "Keep")
            }
        }
    }
}

@Composable
fun PhotoViewer(state: AppState, items: List<Scored>, startIndex: Int, onClose: () -> Unit) {
    val pager = rememberPagerState(
        initialPage = startIndex.coerceIn(0, items.size - 1),
        pageCount = { items.size }
    )
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
            Box(Modifier.fillMaxSize()) {
                HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                    val zs = remember(items[page].photo.id) { ZoomState() }
                    ZoomableImage(uri = items[page].photo.uri, state = zs)
                }
                Row(
                    Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .background(Color(0x99000000))
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "${pager.currentPage + 1} / ${items.size}  |  swipe, pinch or double-tap",
                        color = Color.White,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = onClose) { Text("Close") }
                }
                InfoPanel(
                    state,
                    items[pager.currentPage],
                    Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth(),
                    false
                )
            }
        }
    }
}

@Composable
fun CompareSide(
    state: AppState,
    items: List<Scored>,
    index: Int,
    onIndex: (Int) -> Unit,
    zoom: ZoomState,
    modifier: Modifier
) {
    val s = items[index]
    Column(modifier.padding(2.dp)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            ZoomableImage(uri = s.photo.uri, state = zoom)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onIndex((index - 1 + items.size) % items.size) }) { Text("<") }
            Text(
                "${index + 1}/${items.size}",
                color = Color.White,
                textAlign = TextAlign.Center,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { onIndex((index + 1) % items.size) }) { Text(">") }
        }
        InfoPanel(state, s, Modifier.fillMaxWidth(), true)
    }
}

@Composable
fun CompareDialog(state: AppState, group: PhotoGroup, onClose: () -> Unit) {
    val items = group.items
    var left by remember { mutableStateOf(0) }
    var right by remember { mutableStateOf(if (items.size > 1) 1 else 0) }
    val zoom = remember { ZoomState() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.fillMaxSize(), color = Color.Black) {
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Compare: pinch to zoom both", color = Color.White, modifier = Modifier.weight(1f))
                    TextButton(onClick = { zoom.reset() }) { Text("Reset zoom") }
                    TextButton(onClick = onClose) { Text("Close") }
                }
                Row(Modifier.weight(1f).fillMaxWidth()) {
                    CompareSide(state, items, left, { left = it }, zoom, Modifier.weight(1f))
                    CompareSide(state, items, right, { right = it }, zoom, Modifier.weight(1f))
                }
            }
        }
    }
}

// end of Viewer.kt
