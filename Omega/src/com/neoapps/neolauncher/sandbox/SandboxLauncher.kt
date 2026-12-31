package com.neoapps.neolauncher.sandbox

import android.content.Context
import android.content.Intent
import com.aether.virtualcore.BlackBoxCore
import com.aether.virtualcore.VirtualAppLaunchActivity
import com.aether.virtualcore.VirtualCore
import com.neoapps.neolauncher.util.AetherLinks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object SandboxLauncher {
    fun isSandboxLaunch(intent: Intent?): Boolean {
        if (intent == null) return false
        return VirtualCore.ACTION_LAUNCH_VIRTUAL == intent.action
            || intent.getBooleanExtra("aether_virtual", false)
    }

    /**
     * Starts the sandbox trampoline without any synchronous BlackBox binder calls on the caller thread.
     * The trampoline renders loading UI immediately and performs launch IPC on a background executor.
     */
    suspend fun start(context: Context, intent: Intent): Boolean = withContext(Dispatchers.Main) {
        val app = context.applicationContext
        val pkg = intent.getStringExtra(VirtualCore.EXTRA_PACKAGE).orEmpty()
        if (pkg.isBlank()) return@withContext false

        val launch = Intent(app, VirtualAppLaunchActivity::class.java).apply {
            action = VirtualCore.ACTION_LAUNCH_VIRTUAL
            putExtra(VirtualCore.EXTRA_PACKAGE, pkg)
            putExtra(VirtualAppLaunchActivity.EXTRA_USER_ID, intent.getIntExtra("virtual_user_id", BlackBoxCore.USER_ID))
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
        runCatching {
            context.startActivity(launch)
            AetherLinks.recordSandboxEngagement(app)
            true
        }.getOrElse { false }
    }
}
