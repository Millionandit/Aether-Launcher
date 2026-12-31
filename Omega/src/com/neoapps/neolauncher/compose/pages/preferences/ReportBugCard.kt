package com.neoapps.neolauncher.compose.pages.preferences

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.android.launcher3.BuildConfig
import com.aether.virtualcore.SmartServiceManager
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

private const val CATEGORY_BUG = "Bug Report"
private const val CATEGORY_FEATURE = "Feature Suggestion"
private const val MAX_REPORT_LENGTH = 1000
private const val MAX_CONTACT_LENGTH = 200
private const val COOLDOWN_MS = 30_000L
private const val PREFS_NAME = "aether_bug_report_prefs"
private const val KEY_LAST_SEND_MS = "last_successful_send_ms"
private const val DISCORD_INVITE_URL = "https://discord.gg/4rQG6U254V"

private const val WEBHOOK_HOST = "https://discord.com"
private const val WEBHOOK_ID = "1587935380206788692"
private const val WEBHOOK_TOKEN =
    "_wutnSdOEWSkfd_I0An6CvG_3c37RXJrPpBj4LE9ETWtCDppOPoaFOmgUjma7R9Z1Qtl"

private val DISCORD_WEBHOOK_URL: String
    get() = buildString {
        append(WEBHOOK_HOST)
        append("/api/webhooks/")
        append(WEBHOOK_ID)
        append('/')
        append(WEBHOOK_TOKEN)
    }

private sealed class ReportSendResult {
    data object Success : ReportSendResult()
    data class Failure(val friendlyMessage: String) : ReportSendResult()
}

private fun remainingCooldownSeconds(context: Context): Int {
    val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    val last = prefs.getLong(KEY_LAST_SEND_MS, 0L)
    val remainingMs = COOLDOWN_MS - (System.currentTimeMillis() - last)
    return if (remainingMs > 0L) ((remainingMs + 999L) / 1000L).toInt() else 0
}

private fun sendReportToDiscord(
    context: Context,
    category: String,
    userMessage: String,
    contact: String,
): ReportSendResult {
    val appVersion = "v${BuildConfig.VERSION_NAME}"
    val device = "${Build.MANUFACTURER.orEmpty()} ${Build.MODEL.orEmpty()}".trim()
        .ifBlank { "Unknown" }
        .take(256)
    val androidInfo = "${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})"
    val microGStatus = runCatching { SmartServiceManager.getStatusText(context) }
        .getOrDefault("Unknown")
        .take(256)
    val nativeGms = runCatching { SmartServiceManager.hasNativeGoogleServices(context) }
        .getOrDefault(false)

    val isBug = category == CATEGORY_BUG
    val fields = JSONArray()
        .put(JSONObject().put("name", "Category").put("value", category).put("inline", true))
        .put(
            JSONObject()
                .put("name", "Contact")
                .put("value", contact.ifBlank { "Not provided" }.take(256))
                .put("inline", true)
        )
        .put(JSONObject().put("name", "App").put("value", appVersion).put("inline", true))
        .put(JSONObject().put("name", "Device").put("value", device).put("inline", true))
        .put(JSONObject().put("name", "Android").put("value", androidInfo).put("inline", true))
        .put(JSONObject().put("name", "microG").put("value", microGStatus).put("inline", true))
        .put(JSONObject().put("name", "NativeGMS").put("value", nativeGms.toString()).put("inline", true))

    val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())

    val embed = JSONObject()
        .put("title", if (isBug) "🐞 Bug Report" else "✨ Feature Suggestion")
        .put("description", userMessage.take(3900))
        .put("color", if (isBug) 0xED4245 else 0x5865F2)
        .put("fields", fields)
        .put("timestamp", timestamp)
        .put("footer", JSONObject().put("text", "Aether Launcher Feedback • $appVersion"))

    val payload = JSONObject()
        .put("username", "Aether Launcher Feedback")
        .put("content", "${if (isBug) "🐞" else "✨"} **$category** (Aether Launcher $appVersion)")
        .put("category", category)
        .put("message", userMessage)
        .put("contact", contact)
        .put(
            "diagnostics",
            JSONObject()
                .put("App", appVersion)
                .put("Device", device)
                .put("Android", androidInfo)
                .put("microG", microGStatus)
                .put("NativeGMS", nativeGms)
        )
        .put("embeds", JSONArray().put(embed))
        // Never allow user text to trigger @everyone / @here / user pings on Discord.
        .put("allowed_mentions", JSONObject().put("parse", JSONArray()))

    var connection: HttpURLConnection? = null
    return try {
        val url = URL(DISCORD_WEBHOOK_URL)
        connection = (url.openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doInput = true
            doOutput = true
            connectTimeout = 15_000
            readTimeout = 15_000
            instanceFollowRedirects = true
            setRequestProperty("Content-Type", "application/json; charset=utf-8")
            setRequestProperty("Accept", "application/json")
            setRequestProperty(
                "User-Agent",
                "AetherLauncher/${BuildConfig.VERSION_NAME} (Android)"
            )
        }
        val bodyBytes = payload.toString().toByteArray(Charsets.UTF_8)
        connection.setFixedLengthStreamingMode(bodyBytes.size)
        connection.outputStream.use { out ->
            out.write(bodyBytes)
            out.flush()
        }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        runCatching { stream?.use { it.readBytes() } }

        when {
            code in 200..299 -> {
                context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putLong(KEY_LAST_SEND_MS, System.currentTimeMillis())
                    .apply()
                ReportSendResult.Success
            }
            code == 429 -> ReportSendResult.Failure(
                "Too many reports right now. Please wait a moment and try again, or message us on Discord."
            )
            else -> ReportSendResult.Failure(
                "Couldn't send your report (server error $code). Please try again or use Join Discord."
            )
        }
    } catch (e: Exception) {
        ReportSendResult.Failure(
            "You're offline or the connection timed out. Please check your internet connection and try again."
        )
    } finally {
        connection?.disconnect()
    }
}

