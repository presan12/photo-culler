package com.example.dupemusic

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

@Composable
fun ColumnScope.FolderScreen(state: AppState) {
    val chosen = state.folders.count { state.picked[it.id] == true }
    val total = state.folders.filter { state.picked[it.id] == true }.sumOf { it.count }
    Text(
        "Pick folders to scan",
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(16.dp)
    )
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedButton(onClick = { state.folders.forEach { state.picked[it.id] = true } }) { Text("Select all") }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { state.folders.forEach { state.picked[it.id] = false } }) { Text("Select none") }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) {
        items(state.folders) { f ->
            Row(
                Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = state.picked[f.id] == true,
                    onCheckedChange = { state.picked[f.id] = it }
                )
                Column(Modifier.weight(1f)) {
                    Text(f.name, style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "${f.path}  |  ${f.count} photos",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("Accurate mode", style = MaterialTheme.typography.titleSmall)
            Text(
                if (state.accurate) "Slower, more precise" else "Faster, less precise",
                style = MaterialTheme.typography.bodySmall
            )
        }
        Switch(checked = state.accurate, onCheckedChange = { state.accurate = it })
    }
    Button(
        onClick = { state.startAnalysis() },
        enabled = chosen > 0,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Text("Analyse $total photos")
    }
}

@Composable
fun ProgressScreen(state: AppState) {
    Column(Modifier.fillMaxSize().padding(24.dp)) {
        Text("Analysing photos...", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(Modifier.fillMaxWidth())
        Spacer(Modifier.height(16.dp))
        Text(state.progressText)
        Spacer(Modifier.height(8.dp))
        Text(
            "Keep the app open. Accurate mode takes longer.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

@Composable
fun ColumnScope.ResultsScreen(state: AppState) {
    val sel = state.selectedItems()
    val selBytes = sel.sumOf { it.photo.size }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(
            "${state.scored.size} photos  |  ${state.groups.size} similar groups",
            style = MaterialTheme.typography.titleSmall
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = { state.requestTrash() },
                enabled = sel.isNotEmpty()
            ) { Text("Trash ${sel.size} (${formatSize(selBytes)})") }
            Spacer(Modifier.width(8.dp))
            OutlinedButton(onClick = { state.scored.forEach { state.selected[it.photo.id] = false } }) {
                Text("Clear ticks")
            }
        }
        OutlinedButton(onClick = { state.stage = 0 }) { Text("Pick other folders") }
        Row {
            TabButton("Similar", state.tab == 0) { state.tab = 0 }
            Spacer(Modifier.width(6.dp))
            TabButton("Problems", state.tab == 1) { state.tab = 1 }
            Spacer(Modifier.width(6.dp))
            TabButton("All", state.tab == 2) { state.tab = 2 }
        }
    }
    when (state.tab) {
        0 -> SimilarTab(state)
        1 -> ProblemsTab(state)
        else -> AllTab(state)
    }
}

@Composable
fun ColumnScope.SimilarTab(state: AppState) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) {
        item {
            OutlinedButton(onClick = { state.tickSuggested() }) { Text("Reset to suggested ticks") }
        }
        items(state.groups) { g ->
            Card(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                Column(Modifier.padding(8.dp)) {
                    Text(
                        "Suggested keeper: ${g.reason}",
                        style = MaterialTheme.typography.titleSmall
                    )
                    OutlinedButton(onClick = { state.compare = g }) { Text("Compare side by side") }
                    g.items.forEachIndexed { i, s ->
                        PhotoRow(
                            s = s,
                            best = i == 0,
                            checked = state.selected[s.photo.id] == true,
                            kept = state.isKept(s.photo.id),
                            tags = problemTags(s.a, state.blurLimit.toDouble()),
                            onCheck = { state.setTick(s.photo.id, it) },
                            onKeep = { state.setKeep(s.photo.id, !state.isKept(s.photo.id)) },
                            onOpen = { state.viewer = ViewerRequest(g.items, i) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun ColumnScope.ProblemsTab(state: AppState) {
    val list = state.problems()
    Column(Modifier.padding(horizontal = 12.dp)) {
        Text(
            "Blur limit: ${state.blurLimit.roundToInt()} (higher flags more photos)",
            style = MaterialTheme.typography.bodySmall
        )
        Slider(
            value = state.blurLimit,
            onValueChange = { state.blurLimit = it },
            valueRange = 10f..400f
        )
        OutlinedButton(onClick = { state.tickAllProblems() }) { Text("Tick all listed (${list.size})") }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) {
        items(list) { s ->
            PhotoRow(
                s = s,
                best = false,
                checked = state.selected[s.photo.id] == true,
                kept = state.isKept(s.photo.id),
                tags = problemTags(s.a, state.blurLimit.toDouble()),
                onCheck = { state.setTick(s.photo.id, it) },
                onKeep = { state.setKeep(s.photo.id, !state.isKept(s.photo.id)) },
                onOpen = { state.viewer = ViewerRequest(list, list.indexOf(s)) }
            )
        }
    }
}

@Composable
fun ColumnScope.AllTab(state: AppState) {
    val list = state.allList()
    Row(Modifier.padding(horizontal = 12.dp)) {
        OutlinedButton(onClick = { state.sortMode = (state.sortMode + 1) % sortLabels.size }) {
            Text("Sort: ${sortLabels[state.sortMode]}")
        }
        Spacer(Modifier.width(8.dp))
        OutlinedButton(onClick = { state.filterMode = (state.filterMode + 1) % filterLabels.size }) {
            Text("Show: ${filterLabels[state.filterMode]}")
        }
    }
    LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 8.dp)) {
        items(list) { s ->
            PhotoRow(
                s = s,
                best = false,
                checked = state.selected[s.photo.id] == true,
                kept = state.isKept(s.photo.id),
                tags = problemTags(s.a, state.blurLimit.toDouble()),
                onCheck = { state.setTick(s.photo.id, it) },
                onKeep = { state.setKeep(s.photo.id, !state.isKept(s.photo.id)) },
                onOpen = { state.viewer = ViewerRequest(list, list.indexOf(s)) }
            )
        }
    }
}

// end of Screens.kt
