package com.example.dupemusic

import android.content.Context
import android.provider.MediaStore
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

val sortLabels = listOf("Best first", "Worst first", "Sharpest", "Blurriest", "Newest", "Largest")
val filterLabels = listOf("All", "Blurry or shaky", "Eyes closed", "Too dark", "Overexposed")

class ViewerRequest(val items: List<Scored>, val index: Int)

class AppState(private val context: Context, private val scope: CoroutineScope) {
    var folders by mutableStateOf<List<Folder>>(emptyList())
    val picked = mutableStateMapOf<Long, Boolean>()
    var accurate by mutableStateOf(true)
    var stage by mutableStateOf(0)
    var progressText by mutableStateOf("")
    var scored by mutableStateOf<List<Scored>>(emptyList())
    var groups by mutableStateOf<List<PhotoGroup>>(emptyList())
    val selected = mutableStateMapOf<Long, Boolean>()
    val keep = mutableStateMapOf<Long, Boolean>()
    var tab by mutableStateOf(0)
    var blurLimit by mutableStateOf(80f)
    var sortMode by mutableStateOf(0)
    var filterMode by mutableStateOf(0)
    var viewer by mutableStateOf<ViewerRequest?>(null)
    var compare by mutableStateOf<PhotoGroup?>(null)
    var launchTrash: (IntentSenderRequest) -> Unit = {}

    private val prefs = context.getSharedPreferences("photoculler", Context.MODE_PRIVATE)
    private var pending: List<Long> = emptyList()

    init {
        val saved = prefs.getStringSet("keep", emptySet()) ?: emptySet()
        for (s in saved) {
            val id = s.toLongOrNull()
            if (id != null) keep[id] = true
        }
    }

    suspend fun loadFolders() {
        val list = withContext(Dispatchers.IO) { PhotoLibrary.listFolders(context.contentResolver) }
        folders = list
    }

    fun isKept(id: Long): Boolean = keep[id] == true

    fun setKeep(id: Long, v: Boolean) {
        if (v) {
            keep[id] = true
            selected[id] = false
        } else {
            keep.remove(id)
        }
        prefs.edit().putStringSet("keep", keep.keys.map { it.toString() }.toSet()).apply()
    }

    fun setTick(id: Long, v: Boolean) {
        if (!v) {
            selected[id] = false
            return
        }
        if (isKept(id)) return
        val g = groups.firstOrNull { gr -> gr.items.any { it.photo.id == id } }
        if (g != null && g.items.all { it.photo.id == id || selected[it.photo.id] == true }) return
        selected[id] = true
    }

    fun tickSuggested() {
        selected.clear()
        for (g in groups) {
            for (s in g.items.drop(1)) {
                if (!isKept(s.photo.id)) selected[s.photo.id] = true
            }
        }
    }

    fun tickAllProblems() {
        for (s in problems()) setTick(s.photo.id, true)
    }

    fun selectedItems(): List<Scored> =
        scored.filter { selected[it.photo.id] == true && !isKept(it.photo.id) }

    fun problems(): List<Scored> =
        scored.filter { problemTags(it.a, blurLimit.toDouble()).isNotEmpty() }
            .sortedBy { it.a.score }

    fun allList(): List<Scored> {
        val f = when (filterMode) {
            1 -> scored.filter { it.a.sharpness < blurLimit }
            2 -> scored.filter { it.a.closedFaces > 0 }
            3 -> scored.filter { it.a.tooDark }
            4 -> scored.filter { it.a.tooBright }
            else -> scored
        }
        return when (sortMode) {
            0 -> f.sortedByDescending { it.a.score }
            1 -> f.sortedBy { it.a.score }
            2 -> f.sortedByDescending { it.a.sharpness }
            3 -> f.sortedBy { it.a.sharpness }
            4 -> f.sortedByDescending { it.photo.takenMs }
            else -> f.sortedByDescending { it.photo.size }
        }
    }

    fun requestTrash() {
        val items = selectedItems()
        if (items.isEmpty()) return
        pending = items.map { it.photo.id }
        val pi = MediaStore.createTrashRequest(
            context.contentResolver,
            items.map { it.photo.uri },
            true
        )
        launchTrash(IntentSenderRequest.Builder(pi.intentSender).build())
    }

    fun onTrashResult(ok: Boolean) {
        if (ok) {
            val gone = pending.toSet()
            scored = scored.filter { it.photo.id !in gone }
            groups = groups
                .map { g -> PhotoGroup(g.items.filter { it.photo.id !in gone }, g.reason) }
                .filter { it.items.size >= 2 }
            for (id in gone) selected.remove(id)
        }
        pending = emptyList()
    }

    fun startAnalysis() {
        val ids = folders.filter { picked[it.id] == true }.map { it.id }
        if (ids.isEmpty()) return
        stage = 1
        progressText = "Reading photo list..."
        scope.launch {
            val photos = withContext(Dispatchers.IO) {
                PhotoLibrary.listPhotos(context.contentResolver, ids)
            }
            progressText = "Analysing 0 / ${photos.size}"
            val res = analyzeAll(context.contentResolver, photos, accurate) { d, t ->
                scope.launch { progressText = "Analysing $d / $t" }
            }
            progressText = "Grouping similar photos..."
            val g = withContext(Dispatchers.Default) { groupSimilar(res) }
            scored = res
            groups = g
            selected.clear()
            tickSuggested()
            tab = 0
            stage = 2
        }
    }
}

// end of State.kt