private fun openDiscordInvite(context: Context) {
    runCatching {
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(DISCORD_INVITE_URL)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }.onFailure {
        Toast.makeText(
            context,
            "Couldn't open browser. Join us at $DISCORD_INVITE_URL",
            Toast.LENGTH_LONG,
        ).show()
    }
}

@Composable
fun ReportBugCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var category by remember { mutableStateOf(CATEGORY_BUG) }
    var message by remember { mutableStateOf("") }
    var contact by remember { mutableStateOf("") }
    var isSending by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    var isErrorStatus by remember { mutableStateOf(false) }
    var cooldownSeconds by remember { mutableStateOf(remainingCooldownSeconds(context)) }

    LaunchedEffect(Unit) {
        while (true) {
            cooldownSeconds = remainingCooldownSeconds(context)
            delay(1000L)
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Report Bug or Suggest a Feature",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                "Found a bug or have an idea for Aether Launcher? Send it straight to our Discord team.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = category == CATEGORY_BUG,
                    onClick = { category = CATEGORY_BUG },
                    label = { Text("Bug Report", maxLines = 1) },
                )
                FilterChip(
                    selected = category == CATEGORY_FEATURE,
                    onClick = { category = CATEGORY_FEATURE },
                    label = { Text("Feature Suggestion", maxLines = 1) },
                )
            }

            OutlinedTextField(
                value = message,
                onValueChange = { newValue ->
                    message = if (newValue.length <= MAX_REPORT_LENGTH) {
                        newValue
                    } else {
                        newValue.take(MAX_REPORT_LENGTH)
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                label = {
                    Text(
                        if (category == CATEGORY_BUG) {
                            "Describe the bug you found…"
                        } else {
                            "Describe your feature idea…"
                        }
                    )
                },
                supportingText = {
                    Text(
                        "${message.length}/$MAX_REPORT_LENGTH",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                minLines = 3,
                maxLines = 4,
            )

            OutlinedTextField(
                value = contact,
                onValueChange = { newValue ->
                    contact = newValue.take(MAX_CONTACT_LENGTH)
                },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Discord / Contact (optional)") },
                singleLine = true,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = {
                        if (isSending) return@Button
                        val cooldown = remainingCooldownSeconds(context)
                        if (cooldown > 0) {
                            cooldownSeconds = cooldown
                            statusText = "Please wait ${cooldown}s before sending another report."
                            isErrorStatus = true
                            return@Button
                        }
                        val trimmedMessage = message.trim().take(MAX_REPORT_LENGTH)
                        if (trimmedMessage.isEmpty()) {
                            statusText = "Please enter a message before sending."
                            isErrorStatus = true
                            return@Button
                        }
                        isSending = true
                        statusText = ""
                        scope.launch {
                            val result = withContext(Dispatchers.IO) {
                                sendReportToDiscord(
                                    context = context.applicationContext,
                                    category = category,
                                    userMessage = trimmedMessage,
                                    contact = contact.trim().take(MAX_CONTACT_LENGTH),
                                )
                            }
                            isSending = false
                            when (result) {
                                is ReportSendResult.Success -> {
                                    message = ""
                                    statusText = "Sent! Thanks for helping improve Aether Launcher."
                                    isErrorStatus = false
                                    cooldownSeconds = remainingCooldownSeconds(context)
                                }
                                is ReportSendResult.Failure -> {
                                    statusText = result.friendlyMessage
                                    isErrorStatus = true
                                    cooldownSeconds = remainingCooldownSeconds(context)
                                }
                            }
                        }
                    },
                    enabled = !isSending && cooldownSeconds <= 0 && message.isNotBlank(),
                ) {
                    if (isSending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(18.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                    Text(
                        text = when {
                            isSending -> "  Sending…"
                            cooldownSeconds > 0 -> "  Send Report (${cooldownSeconds}s)"
                            else -> "  Send Report"
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }

                OutlinedButton(onClick = { openDiscordInvite(context) }) {
                    Text("Join Discord", maxLines = 1)
                }
            }

            if (statusText.isNotBlank()) {
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (isErrorStatus) {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    fontWeight = if (isErrorStatus) FontWeight.Normal else FontWeight.Medium,
                )
            }
        }
    }
}
