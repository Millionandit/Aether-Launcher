package com.neoapps.neolauncher.util

import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/** Shared community links for Aether Launcher. */
object AetherLinks {
    const val GITHUB_REPO_URL = "https://github.com/" + "Millionandit/Aether-Launcher"
    const val DISCORD_INVITE_URL = "https://discord.gg/4rQG6U254V"

    fun openUrl(context: Context, url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }
}
