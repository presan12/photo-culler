package com.example.dupemusic

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.util.Size
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { PhotoApp() }
    }
}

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

@Composable
fun PhotoApp() {
    val systemDark = isSystemInDarkTheme()
    var dark by remember { mutableStateOf(systemDark) }

    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background
        ) { inner ->
            Column(
                Modifier
                    .padding(inner)
                    .padding(16.dp)
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "Photo Culler",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Text("Dark")
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = dark, onCheckedChange = { dark = it })
                }
                Spacer(Modifier.height(12.dp))
                PermissionGate()
            }
        }
    }
}

@Composable
fun PermissionGate() {
    val context = LocalContext.current
    val permission = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    var granted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED
        )
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }
    if (!granted) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(
                "Photo Culler needs permission to read your photos so it can check their quality. " +
                    "Photos stay on your phone. Choose \"Allow all\" if your phone offers a choice."
            )
            Button(onClick = { launcher.launch(permission) }) { Text("Allow photo access") }
        }
    } else {
        PhotoScreen()
    }
}

@Composable
fun Thumb(uri: android.net.Uri, px: Int, modifier: Modifier, fit: Boolean = false) {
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
fun PhotoRow(
    s: Scored,
    best: Boolean,
    checked: Boolean,
    tags: List<String>,
    onCheck: (Boolean) -> Unit,
    onPreview: () -> Unit
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(checked = checked, onCheckedChange = onCheck)
        Thumb(
            uri = s.photo.uri,
            px = 256,
            modifier = Modifier
                .size(84.dp)
                .clickable { onPreview() }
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
            Text(
                if (tags.isEmpty()) "No problems found" else tags.joinToString(", "),
                style = MaterialTheme.typography.bodySmall,
                color = if (tags.isEmpty()) {
                    MaterialTheme.colorScheme.onSurfaceVariant
                } else {
                    MaterialTheme.colorScheme.error
                }
            )
        }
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
fun PhotoScreen() {
    val context = LocalContext.current
    val cr = context.contentResolver
    val scope = rememberCoroutineScope()

    var folders by remember { mutableStateOf<List<Folder>>(emptyList()) }
    val picked = remember { mutableStateMapOf<Long, Boolean>() }
    var stage by remember { mutableStateOf(0) }
    var progressText by remember { mutableStateOf("") }
    var scored by remember { mutableStateOf<List<Scored>>(emptyList()) }
    var groups by remember { mutableStateOf<List<PhotoGroup>>(emptyList()) }
    val selected = remember { mutableStateMapOf<Long, Boolean>() }
    var tab by remember { mutableStateOf(0) }
    var blurLimit by remember { mutableStateOf(60f) }
    var preview by remember { mutableStateOf<Scored?>(null) }
    var pendingIds by remember { mutableStateOf<Set<Long>>(emptySet()) }

    fun loadFolders() {
        scope.launch { folders = withContext(Dispatchers.IO) { PhotoLibrary.listFolders(cr) } }
    }
    LaunchedEffect(Unit) { loadFolders() }

    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val gone = pendingIds
            val remaining = scored.filter { it.photo.id !in gone }
            gone.forEach { selected.remove(it) }
            scored = remaining
            groups = groupSimilar(remaining)
            Toast.makeText(context, "Moved ${gone.size} photos to trash", Toast.LENGTH_LONG).show()
        }
        pendingIds = emptySet()
    }

    fun canTick(id: Long): Boolean {
        val g = groups.firstOrNull { gr -> gr.items.any { it.photo.id == id } } ?: return true
        return g.items.any { it.photo.id != id && selected[it.photo.id] != true }
    }

    fun setTick(id: Long, on: Boolean) {
        if (!on) {
            selected[id] = false
            return
        }
        if (canTick(id)) {
            selected[id] = true
        } else {
            Toast.makeText(
                context,
                "Keep at least one photo from each similar group",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun requestTrash() {
        val ids = scored.filter { selected[it.photo.id] == true }.map { it.photo.id }.toSet()
        if (ids.isEmpty()) return
        pendingIds = ids
        val uris = scored.filter { it.photo.id in ids }.map { it.photo.uri }
        try {
            val pi = MediaStore.createTrashRequest(cr, uris, true)
            trashLauncher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
        } catch (e: Exception) {
            Toast.makeText(context, "Could not start the request", Toast.LENGTH_LONG).show()
            pendingIds = emptySet()
        }
    }

    fun startAnalysis() {
        val ids = folders.filter { picked[it.id] == true }.map { it.id }.toSet()
        if (ids.isEmpty()) return
        stage = 1
        progressText = "Reading photo list..."
        scope.launch {
            val photos = withContext(Dispatchers.IO) { PhotoLibrary.listPhotos(cr, ids) }
            if (photos.isEmpty()) {
                Toast.makeText(context, "No photos found in those folders", Toast.LENGTH_LONG).show()
                stage = 0
                return@launch
            }
            val res = analyzeAll(cr, photos) { done, total ->
                progressText = "Analysed $done of $total photos (${done * 100 / total}%)"
            }
            val g = withContext(Dispatchers.Default) { groupSimilar(res) }
            scored = res
            groups = g
            selected.clear()
            for (grp in g) {
                for ((i, s) in grp.items.withIndex()) selected[s.photo.id] = i != 0
            }
            tab = 0
            stage = 2
        }
    }

    Column(Modifier.fillMaxSize()) {
        when (stage) {
            0 -> {
                val pickedCount = folders.filter { picked[it.id] == true }.sumOf { it.count }
                Text("Pick the folders to analyse", style = MaterialTheme.typography.titleMedium)
                Row {
                    TextButton(onClick = { folders.forEach { picked[it.id] = true } }) {
                        Text("Select all")
                    }
                    TextButton(onClick = { picked.clear() }) { Text("Select none") }
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(folders, key = { it.id }) { f ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { picked[f.id] = picked[f.id] != true },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Checkbox(
                                checked = picked[f.id] == true,
                                onCheckedChange = { picked[f.id] = it }
                            )
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.bodyMedium)
                                Text(
                                    "${f.path}  |  ${f.count} photos",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Button(onClick = { startAnalysis() }, enabled = pickedCount > 0) {
                    Text("Analyse $pickedCount photos")
                }
            }

            1 -> {
                Text("Analysing photos...", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(12.dp))
                LinearProgressIndicator(Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
                Text(progressText)
                Spacer(Modifier.height(8.dp))
                Text(
                    "Keep the app open. Large folders can take several minutes.",
                    style = MaterialTheme.typography.bodySmall
                )
            }

            else -> {
                val limit = blurLimit.toDouble()
                val problems = scored
                    .filter { problemTags(it.a, limit).isNotEmpty() }
                    .sortedBy { it.a.score }
                val selectedItems = scored.filter { selected[it.photo.id] == true }
                val freed = selectedItems.sumOf { it.photo.size }

                Text(
                    "${scored.size} photos analysed, ${groups.size} similar groups, " +
                        "${problems.size} with problems",
                    style = MaterialTheme.typography.bodyMedium
                )
                Text(
                    "${selectedItems.size} selected, ${formatSize(freed)} will be freed",
                    style = MaterialTheme.typography.titleSmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Button(onClick = { requestTrash() }, enabled = selectedItems.isNotEmpty()) {
                        Text("Move selected to trash")
                    }
                    TextButton(onClick = { selected.clear() }) { Text("Clear ticks") }
                }
                TextButton(onClick = {
                    stage = 0
                    loadFolders()
                }) { Text("Pick other folders") }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TabButton("Similar (${groups.size})", tab == 0) { tab = 0 }
                    TabButton("Problems (${problems.size})", tab == 1) { tab = 1 }
                    TabButton("All", tab == 2) { tab = 2 }
                }
                Spacer(Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    when (tab) {
                        0 -> {
                            if (groups.isEmpty()) {
                                item { Text("No similar photos found in these folders.") }
                            }
                            itemsIndexed(groups) { index, g ->
                                Card(Modifier.fillMaxWidth()) {
                                    Column(Modifier.padding(8.dp)) {
                                        Text(
                                            "Group ${index + 1}: ${g.items.size} similar photos",
                                            style = MaterialTheme.typography.titleSmall
                                        )
                                        g.items.forEachIndexed { i, s ->
                                            PhotoRow(
                                                s = s,
                                                best = i == 0,
                                                checked = selected[s.photo.id] == true,
                                                tags = problemTags(s.a, limit),
                                                onCheck = { setTick(s.photo.id, it) },
                                                onPreview = { preview = s }
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        1 -> {
                            item {
                                Column {
                                    Text(
                                        "Blur sensitivity: photos with sharpness below " +
                                            "${blurLimit.roundToInt()} are flagged. " +
                                            "Move right to flag more photos.",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                    Slider(
                                        value = blurLimit,
                                        onValueChange = { blurLimit = it },
                                        valueRange = 10f..250f
                                    )
                                    TextButton(onClick = {
                                        problems.forEach {
                                            if (canTick(it.photo.id)) selected[it.photo.id] = true
                                        }
                                    }) { Text("Tick all listed") }
                                }
                            }
                            items(problems, key = { it.photo.id }) { s ->
                                PhotoRow(
                                    s = s,
                                    best = false,
                                    checked = selected[s.photo.id] == true,
                                    tags = problemTags(s.a, limit),
                                    onCheck = { setTick(s.photo.id, it) },
                                    onPreview = { preview = s }
                                )
                            }
                        }

                        else -> {
                            items(scored.sortedBy { it.a.score }, key = { it.photo.id }) { s ->                                PhotoRow(
                                    s = s,
                                    best = false,
                                    checked = selected[s.photo.id] == true,
                                    tags = problemTags(s.a, limit),
                                    onCheck = { setTick(s.photo.id, it) },
                                    onPreview = { preview = s }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    preview?.let { s ->
        AlertDialog(
            onDismissRequest = { preview = null },
            confirmButton = { TextButton(onClick = { preview = null }) { Text("Close") } },
            title = { Text(s.photo.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Column {
                    Thumb(
                        uri = s.photo.uri,
                        px = 1200,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(320.dp),
                        fit = true
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("Score ${s.a.score}/100", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Sharpness ${s.a.sharpness.roundToInt()}  |  " +
                            "Brightness ${s.a.meanLum.roundToInt()}/255",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "Faces: ${s.a.faces}, eyes closed: ${s.a.closedFaces}",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text("Folder: ${s.photo.folder}", style = MaterialTheme.typography.bodySmall)
                }
            }
        )
    }
}
                        
                
