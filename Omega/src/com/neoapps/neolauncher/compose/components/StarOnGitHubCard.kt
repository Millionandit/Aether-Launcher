package com.neoapps.neolauncher.compose.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.neoapps.neolauncher.util.AetherLinks

/** Sleek Material 3 support card used on first-install setup and About. */
@Composable
fun StarOnGitHubCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "Support Open Source \u2014 Star on GitHub \u2B50",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            Text(
                text = "Aether Launcher is free and open source. A quick star helps others find it and keeps development going.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = { AetherLinks.openUrl(context, AetherLinks.GITHUB_REPO_URL) },
                ) {
                    Text("\u2B50 Star on GitHub")
                }
            }
        }
    }
}

@Composable
fun JoinDiscordButton(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    OutlinedButton(
        modifier = modifier,
        onClick = { AetherLinks.openUrl(context, AetherLinks.DISCORD_INVITE_URL) },
    ) {
        Text("Join Discord")
    }
}

/** Gentle, non-intrusive one-time prompt shown after repeated sandbox engagement. */
@Composable
fun StarOnGitHubDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(AetherLinks.DIALOG_TITLE) },
        text = { Text(AetherLinks.DIALOG_MESSAGE) },
        confirmButton = {
            TextButton(
                onClick = {
                    AetherLinks.openUrl(context, AetherLinks.GITHUB_REPO_URL)
                    onDismiss()
                }
            ) {
                Text(AetherLinks.DIALOG_POSITIVE)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(AetherLinks.DIALOG_NEGATIVE)
            }
        },
    )
}
