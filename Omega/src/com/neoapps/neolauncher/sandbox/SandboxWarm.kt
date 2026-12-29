package com.neoapps.neolauncher.sandbox

import android.content.Context
import com.aether.virtualcore.VirtualCore

/**
 * Keeps the :black sandbox daemon warm while Aether is in the foreground.
 * Initialising the virtual core binds the BlackBox service managers, which
 * starts (or reuses) the daemon process so the next sandbox launch skips the
 * cold-start cost.
 */
object SandboxWarm {
    @JvmStatic
    fun warm(context: Context) {
        runCatching { VirtualCore.init(context.applicationContext) }
    }
}
