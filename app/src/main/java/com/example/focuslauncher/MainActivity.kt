package com.example.focuslauncher

import android.Manifest
import android.content.ComponentName
import android.app.DatePickerDialog
import android.app.admin.DevicePolicyManager
import android.app.TimePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Gate()
            }
        }
    }
}

private data class AppEntry(val label: String, val pkg: String)

private data class AppState(
    val app: AppEntry,
    val limitMin: Int,
    val usedMs: Long,
    val smart: Boolean,
    val locked: Boolean
) {
    val overLimit: Boolean get() = limitMin > 0 && usedMs >= limitMin * 60_000L
}

private data class DetoxInfo(
    val active: Boolean,
    val day: Int,
    val days: Int,
    val left: Int,
    val attemptsToday: Int,
    val attemptsTotal: Int,
    val baselineMin: Int,
    val savedMin: Int,
    val startsOn: Long = 0L
) {
    companion object {
        fun from(store: LimitStore): DetoxInfo {
            if (!store.detoxActive()) return DetoxInfo(false, 0, 0, 0, 0, 0, 0, 0, store.detoxScheduledStart())
            val elapsedDays =
                (System.currentTimeMillis() - store.detoxStart()) / (24.0 * 60 * 60 * 1000)
            val saved = (store.detoxBaselineMin * elapsedDays).toInt()
            return DetoxInfo(
                true, store.detoxDay(), store.detoxDays(), store.detoxDaysLeft(),
                store.detoxAttemptsToday(), store.detoxAttemptsTotal(),
                store.detoxBaselineMin, saved
            )
        }
    }
}

private fun fmtTime(min: Int): String = "%02d:%02d".format(min / 60, min % 60)

private fun fmtDate(ms: Long): String =
    SimpleDateFormat("d MMM yyyy", Locale.getDefault()).format(Date(ms))

private fun addDays(ms: Long, days: Int): Long =
    Calendar.getInstance().apply {
        timeInMillis = ms
        add(Calendar.DAY_OF_YEAR, days)
    }.timeInMillis

private fun pickTime(context: Context, initialMin: Int, onPicked: (Int) -> Unit) {
    TimePickerDialog(
        context,
        { _, h, m -> onPicked(h * 60 + m) },
        initialMin / 60,
        initialMin % 60,
        true
    ).show()
}

private fun pickDate(context: Context, initialMs: Long, onPicked: (Long) -> Unit) {
    val c = Calendar.getInstance().apply { timeInMillis = initialMs }
    DatePickerDialog(
        context,
        { _, y, mo, d ->
            val cal = Calendar.getInstance().apply {
                clear()
                set(y, mo, d)
            }
            onPicked(cal.timeInMillis)
        },
        c.get(Calendar.YEAR),
        c.get(Calendar.MONTH),
        c.get(Calendar.DAY_OF_MONTH)
    ).show()
}

private fun fmtMin(min: Int): String =
    if (min < 60) "$min min" else "${min / 60} h ${min % 60} min"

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

private fun isVideoBlockerOn(context: Context): Boolean {
    val enabled = Settings.Secure.getString(
        context.contentResolver,
        Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    ) ?: return false
    val me = ComponentName(context, VideoBlockerService::class.java)
    return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
}

private fun notificationsAllowed(context: Context): Boolean =
    Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

private fun load(context: Context, store: LimitStore): Pair<List<AppState>, Setup> {
    val hasUsage = UsageHelper.hasUsageAccess(context)
    val totals = if (hasUsage) UsageHelper.snapshot(context).totals else emptyMap()
    val limits = store.all()
    val detoxOn = store.detoxBlockingNow()
    val apps = loadApps(context).map {
        val locked = detoxOn && DetoxApps.isTarget(context, it.pkg) && !store.isDetoxExempt(it.pkg)
        AppState(it, limits[it.pkg] ?: 0, totals[it.pkg] ?: 0L, store.isSmart(it.pkg), locked)
    }
    val setup = Setup(hasUsage, Settings.canDrawOverlays(context), notificationsAllowed(context))
    // Limited apps first, then the rest alphabetically.
    val sorted = apps.sortedWith(
        compareByDescending<AppState> { it.limitMin > 0 }.thenBy { it.app.label.lowercase() }
    )
    return sorted to setup
}

