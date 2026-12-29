package com.neoapps.neolauncher.compose.pages.preferences

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.neoapps.neolauncher.compose.components.ViewWithActionBar

@Composable
fun AetherStorePage() {
    val context = LocalContext.current
    val glass = Color(0xFF0D0D0D).copy(alpha = 0.25f)

    ViewWithActionBar(title = context.getString(R.string.aether_store_title)) { paddingValues ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = glass), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Aether Store", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                        Text(
                            "Get apps safely using Aurora Store, then import the downloaded file into Aether Sandbox.",
                            style = MaterialTheme.typography.bodyMedium
                        )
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
                        }) {
                            Text("Open Aurora Store")
                        }
                        OutlinedButton(onClick = {
                            val i = Intent(Intent.ACTION_VIEW, Uri.parse("https://gitlab.com/AuroraOSS/AuroraStore/-/releases"))
                            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(i)
                        }) {
                            Text("Get Aurora Store (if not installed)")
                        }
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = glass), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("How to add a game to Sandbox", style = MaterialTheme.typography.titleMedium)
                        Text("1. Open Aurora Store and download the game you want.")
                        Text("2. When the download finishes, share or open the file with Aether Launcher / Aether Sandbox.")
                        Text("3. Supported files: .apk, .apks, and .xapk.")
                        Text("4. After import, the game appears in Sandbox Manager and the App Drawer.")
                        Text("5. Tap the game to install/launch it in the sandbox.")
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = glass), shape = RoundedCornerShape(20.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("If something goes wrong", style = MaterialTheme.typography.titleMedium)
                        Text("• If import fails, the file may be corrupted or incomplete. Download it again.")
                        Text("• If install fails, the app may not support this device (ABI/Android version).")
                        Text("• If a Google sign-in game fails, turn on microG in Sandbox Manager and sign in.")
                        Text("• Aether will show a plain-English error message when a problem is detected.")
                    }
                }
            }

            item { Spacer(Modifier.height(24.dp)) }
        }
    }
}
