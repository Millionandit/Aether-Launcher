package com.neoapps.neolauncher.compose.pages.preferences

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.android.launcher3.R
import com.android.launcher3.util.ComponentKey
import com.neoapps.neolauncher.compose.components.ViewWithActionBar
import com.neoapps.neolauncher.compose.components.preferences.PreferenceGroup
import com.neoapps.neolauncher.util.PrivilegeManager
import com.neoapps.neolauncher.util.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AetherPrefsPage() {
    val context = LocalContext.current
    val prefs = context.prefs
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("Checking...") }
    var busy by remember { mutableStateOf(false) }
    val boostedPref = prefs.boostedGamesSet
    val boostedState by boostedPref.getState()
    var boostedSelection by remember { mutableStateOf(boostedPref.getValue()) }
    var boostedNames by remember { mutableStateOf(emptyList<String>()) }

    LaunchedEffect(boostedState) {
        boostedSelection = boostedState
        boostedNames = withContext(Dispatchers.IO) { resolveBoostedAppNames(context, boostedState) }
    }

    fun refresh() {
        scope.launch {
            status = withContext(Dispatchers.IO) { PrivilegeManager.refreshStatus(context) }
            // Re-read on resume so returning from the Boosted Games picker is reflected immediately.
            boostedSelection = withContext(Dispatchers.IO) { boostedPref.getValue() }
            boostedNames = withContext(Dispatchers.IO) { resolveBoostedAppNames(context, boostedSelection) }
        }
    }

    LaunchedEffect(Unit) {
        PrivilegeManager.ensureShizukuListeners()
        refresh()
    }

    // Refresh when returning from Dhizuku/Shizuku app after granting permission.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    ViewWithActionBar(
        title = stringResource(R.string.aether_privilege_title)
    ) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            contentPadding = paddingValues,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = stringResource(R.string.aether_privilege_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = status,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.aether_privilege_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(
                                enabled = !busy,
                                onClick = {
                                    busy = true
                                    PrivilegeManager.requestShizukuPermission {
                                        scope.launch {
                                            status = withContext(Dispatchers.IO) { PrivilegeManager.refreshStatus(context) }
                                            busy = false
                                        }
                                    }
                                }) { Text(stringResource(R.string.aether_grant_shizuku)) }
                            OutlinedButton(
                                enabled = !busy,
                                onClick = {
                                    busy = true
                                    PrivilegeManager.requestDhizukuPermission(context) {
                                        scope.launch {
                                            status = withContext(Dispatchers.IO) { PrivilegeManager.refreshStatus(context) }
                                            busy = false
                                        }
                                    }
                                }) { Text(stringResource(R.string.aether_grant_dhizuku)) }
                        }
                        OutlinedButton(onClick = { refresh() }, enabled = !busy) {
                            Text(stringResource(R.string.aether_refresh_status))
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
                        Text(
                            text = stringResource(R.string.aether_boosted_games),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.aether_boosted_games_summary),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (boostedSelection.isNotEmpty()) {
                            Text(
                                text = stringResource(
                                    R.string.aether_boosted_games_selected,
                                    boostedSelection.size
                                ) + ": " + boostedNames.joinToString(", "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        } else {
                            Text(
                                text = "No boosted games selected yet.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            item {
                PreferenceGroup(
                    heading = null,
                    prefs = listOf(boostedPref)
                )
            }
        }
    }
}

private fun resolveBoostedAppNames(context: Context, keys: Set<String>): List<String> {
    val pm = context.packageManager
    return keys.mapNotNull { key ->
        val pkg = runCatching { ComponentKey.fromString(key) }.getOrNull()
            ?.componentName?.packageName
            ?: key.substringBefore('#').substringBefore('/')
        if (pkg.isBlank()) return@mapNotNull null
        val label = runCatching { pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString() }.getOrNull()
        label?.takeIf { it.isNotBlank() } ?: pkg
    }.sortedWith(String.CASE_INSENSITIVE_ORDER)
}
