package com.example.focuslauncher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                LauncherScreen()
            }
        }
    }
}

// ---------------------------------------------------------------------------------------
// Data
// ---------------------------------------------------------------------------------------

private data class AppEntry(val label: String, val pkg: String)

private data class AppState(val app: AppEntry, val limitMin: Int, val usedMs: Long) {
    val overLimit: Boolean get() = limitMin > 0 && usedMs >= limitMin * 60_000L
}

private data class Setup(val usage: Boolean, val accessibility: Boolean, val defaultHome: Boolean) {
    val complete: Boolean get() = usage && accessibility && defaultHome
}

private fun loadApps(context: Context): List<AppEntry> {
    val pm = context.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(intent, 0)
        .map { AppEntry(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
        .filter { it.pkg != context.packageName }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

private fun isAccessibilityOn(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    val me = ComponentName(context, BlockerService::class.java)
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
}

private fun isDefaultHome(context: Context): Boolean {
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
    val info = context.packageManager.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)
    return info?.activityInfo?.packageName == context.packageName
}

private fun load(context: Context, store: LimitStore): Pair<List<AppState>, Setup> {
    val hasUsage = UsageHelper.hasUsageAccess(context)
    val totals = if (hasUsage) UsageHelper.snapshot(context).totals else emptyMap()
    val limits = store.all()
    val apps = loadApps(context).map {
        AppState(it, limits[it.pkg] ?: 0, totals[it.pkg] ?: 0L)
    }
    return apps to Setup(hasUsage, isAccessibilityOn(context), isDefaultHome(context))
}

// ---------------------------------------------------------------------------------------
// UI
// ---------------------------------------------------------------------------------------

@Composable
private fun LauncherScreen() {
    val context = LocalContext.current
    val store = remember { LimitStore(context) }

    var apps by remember { mutableStateOf(emptyList<AppState>()) }
    var setup by remember { mutableStateOf(Setup(usage = true, accessibility = true, defaultHome = true)) }
    var editing by remember { mutableStateOf<AppState?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    // Refresh when the screen is visible: on open, every 15 seconds, and after a limit changes.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, reloadKey) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val (loadedApps, loadedSetup) = withContext(Dispatchers.Default) { load(context, store) }
                apps = loadedApps
                setup = loadedSetup
                delay(15_000)
            }
        }
    }

    // Apps that reached their limit are simply not shown until midnight.
    val visible = apps.filter { !it.overLimit }
    val hiddenCount = apps.size - visible.size

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 16.dp)
    ) {
        Text(
            text = "Focus Launcher",
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
        )

        if (!setup.complete) {
            SetupCard(setup)
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            items(visible, key = { it.app.pkg }) { state ->
                AppItem(
                    state = state,
                    onOpen = {
                        context.packageManager.getLaunchIntentForPackage(state.app.pkg)
                            ?.let { context.startActivity(it) }
                    },
                    onEdit = { editing = state }
                )
            }
        }

        if (hiddenCount > 0) {
            Text(
                text = if (hiddenCount == 1) "1 app hidden until midnight"
                else "$hiddenCount apps hidden until midnight",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        } else {
            Text(
                text = "Long-press an app to set a daily limit",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(vertical = 12.dp)
            )
        }
    }

    editing?.let { state ->
        var text by remember(state.app.pkg) {
            mutableStateOf(if (state.limitMin > 0) state.limitMin.toString() else "")
        }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(state.app.label) },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it.filter(Char::isDigit).take(4) },
                    label = { Text("Daily limit (minutes)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    store.setLimit(state.app.pkg, text.toIntOrNull() ?: 0)
                    editing = null
                    reloadKey++
                }) { Text("Save") }
            },
            dismissButton = {
                Row {
                    if (state.limitMin > 0) {
                        TextButton(onClick = {
                            store.setLimit(state.app.pkg, 0)
                            editing = null
                            reloadKey++
                        }) { Text("Remove limit") }
                    }
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                }
            }
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppItem(state: AppState, onOpen: () -> Unit, onEdit: () -> Unit) {
    val context = LocalContext.current
    val icon = remember(state.app.pkg) {
        runCatching {
            context.packageManager.getApplicationIcon(state.app.pkg)
                .toBitmap(96, 96)
                .asImageBitmap()
        }.getOrNull()
    }

    val subtitle = if (state.limitMin == 0) {
        "No limit"
    } else {
        val leftMs = (state.limitMin * 60_000L - state.usedMs).coerceAtLeast(0L)
        val leftMin = (leftMs + 59_999L) / 60_000L
        "Limit ${state.limitMin} min  ·  $leftMin min left"
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .combinedClickable(onClick = onOpen, onLongClick = onEdit)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (icon != null) {
            Image(bitmap = icon, contentDescription = null, modifier = Modifier.size(44.dp))
        } else {
            Column(modifier = Modifier.size(44.dp)) {}
        }
        Column(modifier = Modifier.padding(start = 16.dp)) {
            Text(state.app.label, color = Color.White, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, color = Color.Gray, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun SetupCard(setup: Setup) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "Finish setup",
            color = Color(0xFFFFB74D),
            style = MaterialTheme.typography.titleSmall
        )
        if (!setup.usage) {
            SetupButton("1. Allow usage access") {
                context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
            }
        }
        if (!setup.accessibility) {
            SetupButton("2. Turn on the Accessibility blocker") {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }
        if (!setup.defaultHome) {
            SetupButton("3. Set as default home app") {
                context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
            }
        }
    }
}

@Composable
private fun SetupButton(label: String, onClick: () -> Unit) {
    Button(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(label)
    }
}
