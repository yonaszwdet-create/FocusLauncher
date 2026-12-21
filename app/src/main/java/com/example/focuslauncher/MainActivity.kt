package com.example.focuslauncher

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                MainScreen()
            }
        }
    }
}

private data class AppEntry(val label: String, val pkg: String)

private data class AppState(val app: AppEntry, val limitMin: Int, val usedMs: Long) {
    val overLimit: Boolean get() = limitMin > 0 && usedMs >= limitMin * 60_000L
}

private data class Setup(val usage: Boolean, val overlay: Boolean, val notifications: Boolean) {
    val complete: Boolean get() = usage && overlay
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

private fun notificationsAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

private fun load(context: Context, store: LimitStore): Pair<List<AppState>, Setup> {
    val hasUsage = UsageHelper.hasUsageAccess(context)
    val totals = if (hasUsage) UsageHelper.snapshot(context).totals else emptyMap()
    val limits = store.all()
    val apps = loadApps(context).map { AppState(it, limits[it.pkg] ?: 0, totals[it.pkg] ?: 0L) }
    val setup = Setup(hasUsage, Settings.canDrawOverlays(context), notificationsAllowed(context))
    // Limited apps first, then the rest alphabetically.
    return apps.sortedWith(compareByDescending<AppState> { it.limitMin > 0 }.thenBy { it.app.label.lowercase() }) to setup
}

@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val store = remember { LimitStore(context) }

    var apps by remember { mutableStateOf(emptyList<AppState>()) }
    var setup by remember { mutableStateOf(Setup(usage = true, overlay = true, notifications = true)) }
    var editing by remember { mutableStateOf<AppState?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }

    val scope = rememberCoroutineScope()
    var smartOn by remember { mutableStateOf(store.smartOn) }
    var bedtimeOn by remember { mutableStateOf(store.bedtimeOn) }
    var insights by remember { mutableStateOf<List<HabitAnalyzer.Insight>?>(null) }
    var analyzing by remember { mutableStateOf(false) }

    val analyze: (Boolean) -> Unit = { applyAfter ->
        scope.launch {
            analyzing = true
            val result = withContext(Dispatchers.Default) { HabitAnalyzer.analyze(context) }
            insights = result
            if (applyAfter) {
                SmartLimits.apply(result, store)
                store.lastRun = UsageHelper.startOfToday()
                reloadKey++
            }
            analyzing = false
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, reloadKey) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val (loadedApps, loadedSetup) =
                    withContext(Dispatchers.Default) { load(context, store) }
                apps = loadedApps
                setup = loadedSetup
                // Start the monitor as soon as the two required permissions are on.
                if (loadedSetup.complete) {
                    try {
                        MonitorService.start(context)
                    } catch (_: Exception) {
                    }
                }
                delay(15_000)
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(horizontal = 16.dp)
    ) {
        Text(
            text = "Focus Limits",
            style = MaterialTheme.typography.headlineMedium,
            color = Color.White,
            modifier = Modifier.padding(top = 24.dp, bottom = 8.dp)
        )

        if (!setup.complete || !setup.notifications) {
            SetupCard(setup)
        } else {
            Text(
                text = "Running. Tap an app to set its daily limit.",
                color = Color(0xFF81C784),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            item {
                SmartCard(
                    smartOn = smartOn,
                    bedtimeOn = bedtimeOn,
                    insights = insights,
                    analyzing = analyzing,
                    onSmart = {
                        smartOn = it
                        store.smartOn = it
                        // Turning it on analyzes right away and sets limits for bad habits.
                        if (it) analyze(true)
                    },
                    onBedtime = {
                        bedtimeOn = it
                        store.bedtimeOn = it
                    },
                    onAnalyze = { analyze(false) },
                    onApply = {
                        insights?.let { list ->
                            SmartLimits.apply(list, store)
                            reloadKey++
                        }
                    }
                )
            }
            items(apps, key = { it.app.pkg }) { state ->
                AppItem(state, onClick = { editing = state })
            }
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
                        }) { Text("Remove") }
                    }
                    TextButton(onClick = { editing = null }) { Text("Cancel") }
                }
            }
        )
    }
}

@Composable
private fun AppItem(state: AppState, onClick: () -> Unit) {
    val context = LocalContext.current
    val icon = remember(state.app.pkg) {
        runCatching {
            context.packageManager.getApplicationIcon(state.app.pkg).toBitmap(96, 96).asImageBitmap()
        }.getOrNull()
    }

    val subtitle = when {
        state.limitMin == 0 -> "No limit"
        state.overLimit -> "Limit ${state.limitMin} min  ·  time is up for today"
        else -> {
            val leftMs = state.limitMin * 60_000L - state.usedMs
            val leftMin = (leftMs + 59_999L) / 60_000L
            "Limit ${state.limitMin} min  ·  $leftMin min left"
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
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
            Text(
                subtitle,
                color = if (state.overLimit) Color(0xFFE57373) else Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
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
        Text("Finish setup", color = Color(0xFFFFB74D), style = MaterialTheme.typography.titleSmall)
        if (!setup.usage) {
            Button(
                onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                modifier = Modifier.fillMaxWidth()
            ) { Text("1. Allow usage access") }
        }
        if (!setup.overlay) {
            Button(
                onClick = {
                    context.startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                            Uri.parse("package:${context.packageName}")
                        )
                    )
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("2. Allow display over other apps") }
        }
        if (!setup.notifications && context is ComponentActivity) {
            Button(
                onClick = {
                    context.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                },
                modifier = Modifier.fillMaxWidth()
            ) { Text("3. Allow notifications (keeps it running)") }
        }
    }
}

@Composable
private fun SmartCard(
    smartOn: Boolean,
    bedtimeOn: Boolean,
    insights: List<HabitAnalyzer.Insight>?,
    analyzing: Boolean,
    onSmart: (Boolean) -> Unit,
    onBedtime: (Boolean) -> Unit,
    onAnalyze: () -> Unit,
    onApply: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .background(Color(0xFF1C1B1F), androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Smart limits", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Finds heavy, night and compulsive use in the last 7 days and sets limits for you. Runs on the phone.",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(checked = smartOn, onCheckedChange = onSmart)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Bedtime lock", color = Color.White, style = MaterialTheme.typography.titleSmall)
                Text(
                    "Apps with a limit stay locked from 23:00 to 05:00.",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(checked = bedtimeOn, onCheckedChange = onBedtime)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onAnalyze, enabled = !analyzing) {
                Text(if (analyzing) "Analyzing..." else "Analyze my habits")
            }
            if (!insights.isNullOrEmpty()) {
                TextButton(onClick = onApply) { Text("Apply limits") }
            }
        }
        if (insights != null) {
            if (insights.isEmpty()) {
                Text(
                    "No bad habits found in the last 7 days. If usage access was just turned on, check again tomorrow.",
                    color = Color(0xFF81C784),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            for (item in insights.take(8)) {
                Column {
                    Text(
                        "${item.label}: ${item.avgMin} min/day, ${item.opensPerDay} opens/day",
                        color = Color.White,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        item.reasons.joinToString(", ") + "  ->  limit ${item.suggestedLimit} min",
                        color = Color(0xFFFFB74D),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}
