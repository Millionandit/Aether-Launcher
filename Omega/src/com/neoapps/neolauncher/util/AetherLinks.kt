package com.neoapps.neolauncher.util

import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import androidx.core.net.toUri

/** Shared community links and gentle one-time GitHub star prompt tracking. */
object AetherLinks {
    const val GITHUB_REPO_URL = "https://github.com/" + "Millionandit/Aether-Launcher"
    const val DISCORD_INVITE_URL = "https://discord.gg/4rQG6U254V"

    private const val PREFS_NAME = "aether_star_prompt_prefs"
    private const val KEY_SHOWN = "has_shown_star_prompt"
    private const val KEY_ENGAGEMENTS = "sandbox_engagement_count"
    private const val ENGAGEMENT_THRESHOLD = 3

    const val DIALOG_TITLE = "Enjoying Aether Launcher?"
    const val DIALOG_MESSAGE =
        "If Aether Launcher makes your day easier, a star on GitHub helps more people discover this open-source project."
    const val DIALOG_POSITIVE = "\u2B50 Star on GitHub"
    const val DIALOG_NEGATIVE = "Maybe Later"

    fun openUrl(context: Context, url: String) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, url.toUri()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    /** Counts Sandbox Manager visits and sandboxed app launches toward the one-time star prompt. */
    fun recordSandboxEngagement(context: Context) {
        val app = context.applicationContext
        val prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_SHOWN, false)) return
        val count = prefs.getInt(KEY_ENGAGEMENTS, 0)
        if (count < ENGAGEMENT_THRESHOLD) {
            prefs.edit().putInt(KEY_ENGAGEMENTS, count + 1).apply()
        }
    }

    fun shouldShowStarPrompt(context: Context): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return !prefs.getBoolean(KEY_SHOWN, false)
            && prefs.getInt(KEY_ENGAGEMENTS, 0) >= ENGAGEMENT_THRESHOLD
    }

    fun markStarPromptShown(context: Context) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_SHOWN, true)
            .apply()
    }

    /** Framework dialog variant for non-Compose hosts such as NeoLauncher. */
    fun showFrameworkStarPrompt(context: Context): Boolean {
        if (!shouldShowStarPrompt(context)) return false
        markStarPromptShown(context)
        runCatching {
            AlertDialog.Builder(context)
                .setTitle(DIALOG_TITLE)
                .setMessage(DIALOG_MESSAGE)
                .setPositiveButton(DIALOG_POSITIVE) { _, _ ->
                    openUrl(context, GITHUB_REPO_URL)
                }
                .setNegativeButton(DIALOG_NEGATIVE, null)
                .show()
        }
        return true
    }
}