@Composable
private fun Gate() {
    val context = LocalContext.current
    val store = remember { LimitStore(context) }
    var unlocked by rememberSaveable { mutableStateOf(!store.hasPin()) }

    // Lock again every time the app is left, so a PIN is needed each time it is opened.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP && store.hasPin()) unlocked = false
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    if (unlocked || !store.hasPin()) MainScreen() else PinScreen(store) { unlocked = true }
}

@Composable
private fun PinScreen(store: LimitStore, onUnlocked: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("Focus Limits", color = Color.White, style = MaterialTheme.typography.headlineMedium)
        Text(
            "Enter your PIN",
            color = Color.Gray,
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.padding(top = 8.dp, bottom = 16.dp)
        )
        OutlinedTextField(
            value = pin,
            onValueChange = {
                pin = it.filter(Char::isDigit).take(8)
                error = ""
            },
            label = { Text("PIN") },
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            singleLine = true
        )
        if (error.isNotEmpty()) {
            Text(
                error,
                color = Color(0xFFE57373),
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(top = 8.dp)
            )
        }
        Button(
            onClick = {
                val wait = store.pinLockedUntil() - System.currentTimeMillis()
                if (wait > 0) {
                    error = "Too many wrong tries. Wait ${wait / 1000 + 1} seconds."
                } else if (store.checkPin(pin)) {
                    onUnlocked()
                } else {
                    store.registerFailedPin()
                    pin = ""
                    error = "Wrong PIN"
                }
            },
            modifier = Modifier.padding(top = 16.dp)
        ) { Text("Unlock") }
    }
}

