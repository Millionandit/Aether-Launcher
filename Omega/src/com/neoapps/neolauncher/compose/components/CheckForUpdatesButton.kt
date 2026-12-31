/*
 * This file is part of Aether Launcher
 * Copyright (c) 2026   Aether Launcher Team
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 */

package com.neoapps.neolauncher.compose.components

import android.text.format.Formatter
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.neoapps.neolauncher.compose.icons.Phosphor
import com.neoapps.neolauncher.compose.icons.phosphor.ArrowsCounterClockwise
import com.neoapps.neolauncher.update.AetherUpdater

@Composable
fun CheckForUpdatesButton() {
    val context = LocalContext.current
    var showDialog by remember { mutableStateOf(false) }

    Surface(
        onClick = {
            showDialog = true
            AetherUpdater.check(context)
        },
        modifier = Modifier
            .padding(end = 4.dp)
            .sizeIn(minHeight = 36.dp),
        shape = RoundedCornerShape(50),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        shadowElevation = 0.dp,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(
                imageVector = Phosphor.ArrowsCounterClockwise,
                contentDescription = "Check for updates",
                modifier = Modifier.size(16.dp),
            )
            Text(
                text = "Update",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }

    if (showDialog) {
        AetherUpdateDialog(onDismiss = { showDialog = false })
    }
}

@Composable
private fun AetherUpdateDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val updateState = AetherUpdater.state

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                AetherUpdater.resumePendingInstall(context)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = "System Update",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (val state = updateState) {
                    is AetherUpdater.UpdateState.Idle,
                    is AetherUpdater.UpdateState.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            modifier = Modifier.padding(vertical = 8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(28.dp),
                                strokeWidth = 3.dp,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text("Checking for updates…", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "Contacting github.com/Millionandit",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    is AetherUpdater.UpdateState.UpToDate -> {
                        Text(
                            text = "You're up to date",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "Current version: ${state.currentVersion}\nLatest GitHub release: ${state.release.tagName}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ReleaseNotesBlock(notes = state.release.notes)
                        if (!state.release.apkUrl.isNullOrBlank()) {
                            OutlinedButton(
                                onClick = { AetherUpdater.download(context, state.release) },
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text("Reinstall ${state.release.tagName}")
                            }
                        }
                    }

                    is AetherUpdater.UpdateState.UpdateAvailable -> {
                        Text(
                            text = "New version available: ${state.release.tagName}",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        val sizeText = if (state.release.assetSize > 0) {
                            "  •  " + Formatter.formatShortFileSize(context, state.release.assetSize)
                        } else ""
                        Text(
                            text = "Current version: ${AetherUpdater.currentVersion}$sizeText",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        ReleaseNotesBlock(notes = state.release.notes)
                    }

                    is AetherUpdater.UpdateState.Downloading -> {
                        Text(
                            text = "Downloading ${state.release.tagName}…",
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (state.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { state.progress },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val done = Formatter.formatShortFileSize(context, state.downloadedBytes)
                            val total = Formatter.formatShortFileSize(context, state.totalBytes)
                            Text(
                                text = "${(state.progress * 100).toInt()}%  •  $done / $total",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = Formatter.formatShortFileSize(context, state.downloadedBytes) + " downloaded",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        Text(
                            text = "You can dismiss this dialog — the download will continue.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    is AetherUpdater.UpdateState.ReadyToInstall -> {
                        Text(
                            text = "Download complete",
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "${state.release.tagName} is ready to install. Tap Install to launch the Android package installer. If prompted, allow Aether Launcher to install unknown apps and return here.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }

                    is AetherUpdater.UpdateState.Error -> {
                        Text(
                            text = state.message,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = "Current version: ${AetherUpdater.currentVersion}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            when (val state = updateState) {
                is AetherUpdater.UpdateState.UpdateAvailable -> {
                    Button(onClick = { AetherUpdater.download(context, state.release) }) {
                        Text("Download")
                    }
                }

                is AetherUpdater.UpdateState.ReadyToInstall -> {
                    Button(onClick = { AetherUpdater.install(context, state.file) }) {
                        Text("Install")
                    }
                }

                is AetherUpdater.UpdateState.Error -> {
                    Button(onClick = { AetherUpdater.check(context, force = true) }) {
                        Text("Retry")
                    }
                }

                else -> {
                    TextButton(onClick = onDismiss) {
                        Text(if (updateState is AetherUpdater.UpdateState.Downloading) "Background" else "Close")
                    }
                }
            }
        },
        dismissButton = {
            when (updateState) {
                is AetherUpdater.UpdateState.UpdateAvailable,
                is AetherUpdater.UpdateState.ReadyToInstall,
                is AetherUpdater.UpdateState.Error,
                is AetherUpdater.UpdateState.UpToDate -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (updateState !is AetherUpdater.UpdateState.UpdateAvailable) {
                            TextButton(onClick = { AetherUpdater.check(context, force = true) }) {
                                Text("Check again")
                            }
                        }
                        TextButton(onClick = { AetherUpdater.openReleasePage(context) }) {
                            Text("GitHub")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("Close")
                        }
                    }
                }

                else -> {}
            }
        },
    )
}

private val markdownHeading = Regex("^\\s*#{1,6}\\s*")

private fun cleanReleaseNotes(notes: String): String = notes
    .lineSequence()
    .map { markdownHeading.replace(it, "") }
    .joinToString("\n")
    .trim()

@Composable
private fun ReleaseNotesBlock(notes: String) {
    val displayNotes = remember(notes) { cleanReleaseNotes(notes) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .heightIn(max = 240.dp)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
        ) {
            Text(
                text = "Release notes",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = displayNotes.ifBlank { "No release notes provided for this release." },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}
