package com.neoapps.neolauncher.sandbox

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.aether.virtualcore.SmartServiceManager
import com.aether.virtualcore.VirtualCore
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Keeps the :black sandbox daemon warm while Aether is in the foreground.
 * Initialising the virtual core binds the BlackBox service managers, which
 * starts (or reuses) the daemon process so the next sandbox launch skips the
 * cold-start cost.
 */
object SandboxWarm {
    private val deferredScheduled = AtomicBoolean(false)
    private const val TAG = "SandboxWarm"

    @JvmStatic
    fun warm(context: Context) {
        val app = context.applicationContext
        runCatching { VirtualCore.init(app) }
        if (SmartServiceManager.isMicroGEnabled(app)) {
            runCatching { SmartServiceManager.ensureMicroGProvisioned(app) }
        }
    }

    /**
     * Non-blocking cold-start warm-up for when "Keep Sandbox Warm" is OFF.
     * Waits until the first home screen frame has rendered plus [delayMs],
     * then performs Bcore / microG warm-up on Dispatchers.IO.
     */
    @JvmStatic
    fun scheduleDeferredWarm(context: Context, delayMs: Long = 400L) {
        if (!deferredScheduled.compareAndSet(false, true)) return
        val app = context.applicationContext
        val errorHandler = CoroutineExceptionHandler { _, t ->
            Log.w(TAG, "Deferred sandbox warm-up failed", t)
        }
        Handler(Looper.getMainLooper()).postDelayed({
            CoroutineScope(Dispatchers.IO + errorHandler).launch {
                runCatching { warm(app) }
            }
        }, delayMs)
    }
}
