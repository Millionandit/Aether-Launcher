package com.neoapps.neolauncher.compose.pages.preferences

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.launcher3.R
import com.aether.virtualcore.SmartServiceManager
import com.aether.virtualcore.VirtualAppRecord
import com.aether.virtualcore.VirtualCore
import com.android.launcher3.model.data.ItemInfo
import com.neoapps.neolauncher.NeoLauncher
import com.neoapps.neolauncher.compose.components.PairipChoiceDialog
import com.neoapps.neolauncher.compose.components.ViewWithActionBar
import com.neoapps.neolauncher.sandbox.PairipBadgeStore
import com.neoapps.neolauncher.sandbox.PairipImporter
import com.neoapps.neolauncher.sandbox.PairipStatus
import com.neoapps.neolauncher.sandbox.SandboxIconCache
import com.neoapps.neolauncher.sandbox.SandboxWarm
import com.neoapps.neolauncher.util.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private data class ImportProgressState(val label: String, val percent: Int?)

@Composable
fun SandboxManagerPage() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var apps by remember { mutableStateOf<List<VirtualAppRecord>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var importProgress by remember { mutableStateOf<ImportProgressState?>(null) }
    var message by remember { mutableStateOf("") }
    var errorTitle by remember { mutableStateOf<String?>(null) }
    var errorDetail by remember { mutableStateOf<String?>(null) }
    var microGEnabled by remember { mutableStateOf(SmartServiceManager.isMicroGEnabled(context)) }
    var microGStatus by remember { mutableStateOf(SmartServiceManager.getStatusText(context)) }
    var hasNativeGms by remember { mutableStateOf(SmartServiceManager.hasNativeGoogleServices(context)) }
    var googleAccounts by remember { mutableStateOf<List<String>>(emptyList()) }
    var pairipScan by remember { mutableStateOf<PairipImporter.Scan?>(null) }
    val keepSandboxWarm by context.prefs.keepSandboxWarm.getState()

    fun refresh() {
        apps = VirtualCore.getUserVirtualApps(context)
        microGEnabled = SmartServiceManager.isMicroGEnabled(context)
        microGStatus = SmartServiceManager.getStatusText(context)
        hasNativeGms = SmartServiceManager.hasNativeGoogleServices(context)
        googleAccounts = SmartServiceManager.getVirtualGoogleAccounts()
    }

    // Keep the connected Google account up to date when returning from microG sign-in.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) refresh()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun showError(title: String, detail: String) {
        errorTitle = title
        errorDetail = detail
    }

    fun startImport(scan: PairipImporter.Scan, autoPatch: Boolean) {
        busy = true
        importProgress = ImportProgressState(
            if (autoPatch) "Auto-patching Pairip package…" else "Preparing installation…",
            null,
        )
        message = if (autoPatch) "Auto-patching Pairip package…" else "Importing package…"
        val progressListener = VirtualCore.ImportProgressListener { p ->
            scope.launch(Dispatchers.Main) {
                importProgress = ImportProgressState(
                    p.stage.ifBlank { "Installing into Aether Sandbox…" },
                    if (p.percent >= 0) p.percent else null,
                )
            }
        }
        VirtualCore.setImportProgressListener(progressListener)
        scope.launch {
            try {
                val result = withContext(Dispatchers.IO) {
                    PairipImporter.import(context, scan, autoPatch) { text ->
                        withContext(Dispatchers.Main) {
                            message = text
                            if (importProgress == null) {
                                importProgress = ImportProgressState(text, null)
                            }
                        }
                    }
                }
                val rec = result.record
                if (rec != null) {
                    PairipBadgeStore.set(
                        context,
                        rec.packageName,
                        when {
                            result.patched -> PairipStatus.PATCHED
                            result.detected -> PairipStatus.PROTECTED
                            else -> PairipStatus.NONE
                        },
                    )
                    runCatching {
                        withContext(Dispatchers.IO) { SandboxIconCache.ensureCached(context, rec.packageName) }
                    }
                    importProgress = ImportProgressState("Complete", 100)
                    message = "Imported: ${rec.label}." + if (result.patched) " Pairip patch applied." else ""
                    Toast.makeText(context, "Imported ${rec.label}", Toast.LENGTH_SHORT).show()
                } else {
                    val reason = result.error?.takeIf { it.isNotBlank() }
                        ?: VirtualCore.getLastError().ifBlank {
                            "Import failed. Make sure you selected a complete .apk, .apks, .xapk, or .apkm file."
                        }
                    message = reason
                    showError("Couldn't import app", reason)
                }
                pairipScan = null
                refresh()
            } finally {
                VirtualCore.clearImportProgressListener(progressListener)
                importProgress = null
                busy = false
            }
        }
    }

    LaunchedEffect(Unit) {
        // Auto-provision bundled microG silently on first sandbox entry.
        val provisionError = withContext(Dispatchers.IO) {
            runCatching { VirtualCore.init(context) }.exceptionOrNull()?.let {
                "Sandbox initialization had a problem: ${it.message ?: "unknown error"}. You can still try importing apps."
            } ?: runCatching { SmartServiceManager.ensureMicroGProvisioned(context) }.exceptionOrNull()?.let {
                "microG could not be prepared automatically. Google sign-in games may not work until this is fixed."
            }
        }
        refresh()
        if (provisionError != null) {
            message = provisionError
        }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        importProgress = ImportProgressState("Scanning package…", null)
        message = "Scanning package for Google Pairip…"
        scope.launch {
            val scan = runCatching { withContext(Dispatchers.IO) { PairipImporter.copyAndScan(context, uri) } }.getOrNull()
            if (scan == null) {
                val reason = "Couldn't read the selected file. Try downloading the APK/XAPK/APKM again."
                message = reason
                showError("Couldn't scan package", reason)
                importProgress = null
                busy = false
                return@launch
            }
            if (scan.detected) {
                pairipScan = scan
                importProgress = null
                busy = false
                message = "Google Pairip detected in ${scan.displayName}."
            } else {
                startImport(scan, autoPatch = false)
            }
        }
    }

    ViewWithActionBar(title = stringResource(R.string.aether_sandbox_manager_title)) { paddingValues ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
            contentPadding = paddingValues,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Aether Labs", style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.SemiBold)
                            Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(999.dp)) {
                                Text(stringResource(R.string.aether_labs_badge), modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                            }
                        }
                        Text(stringResource(R.string.aether_sandbox_manager_subtitle), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("Experimental: sandboxed app isolation is in beta. Some apps may not work yet.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Google Services (microG)", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        if (hasNativeGms) {
                            Surface(
                                color = MaterialTheme.colorScheme.tertiaryContainer,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Text(
                                    "Built-in microG is disabled because this device already has native Google Play Services (com.google.android.gms). Use your device's Google account for sign-in.",
                                    modifier = Modifier.padding(12.dp),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                        } else {
                            Text("Bundled microG is auto-provisioned for sandboxed games. No official Play Store APK required.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text("Status:", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                if (hasNativeGms) "Disabled (native Google Play Services)" else microGStatus,
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (!hasNativeGms && microGStatus.contains("Running")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (googleAccounts.isNotEmpty()) {
                            Surface(
                                color = MaterialTheme.colorScheme.primaryContainer,
                                shape = RoundedCornerShape(12.dp)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        "Signed in as: ${googleAccounts.joinToString(", ")}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Text(
                                        "Connected to Aether Sandbox via microG.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Enable microG for sandboxed games", style = MaterialTheme.typography.bodyMedium)
                                Text("OFF = never start microG. ON = start on-demand and stop when last game exits.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = microGEnabled, onCheckedChange = {
                                microGEnabled = it
                                SmartServiceManager.setMicroGEnabled(context, it)
                                refresh()
                            })
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(stringResource(R.string.keep_sandbox_warm_title), style = MaterialTheme.typography.bodyMedium)
                                Text(stringResource(R.string.keep_sandbox_warm_summary), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(checked = keepSandboxWarm, onCheckedChange = {
                                context.prefs.keepSandboxWarm.setValue(it)
                                if (it) SandboxWarm.warm(context)
                            })
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            // Circular microG Settings button with a crisp gear icon.
                            OutlinedButton(
                                modifier = Modifier.size(48.dp),
                                shape = CircleShape,
                                contentPadding = PaddingValues(0.dp),
                                enabled = !busy && !hasNativeGms,
                                onClick = {
                                    busy = true
                                    scope.launch {
                                        val ok = withContext(Dispatchers.IO) {
                                            VirtualCore.launchMicroGSettings(context)
                                        }
                                        busy = false
                                        refresh()
                                        if (!ok) {
                                            showError(
                                                "microG Settings not available",
                                                "Couldn't open microG Settings inside the virtual environment. Make sure microG is ON and provisioned, then try again."
                                            )
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Settings,
                                    contentDescription = "microG Settings",
                                    modifier = Modifier.size(20.dp),
                                )
                            }
                            if (googleAccounts.isEmpty()) {
                                // Disabled when native GMS is present; hidden once signed in.
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 6.dp),
                                    enabled = !busy && !hasNativeGms,
                                    onClick = {
                                        busy = true
                                        scope.launch {
                                            val ok = withContext(Dispatchers.IO) {
                                                // Launch sandboxed microG inside BlackBox only.
                                                // Never use host AccountManager/chooser or host com.google.android.gms.
                                                VirtualCore.launch(context, "com.google.android.gms")
                                            }
                                            busy = false
                                            refresh()
                                            if (!ok) {
                                                showError(
                                                    "microG sign-in not available",
                                                    "Couldn't open sandboxed microG inside the virtual environment. Make sure microG is ON and provisioned, then launch a sandboxed Google-sign-in game once and try again."
                                                )
                                            }
                                        }
                                    }
                                ) {
                                    Text(
                                        "Sign in to Google",
                                        maxLines = 1,
                                        fontSize = 13.sp,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (googleAccounts.isNotEmpty()) {
                                OutlinedButton(
                                    modifier = Modifier.weight(1f),
                                    contentPadding = PaddingValues(horizontal = 4.dp),
                                    enabled = !busy,
                                    onClick = {
                                        val email = googleAccounts.first()
                                        busy = true
                                        scope.launch {
                                            val removed = withContext(Dispatchers.IO) {
                                                SmartServiceManager.removeVirtualGoogleAccount(email)
                                            }
                                            refresh()
                                            message = if (removed) "Removed Google account $email from the sandbox."
                                            else "Couldn't remove Google account $email. Try again."
                                            busy = false
                                        }
                                    }
                                ) {
                                    Text(
                                        "Remove Account",
                                        maxLines = 1,
                                        fontSize = 13.sp,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            OutlinedButton(
                                modifier = Modifier.weight(1f),
                                contentPadding = PaddingValues(horizontal = 6.dp),
                                onClick = { refresh() }
                            ) {
                                Text("Refresh", maxLines = 1, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }

            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Get Apps (Aurora Store)", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
                        Text("Use Aurora Store to download apps, then share/open the APK/APKS/XAPK to Aether to import into sandbox.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                val launch = context.packageManager.getLaunchIntentForPackage("com.aurora.store")
                                if (launch != null) {
                                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(launch)
                                } else {
                                    val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://auroraoss.com/"))
                                    i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    context.startActivity(i)
                                }
                            }) { Text("Open Aurora Store") }
                            OutlinedButton(enabled = !busy, onClick = { importLauncher.launch(arrayOf("application/vnd.android.package-archive", "application/octet-stream", "application/zip", "*/*")) }) {
                                Text("Import APK/XAPK/APKM")
                            }
                        }
                        val progress = importProgress
                        if (busy && progress != null) {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        progress.label,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f),
                                    )
                                    if (progress.percent != null) {
                                        Text(
                                            "${progress.percent}%",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                val percent = progress.percent
                                if (percent != null) {
                                    LinearProgressIndicator(
                                        progress = { (percent / 100f).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                        if (message.isNotBlank()) {
                            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }

            item {
                Text("Sandboxed apps", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
            }
            items(apps, key = { it.packageName }) { app ->
                val isSystemMicroG = com.aether.virtualcore.VirtualCore.isMicroGSystemPackage(app.packageName) || app.source == "microg-bundled"
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
                ) {
                    Row(modifier = Modifier.padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(app.label, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurface)
                                val badge = PairipBadgeStore.get(context, app.packageName)
                                if (badge != PairipStatus.NONE) {
                                    val patched = badge == PairipStatus.PATCHED
                                    Surface(
                                        color = if (patched) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.tertiaryContainer,
                                        shape = RoundedCornerShape(999.dp),
                                    ) {
                                        Text(
                                            text = if (patched) "Pairip Patched" else "Pairip Protected",
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = if (patched) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onTertiaryContainer,
                                        )
                                    }
                                }
                            }
                            Text("${app.packageName} • ${app.source}${if (app.usesMicroG) " • microG" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (isSystemMicroG) {
                                Text("System component (locked)", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        if (!isSystemMicroG) {
                            OutlinedButton(onClick = {
                                val pkg = app.packageName
                                busy = true
                                scope.launch {
                                    val ok = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val userId = com.aether.virtualcore.BlackBoxCore.USER_ID
                                            top.niunaijun.blackbox.BlackBoxCore.get()
                                                .uninstallPackageAsUser(pkg, userId)
                                            SandboxIconCache.deleteCached(context, pkg)
                                            PairipBadgeStore.clear(context, pkg)
                                            true
                                        }.getOrDefault(false)
                                    }
                                    // Drop the launcher shortcut and local metadata, then reload the list.
                                    runCatching {
                                        VirtualCore.remove(context, pkg)
                                        val launcher = NeoLauncher.getLauncher(context)
                                        launcher?.modelWriter?.deleteItemsFromDatabase({ info: ItemInfo ->
                                            info.intent?.getStringExtra(VirtualCore.EXTRA_PACKAGE) == pkg ||
                                                info.intent?.component?.packageName == pkg
                                        }, "sandbox_remove")
                                    }
                                    refresh()
                                    message = if (ok) {
                                        "Removed ${app.label} from the sandbox."
                                    } else {
                                        "Removed the sandbox entry; the engine reported a problem cleaning up."
                                    }
                                    busy = false
                                }
                            }, enabled = !busy) { Text("Remove") }
                        }
                    }
                }
            }
            item {
                if (message.isNotBlank()) {
                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                    ) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Status", style = MaterialTheme.typography.titleSmall)
                            Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }

            item { Spacer(modifier = Modifier.height(24.dp)) }
        }

        if (errorTitle != null && errorDetail != null) {
            AlertDialog(
                onDismissRequest = { errorTitle = null; errorDetail = null },
                confirmButton = {
                    TextButton(onClick = { errorTitle = null; errorDetail = null }) { Text("OK") }
                },
                title = { Text(errorTitle ?: "Something went wrong") },
                text = { Text(errorDetail ?: "An unexpected problem happened. Please try again.") }
            )
        }

        pairipScan?.let { scan ->
            PairipChoiceDialog(
                matchedEntries = scan.matchedEntries,
                busy = busy,
                progress = message,
                onAutoPatch = { startImport(scan, autoPatch = true) },
                onProceed = { startImport(scan, autoPatch = false) },
                onDismiss = { pairipScan = null; busy = false; message = "" },
            )
        }
    }
}
