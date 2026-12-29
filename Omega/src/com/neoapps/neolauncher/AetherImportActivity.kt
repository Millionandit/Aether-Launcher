package com.neoapps.neolauncher

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.neoapps.neolauncher.compose.components.PairipChoiceDialog
import com.neoapps.neolauncher.sandbox.PairipBadgeStore
import com.neoapps.neolauncher.sandbox.PairipImporter
import com.neoapps.neolauncher.sandbox.PairipStatus
import com.neoapps.neolauncher.sandbox.SandboxIconCache
import com.neoapps.neolauncher.theme.OmegaAppTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Entry point for shared/opened APK, XAPK and APKS files. Detects Pairip first,
 * then either imports directly or offers the one-tap auto-patch flow.
 */
class AetherImportActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val uris = mutableListOf<Uri>()
        when (intent?.action) {
            Intent.ACTION_SEND -> {
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(uris::add)
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let(uris::addAll)
            }
            Intent.ACTION_VIEW -> {
                intent.data?.let(uris::add)
            }
        }
        if (uris.isEmpty()) {
            Toast.makeText(
                this,
                "No APK/APKS/XAPK file was received. Share or open a valid file and try again.",
                Toast.LENGTH_LONG,
            ).show()
            finish()
            return
        }

        setContent {
            OmegaAppTheme {
                ImportScreen(uris = uris, onFinish = { finish() })
            }
        }
    }

    @Composable
    private fun ImportScreen(uris: List<Uri>, onFinish: () -> Unit) {
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var scans by remember { mutableStateOf<List<PairipImporter.Scan>>(emptyList()) }
        var showChoice by remember { mutableStateOf(false) }
        var busy by remember { mutableStateOf(true) }
        var progress by remember { mutableStateOf("Scanning package for Google Pairip…") }

        suspend fun runImport(autoPatch: Boolean) {
            showChoice = false
            busy = true
            var imported = 0
            val errors = mutableListOf<String>()
            for (scan in scans) {
                progress = "Importing ${scan.displayName}…"
                val result = PairipImporter.import(context, scan, autoPatch) { text -> progress = text }
                val record = result.record
                if (record != null) {
                    imported++
                    PairipBadgeStore.set(
                        context,
                        record.packageName,
                        when {
                            result.patched -> PairipStatus.PATCHED
                            result.detected -> PairipStatus.PROTECTED
                            else -> PairipStatus.NONE
                        },
                    )
                    runCatching {
                        withContext(Dispatchers.IO) {
                            SandboxIconCache.ensureCached(context, record.packageName)
                        }
                    }
                } else {
                    result.error?.let(errors::add)
                }
            }
            val message = if (imported > 0) {
                "Imported $imported app(s) to Aether Sandbox." +
                    if (autoPatch) " Pairip patch applied." else ""
            } else {
                errors.firstOrNull()
                    ?: "Couldn't import the selected file. Make sure it is a complete .apk, .apks, or .xapk download."
            }
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
            onFinish()
        }

        LaunchedEffect(Unit) {
            try {
                scans = withContext(Dispatchers.IO) {
                    uris.map { uri -> PairipImporter.copyAndScan(context, uri) }
                }
                if (scans.any { it.detected }) {
                    showChoice = true
                    busy = false
                    progress = ""
                } else {
                    runImport(autoPatch = false)
                }
            } catch (t: Throwable) {
                Toast.makeText(context, "Scan failed: ${t.message ?: "unknown error"}", Toast.LENGTH_LONG).show()
                onFinish()
            }
        }

        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            if (busy) {
                Surface(
                    shape = RoundedCornerShape(24.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                    tonalElevation = 6.dp,
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 32.dp, vertical = 26.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        CircularProgressIndicator()
                        Spacer(Modifier.height(14.dp))
                        Text(
                            text = progress,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        }

        if (showChoice) {
            val matched = scans.firstOrNull { it.detected }?.matchedEntries.orEmpty()
            PairipChoiceDialog(
                matchedEntries = matched,
                busy = busy,
                progress = progress,
                onAutoPatch = { scope.launch { runImport(autoPatch = true) } },
                onProceed = { scope.launch { runImport(autoPatch = false) } },
                onDismiss = onFinish,
            )
        }
    }
}
