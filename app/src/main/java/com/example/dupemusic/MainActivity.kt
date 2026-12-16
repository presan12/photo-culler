package com.example.dupemusic

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent { PhotoApp() }
    }
}

@Composable
fun PhotoApp() {
    val systemDark = isSystemInDarkTheme()
    var dark by remember { mutableStateOf(systemDark) }
    MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
        Scaffold { pad ->
            Column(Modifier.fillMaxSize().padding(pad)) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Photo Culler",
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Text("Dark ")
                    Switch(checked = dark, onCheckedChange = { dark = it })
                }
                PermissionGate()
            }
        }
    }
}

@Composable
fun PermissionGate() {
    val context = LocalContext.current
    val perm = if (Build.VERSION.SDK_INT >= 33) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }
    var granted by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED)
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        granted = it
    }
    if (granted) {
        PhotoScreen()
    } else {
        Column(Modifier.fillMaxSize().padding(24.dp)) {
            Text("Photo Culler needs permission to read your photos.")
            Button(onClick = { launcher.launch(perm) }, modifier = Modifier.padding(top = 16.dp)) {
                Text("Allow photo access")
            }
        }
    }
}

@Composable
fun PhotoScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state = remember { AppState(context, scope) }
    val trashLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { state.onTrashResult(it.resultCode == Activity.RESULT_OK) }
    state.launchTrash = { req -> trashLauncher.launch(req) }
    LaunchedEffect(Unit) { state.loadFolders() }

    Column(Modifier.fillMaxSize()) {
        when (state.stage) {
            0 -> FolderScreen(state)
            1 -> ProgressScreen(state)
            else -> ResultsScreen(state)
        }
    }
    state.viewer?.let { PhotoViewer(state, it.items, it.index) { state.viewer = null } }
    state.compare?.let { CompareDialog(state, it) { state.compare = null } }
}

// end of MainActivity.kt