@Composable
private fun PinDialog(
    title: String,
    askNew: Boolean,
    store: LimitStore,
    onDismiss: () -> Unit,
    onOk: (String) -> Unit
) {
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var error by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = pin,
                    onValueChange = { pin = it.filter(Char::isDigit).take(8); error = "" },
                    label = { Text(if (askNew) "New PIN (4 to 8 digits)" else "PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    singleLine = true
                )
                if (askNew) {
                    OutlinedTextField(
                        value = again,
                        onValueChange = { again = it.filter(Char::isDigit).take(8); error = "" },
                        label = { Text("Type it again") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                        singleLine = true
                    )
                }
                if (error.isNotEmpty()) {
                    Text(error, color = Color(0xFFE57373), style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                if (askNew) {
                    when {
                        pin.length < 4 -> error = "Use at least 4 digits"
                        pin != again -> error = "The two PINs are different"
                        else -> onOk(pin)
                    }
                } else {
                    val wait = store.pinLockedUntil() - System.currentTimeMillis()
                    if (wait > 0) {
                        error = "Too many wrong tries. Wait ${wait / 1000 + 1} seconds."
                    } else if (store.checkPin(pin)) {
                        onOk(pin)
                    } else {
                        store.registerFailedPin()
                        pin = ""
                        error = "Wrong PIN"
                    }
                }
            }) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun AdultCard(
    filtered: Boolean,
    selected: String,
    guardOn: Boolean,
    onSelect: (String) -> Unit,
    onGuard: (Boolean) -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .background(Color(0xFF1C1B1F), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Block adult content in all apps", color = Color.White, style = MaterialTheme.typography.titleMedium)
        if (!DnsGuard.supported()) {
            Text(
                "This needs Android 9 or newer.",
                color = Color(0xFFE57373),
                style = MaterialTheme.typography.bodySmall
            )
            return@Column
        }
        Text(
            if (filtered) "Filter is ON for this phone." else "Filter is OFF. Set it up below.",
            color = if (filtered) Color(0xFF81C784) else Color(0xFFFFB74D),
            style = MaterialTheme.typography.titleSmall
        )
        Text(
            "It uses a filtering DNS service in Android's Private DNS setting. It works in browsers and apps " +
                "at once. It cannot see inside a post or video on a site that also allows other content.",
            color = Color.Gray,
            style = MaterialTheme.typography.bodySmall
        )
        for ((name, host) in DnsGuard.OPTIONS) {
            if (host == selected) {
                Button(onClick = { onSelect(host) }, modifier = Modifier.fillMaxWidth()) { Text(name) }
            } else {
                TextButton(onClick = { onSelect(host) }, modifier = Modifier.fillMaxWidth()) { Text(name) }
            }
        }
        Text(
            "Tap the button, then in Settings open Connections > More connection settings > Private DNS, " +
                "choose Private DNS provider hostname, paste, and Save. The name is copied for you: $selected",
            color = Color.Gray,
            style = MaterialTheme.typography.bodySmall
        )
        Button(
            onClick = {
                val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                cm.setPrimaryClip(ClipData.newPlainText("Private DNS hostname", selected))
                try {
                    context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                } catch (_: Exception) {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            },
            modifier = Modifier.fillMaxWidth()
        ) { Text("Copy the name and open Settings") }
        VideoRow("Warn me if the filter is turned off", guardOn, onGuard)
    }
}

@Composable
private fun ProtectCard(
    hasPin: Boolean,
    adminActive: Boolean,
    onPin: (Boolean) -> Unit,
    onAdmin: (Boolean) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .background(Color(0xFF1C1B1F), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Protect my settings", color = Color.White, style = MaterialTheme.typography.titleMedium)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("PIN lock", color = Color.White, style = MaterialTheme.typography.titleSmall)
                Text(
                    "The app asks for a PIN every time it is opened, so limits, schedules and detox " +
                        "cannot be changed without it. Tip: let someone you trust choose the PIN.",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(checked = hasPin, onCheckedChange = onPin)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Uninstall protection", color = Color.White, style = MaterialTheme.typography.titleSmall)
                Text(
                    "Android will not uninstall the app until this is turned off first.",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(checked = adminActive, onCheckedChange = onAdmin)
        }
    }
}

@Composable
private fun MainScreen() {
    val context = LocalContext.current
    val store = remember { LimitStore(context) }

    var apps by remember { mutableStateOf(emptyList<AppState>()) }
    var setup by remember { mutableStateOf(Setup(usage = true, overlay = true, notifications = true)) }
    var editing by remember { mutableStateOf<AppState?>(null) }
    var reloadKey by remember { mutableIntStateOf(0) }
    var bedtimeOn by remember { mutableStateOf(store.bedtimeOn) }
    var detox by remember { mutableStateOf(DetoxInfo.from(store)) }
    var confirmStop by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<HabitAnalyzer.DetoxReport?>(null) }
    var checking by remember { mutableStateOf(false) }
    var videoOn by remember { mutableStateOf(store.videoBlockOn) }
    var fbOn by remember { mutableStateOf(store.videoAppOn("fb")) }
    var igOn by remember { mutableStateOf(store.videoAppOn("ig")) }
    var ytOn by remember { mutableStateOf(store.videoAppOn("yt")) }
    var accessibilityOn by remember { mutableStateOf(true) }
    var videoBlocks by remember { mutableIntStateOf(0) }
    var allowMin by remember { mutableIntStateOf(store.videoAllowMin) }
    var usedMin by remember { mutableIntStateOf(0) }
    var fbDebug by remember { mutableStateOf(store.fbDebug) }
    var logCount by remember { mutableIntStateOf(0) }
    var videoSchedule by remember { mutableStateOf(store.schedule("video")) }
    var detoxSchedule by remember { mutableStateOf(store.schedule("detox")) }
    var hasPin by remember { mutableStateOf(store.hasPin()) }
    var adminActive by remember { mutableStateOf(false) }
    var pinAction by remember { mutableStateOf<String?>(null) }
    var dnsOk by remember { mutableStateOf(false) }
    var dnsHost by remember { mutableStateOf(DnsGuard.OPTIONS[0].second) }
    var dnsGuardOn by remember { mutableStateOf(store.dnsGuard) }
    val adminComponent = remember { ComponentName(context, AdminReceiver::class.java) }
    val scope = rememberCoroutineScope()

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(lifecycleOwner, reloadKey) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val (loadedApps, loadedSetup) =
                    withContext(Dispatchers.Default) { load(context, store) }
                apps = loadedApps
                setup = loadedSetup
                detox = DetoxInfo.from(store)
                accessibilityOn = isVideoBlockerOn(context)
                dnsOk = DnsGuard.isFiltered(context)
                adminActive = (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
                    .isAdminActive(adminComponent)
                videoBlocks = store.videoBlocksToday()
                usedMin = (store.videoUsedMs() / 60_000L).toInt()
                logCount = store.fbLogCount()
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
                text = "Running. Tap an app to set a limit or analyze it.",
                color = Color(0xFF81C784),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }

        LazyColumn(modifier = Modifier.weight(1f)) {
            item {
                ProtectCard(
                    hasPin = hasPin,
                    adminActive = adminActive,
                    onPin = { on -> pinAction = if (on) "set" else "off" },
                    onAdmin = { on ->
                        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                        if (on) {
                            context.startActivity(
                                Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, adminComponent)
                                    .putExtra(
                                        DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                                        "Stops Focus Limits from being uninstalled by accident or in a weak moment."
                                    )
                            )
                        } else if (hasPin) {
                            pinAction = "admin-off"
                        } else {
                            dpm.removeActiveAdmin(adminComponent)
                            adminActive = false
                        }
                    }
                )
            }
            item {
                AdultCard(
                    filtered = dnsOk,
                    selected = dnsHost,
                    guardOn = dnsGuardOn,
                    onSelect = { dnsHost = it },
                    onGuard = {
                        dnsGuardOn = it
                        store.dnsGuard = it
                    }
                )
            }
            item {
                DetoxCard(
                    detox = detox,
                    lockedCount = apps.count { it.locked },
                    report = report,
                    checking = checking,
                    onCheck = {
                        scope.launch {
                            checking = true
                            report = withContext(Dispatchers.Default) {
                                HabitAnalyzer.detoxReport(context, store)
                            }
                            checking = false
                        }
                    },
                    onStart = { days ->
                        scope.launch {
                            // Remember the usage before detox, to show the time saved later.
                            val before = report ?: withContext(Dispatchers.Default) {
                                HabitAnalyzer.detoxReport(context, store)
                            }
                            store.startDetox(days)
                            store.detoxBaselineMin = before.totalMin
                            detox = DetoxInfo.from(store)
                            reloadKey++
                        }
                    },
                    schedule = detoxSchedule,
                    onSchedule = {
                        detoxSchedule = it
                        store.saveSchedule("detox", it)
                    },
                    onStartRange = { startDay, endDay ->
                        scope.launch {
                            val before = report ?: withContext(Dispatchers.Default) {
                                HabitAnalyzer.detoxReport(context, store)
                            }
                            store.startDetoxRange(startDay, endDay)
                            store.detoxBaselineMin = before.totalMin
                            detox = DetoxInfo.from(store)
                            reloadKey++
                        }
                    },
                    onCancelScheduled = {
                        store.stopDetox()
                        detox = DetoxInfo.from(store)
                        reloadKey++
                    },
                    onStop = { confirmStop = true }
                )
            }
            item {
                VideoCard(
                    videoOn = videoOn,
                    fbOn = fbOn,
                    igOn = igOn,
                    ytOn = ytOn,
                    accessibilityOn = accessibilityOn,
                    blocksToday = videoBlocks,
                    allowMin = allowMin,
                    usedMin = usedMin,
                    fbDebug = fbDebug,
                    logCount = logCount,
                    schedule = videoSchedule,
                    onSchedule = {
                        videoSchedule = it
                        store.saveSchedule("video", it)
                    },
                    onAllow = {
                        allowMin = it
                        store.videoAllowMin = it
                    },
                    onDebug = {
                        fbDebug = it
                        store.fbDebug = it
                        if (it) store.clearFbLog()
                    },
                    onCopyLog = {
                        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Facebook test log", store.fbLog()))
                    },
                    onVideo = {
                        videoOn = it
                        store.videoBlockOn = it
                    },
                    onApp = { key, on ->
                        store.setVideoApp(key, on)
                        when (key) {
                            "fb" -> fbOn = on
                            "ig" -> igOn = on
                            else -> ytOn = on
                        }
                    }
                )
            }
            item {
                BedtimeCard(bedtimeOn) {
                    bedtimeOn = it
                    store.bedtimeOn = it
                }
            }
            items(apps, key = { it.app.pkg }) { state ->
                AppItem(state, onClick = { editing = state })
            }
        }
    }

    when (pinAction) {
        "set" -> PinDialog(
            title = "Set a PIN",
            askNew = true,
            store = store,
            onDismiss = { pinAction = null }
        ) {
            store.setPin(it)
            hasPin = true
            pinAction = null
        }
        "off" -> PinDialog(
            title = "Enter your PIN to turn the lock off",
            askNew = false,
            store = store,
            onDismiss = { pinAction = null }
        ) {
            store.clearPin()
            hasPin = false
            pinAction = null
        }
        "admin-off" -> PinDialog(
            title = "Enter your PIN to allow uninstalling",
            askNew = false,
            store = store,
            onDismiss = { pinAction = null }
        ) {
            (context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager)
                .removeActiveAdmin(adminComponent)
            adminActive = false
            pinAction = null
        }
    }

    if (confirmStop) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text("Stop the detox?") },
            text = { Text("You are on day ${detox.day} of ${detox.days}. Stopping now ends your streak.") },
            confirmButton = {
                TextButton(onClick = {
                    store.stopDetox()
                    detox = DetoxInfo.from(store)
                    confirmStop = false
                    reloadKey++
                }) { Text("Stop detox") }
            },
            dismissButton = {
                TextButton(onClick = { confirmStop = false }) { Text("Keep going") }
            }
        )
    }

    editing?.let { state ->
        var text by remember(state.app.pkg) {
            mutableStateOf(if (state.limitMin > 0) state.limitMin.toString() else "")
        }
        var result by remember(state.app.pkg) { mutableStateOf<HabitAnalyzer.Insight?>(null) }
        var busy by remember(state.app.pkg) { mutableStateOf(false) }
        var exempt by remember(state.app.pkg) { mutableStateOf(store.isDetoxExempt(state.app.pkg)) }

        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(state.app.label) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = text,
                        onValueChange = { text = it.filter(Char::isDigit).take(4) },
                        label = { Text("Daily limit (minutes)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true
                    )

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Allow during detox",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Switch(checked = exempt, onCheckedChange = {
                            exempt = it
                            store.setDetoxExempt(state.app.pkg, it)
                            reloadKey++
                        })
                    }

                    // Smart limit: looks at this one app only.
                    TextButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                result = withContext(Dispatchers.Default) {
                                    HabitAnalyzer.analyze(context, state.app.pkg).firstOrNull()
                                }
                                busy = false
                            }
                        }
                    ) { Text(if (busy) "Analyzing..." else "Analyze this app") }

                    result?.let { r ->
                        Text(
                            "Last 7 days: ${r.avgMin} min/day, ${r.opensPerDay} opens/day, " +
                                "${r.nightMin} min/day at night",
                            style = MaterialTheme.typography.bodySmall
                        )
                        if (r.suggestedLimit > 0) {
                            Text(
                                "Habit found: " + r.reasons.joinToString(", "),
                                color = Color(0xFFFFB74D),
                                style = MaterialTheme.typography.bodySmall
                            )
                            Button(onClick = {
                                store.setAutoLimit(state.app.pkg, r.suggestedLimit)
                                store.setSmart(state.app.pkg, true)
                                editing = null
                                reloadKey++
                            }) { Text("Use ${r.suggestedLimit} min, adjust daily") }
                        } else {
                            Text(
                                "No bad habit found for this app.",
                                color = Color(0xFF81C784),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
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

    val smartTag = if (state.smart) "  ·  smart" else ""
    val subtitle = when {
        state.locked -> "Locked for detox"
        state.limitMin == 0 -> "No limit"
        state.overLimit -> "Limit ${state.limitMin} min  ·  time is up for today$smartTag"
        else -> {
            val leftMs = state.limitMin * 60_000L - state.usedMs
            val leftMin = (leftMs + 59_999L) / 60_000L
            "Limit ${state.limitMin} min  ·  $leftMin min left$smartTag"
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
                color = if (state.overLimit || state.locked) Color(0xFFE57373) else Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun DetoxCard(
    detox: DetoxInfo,
    lockedCount: Int,
    report: HabitAnalyzer.DetoxReport?,
    checking: Boolean,
    onCheck: () -> Unit,
    schedule: LimitStore.Schedule,
    onSchedule: (LimitStore.Schedule) -> Unit,
    onStartRange: (Long, Long) -> Unit,
    onCancelScheduled: () -> Unit,
    onStart: (Int) -> Unit,
    onStop: () -> Unit
) {
    val context = LocalContext.current
    var from by remember { mutableStateOf(UsageHelper.startOfToday()) }
    var to by remember { mutableStateOf(addDays(UsageHelper.startOfToday(), 6)) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .background(Color(0xFF1C1B1F), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text("Detox mode", color = Color.White, style = MaterialTheme.typography.titleMedium)
        if (detox.active) {
            Text(
                "Day ${detox.day} of ${detox.days}",
                color = Color(0xFF81C784),
                style = MaterialTheme.typography.titleLarge
            )
            Text(
                "$lockedCount social media and video apps are locked. Days left, counting today: ${detox.left}.",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
            Text(
                "Tried to open a locked app: ${detox.attemptsToday} times today, ${detox.attemptsTotal} in total.",
                color = Color.White,
                style = MaterialTheme.typography.bodySmall
            )
            if (detox.baselineMin > 0) {
                Text(
                    "Time saved so far: about ${fmtMin(detox.savedMin)}. " +
                        "Before detox you used these apps about ${fmtMin(detox.baselineMin)} a day.",
                    color = Color(0xFF81C784),
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (schedule.hoursOn && schedule.fromMin != schedule.toMin) {
                Text(
                    "Locked daily from ${fmtTime(schedule.fromMin)} to ${fmtTime(schedule.toMin)}.",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            TextButton(onClick = onStop) { Text("Stop detox") }
        } else {
            Text(
                "Locks all social media and video apps completely. Telegram and WhatsApp stay open. " +
                    "To change which apps stay open, tap an app and use Allow during detox.",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
            Button(onClick = onCheck, enabled = !checking) {
                Text(if (checking) "Checking..." else "Check my habits")
            }
            if (report != null) {
                if (report.totalMin == 0) {
                    Text(
                        "No social media or video use found in the last 7 days. " +
                            "If usage access was just turned on, check again tomorrow.",
                        color = Color.Gray,
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Text(
                        "Last 7 days: ${fmtMin(report.totalMin)} a day, ${report.totalOpens} opens a day, " +
                            "${fmtMin(report.nightMin)} a day at night.",
                        color = Color.White,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        if (report.habits.isEmpty()) "No strong bad habit found."
                        else "Bad habits found: " + report.habits.joinToString(", ") + ".",
                        color = if (report.habits.isEmpty()) Color(0xFF81C784) else Color(0xFFFFB74D),
                        style = MaterialTheme.typography.bodySmall
                    )
                    for (item in report.apps.take(5)) {
                        Text(
                            "${item.label}: ${fmtMin(item.avgMin)} a day, ${item.opensPerDay} opens",
                            color = Color.Gray,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
                Button(onClick = { onStart(report.recommendedDays) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Start ${report.recommendedDays}-day detox (recommended)")
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { onStart(7) }) { Text("7 days") }
                    TextButton(onClick = { onStart(14) }) { Text("14 days") }
                    TextButton(onClick = { onStart(30) }) { Text("30 days") }
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { onStart(7) }) { Text("7 days") }
                    Button(onClick = { onStart(14) }) { Text("14 days") }
                    Button(onClick = { onStart(30) }) { Text("30 days") }
                }
            }

            if (detox.startsOn > 0L) {
                Text(
                    "Detox starts on ${fmtDate(detox.startsOn)}.",
                    color = Color(0xFFFFB74D),
                    style = MaterialTheme.typography.bodyMedium
                )
                TextButton(onClick = onCancelScheduled) { Text("Cancel scheduled detox") }
            }
            Text("Or choose the dates", color = Color.White, style = MaterialTheme.typography.bodyMedium)
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    pickDate(context, from) {
                        from = it
                        if (to < it) to = it
                    }
                }) { Text(fmtDate(from)) }
                Text("to", color = Color.Gray)
                TextButton(onClick = { pickDate(context, to) { to = maxOf(it, from) } }) {
                    Text(fmtDate(to))
                }
            }
            Button(onClick = { onStartRange(from, to) }, modifier = Modifier.fillMaxWidth()) {
                Text("Start detox on these dates")
            }
            Text(
                "Lock only at certain hours of the day",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
            ScheduleEditor(schedule, showDates = false, onChange = onSchedule)
        }
    }
}

@Composable
private fun VideoCard(
    videoOn: Boolean,
    fbOn: Boolean,
    igOn: Boolean,
    ytOn: Boolean,
    accessibilityOn: Boolean,
    blocksToday: Int,
    allowMin: Int,
    usedMin: Int,
    fbDebug: Boolean,
    logCount: Int,
    onAllow: (Int) -> Unit,
    onDebug: (Boolean) -> Unit,
    onCopyLog: () -> Unit,
    schedule: LimitStore.Schedule,
    onSchedule: (LimitStore.Schedule) -> Unit,
    onVideo: (Boolean) -> Unit,
    onApp: (String, Boolean) -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .background(Color(0xFF1C1B1F), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Block videos only", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Text(
                    "Text and photos keep working. Only the video screens are blocked.",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Switch(checked = videoOn, onCheckedChange = onVideo)
        }
        if (videoOn) {
            VideoRow("Facebook: video player and Reels", fbOn) { onApp("fb", it) }
            VideoRow("Instagram: Reels", igOn) { onApp("ig", it) }
            VideoRow("YouTube: Shorts (long videos stay open)", ytOn) { onApp("yt", it) }

            Text(
                "Video time allowed per day",
                color = Color.White,
                style = MaterialTheme.typography.bodyMedium
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for ((minutes, label) in listOf(0 to "None", 10 to "10 min", 30 to "30 min", 60 to "1 hour")) {
                    if (allowMin == minutes) {
                        Button(onClick = { onAllow(minutes) }) { Text(label) }
                    } else {
                        TextButton(onClick = { onAllow(minutes) }) { Text(label) }
                    }
                }
            }
            Text(
                if (allowMin == 0) "No video is allowed. Every video screen is blocked."
                else "Used today: $usedMin of $allowMin min. After that, videos are blocked until tomorrow.",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )

            Text("When to block", color = Color.White, style = MaterialTheme.typography.bodyMedium)
            ScheduleEditor(schedule, showDates = true, onChange = onSchedule)
            if (!accessibilityOn) {
                Text(
                    "One more step: turn on Focus Limits under Accessibility, in Installed apps.",
                    color = Color(0xFFFFB74D),
                    style = MaterialTheme.typography.bodySmall
                )
                Button(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("Open Accessibility settings") }
            } else {
                Text(
                    "Active. Videos blocked today: $blocksToday",
                    color = Color(0xFF81C784),
                    style = MaterialTheme.typography.bodySmall
                )
            }

            VideoRow("Facebook test log (if videos are not blocked)", fbDebug, onDebug)
            if (fbDebug) {
                Text(
                    "Open Facebook, open a video, wait 3 seconds, come back here and tap Copy log. " +
                        "Send the text to me. It lists what is on the screen and can include a few words " +
                        "of posts or names, so read it first.",
                    color = Color.Gray,
                    style = MaterialTheme.typography.bodySmall
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onCopyLog, enabled = logCount > 0) { Text("Copy log") }
                    Text(
                        "$logCount screens saved",
                        color = Color.Gray,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }
    }
}

@Composable
private fun ScheduleEditor(
    schedule: LimitStore.Schedule,
    showDates: Boolean,
    onChange: (LimitStore.Schedule) -> Unit
) {
    val context = LocalContext.current
    VideoRow("Only during certain hours", schedule.hoursOn) { onChange(schedule.copy(hoursOn = it)) }
    if (schedule.hoursOn) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("From", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = {
                pickTime(context, schedule.fromMin) { onChange(schedule.copy(fromMin = it)) }
            }) { Text(fmtTime(schedule.fromMin)) }
            Text("to", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = {
                pickTime(context, schedule.toMin) { onChange(schedule.copy(toMin = it)) }
            }) { Text(fmtTime(schedule.toMin)) }
        }
        Text(
            "Hours can pass midnight, for example 22:00 to 06:00.",
            color = Color.Gray,
            style = MaterialTheme.typography.bodySmall
        )
    }
    if (showDates) {
        VideoRow("Only on certain dates", schedule.datesOn) { onChange(schedule.copy(datesOn = it)) }
        if (schedule.datesOn) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    pickDate(context, schedule.startDay) {
                        onChange(schedule.copy(startDay = it, endDay = maxOf(schedule.endDay, it)))
                    }
                }) { Text(fmtDate(schedule.startDay)) }
                Text("to", color = Color.Gray, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = {
                    pickDate(context, schedule.endDay) {
                        onChange(schedule.copy(endDay = maxOf(it, schedule.startDay)))
                    }
                }) { Text(fmtDate(schedule.endDay)) }
            }
        }
    }
}

@Composable
private fun VideoRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label,
            color = Color.White,
            modifier = Modifier.weight(1f),
            style = MaterialTheme.typography.bodyMedium
        )
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun BedtimeCard(bedtimeOn: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .background(Color(0xFF1C1B1F), RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text("Bedtime lock", color = Color.White, style = MaterialTheme.typography.titleSmall)
            Text(
                "Apps with a limit stay locked from 23:00 to 05:00.",
                color = Color.Gray,
                style = MaterialTheme.typography.bodySmall
            )
        }
        Switch(checked = bedtimeOn, onCheckedChange = onChange)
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
