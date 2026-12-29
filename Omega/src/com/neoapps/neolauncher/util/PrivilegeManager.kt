package com.neoapps.neolauncher.util

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Process
import android.util.Log
import com.rosan.dhizuku.api.Dhizuku
import com.rosan.dhizuku.api.DhizukuRequestPermissionListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import rikka.shizuku.Shizuku

/**
 * Aether Phase 2: unified Dhizuku/Shizuku privilege engine.
 * - No persistent background services.
 * - All privileged work is one-shot and caller-thread controlled.
 */
object PrivilegeManager {
    private const val TAG = "AetherPrivilege"

    enum class Backend { NONE, DHIZUKU, SHIZUKU }

    private val _statusText = MutableStateFlow("Checking...")
    val statusText: StateFlow<String> = _statusText

    private val shizukuPermissionListener = Shizuku.OnRequestPermissionResultListener { _, grantResult ->
        Log.i(TAG, "Shizuku permission result=$grantResult")
    }
    private val shizukuBinderReceived = Shizuku.OnBinderReceivedListener { refreshStatus() }
    private val shizukuBinderDead = Shizuku.OnBinderDeadListener { refreshStatus() }
    @Volatile private var shizukuListenersRegistered = false

    fun ensureShizukuListeners() {
        if (shizukuListenersRegistered) return
        try {
            Shizuku.addBinderReceivedListenerSticky(shizukuBinderReceived)
            Shizuku.addBinderDeadListener(shizukuBinderDead)
            Shizuku.addRequestPermissionResultListener(shizukuPermissionListener)
            shizukuListenersRegistered = true
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku listeners unavailable: ${t.message}")
        }
    }

    fun removeShizukuListeners() {
        if (!shizukuListenersRegistered) return
        try {
            Shizuku.removeBinderReceivedListener(shizukuBinderReceived)
            Shizuku.removeBinderDeadListener(shizukuBinderDead)
            Shizuku.removeRequestPermissionResultListener(shizukuPermissionListener)
        } catch (_: Throwable) {
        }
        shizukuListenersRegistered = false
    }

    fun refreshStatus(context: Context? = null): String {
        val s = buildStatus(context)
        _statusText.value = s
        return s
    }

    fun isDhizukuAvailable(context: Context): Boolean = try {
        Dhizuku.init(context)
        Dhizuku.isAvailable()
    } catch (t: Throwable) {
        Log.w(TAG, "Dhizuku availability check failed: ${t.message}")
        false
    }

    fun isDhizukuGranted(context: Context): Boolean = try {
        Dhizuku.init(context)
        Dhizuku.isPermissionGranted()
    } catch (_: Throwable) {
        false
    }

    fun isShizukuAvailable(): Boolean = try {
        Shizuku.pingBinder()
    } catch (_: Throwable) {
        false
    }

    fun isShizukuGranted(): Boolean = try {
        Shizuku.pingBinder() && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED
    } catch (_: Throwable) {
        false
    }

    @JvmStatic
    fun activeBackend(context: Context): Backend = when {
        isShizukuGranted() -> Backend.SHIZUKU
        isDhizukuGranted(context) -> Backend.DHIZUKU
        else -> Backend.NONE
    }

    fun buildStatus(context: Context? = null): String {
        val shizukuAvail = isShizukuAvailable()
        val shizukuGranted = isShizukuGranted()
        val dhizukuAvail = context?.let { isDhizukuAvailable(it) } ?: false
        val dhizukuGranted = context?.let { isDhizukuGranted(it) } ?: false
        val active = when {
            shizukuGranted -> "Shizuku (active)"
            dhizukuGranted -> "Dhizuku (active)"
            else -> "None (normal mode)"
        }
        return buildString {
            append("Active: ").append(active)
            append("\nShizuku: ")
            append(if (!shizukuAvail) "not running" else if (shizukuGranted) "ready (granted)" else "running, permission needed")
            append("\nDhizuku: ")
            append(if (context == null) "unknown" else if (!dhizukuAvail) "not available" else if (dhizukuGranted) "ready (granted)" else "installed, permission needed")
        }
    }

    fun requestShizukuPermission(onResult: (Boolean) -> Unit = {}) {
        try {
            if (!isShizukuAvailable()) {
                onResult(false); return
            }
            if (isShizukuGranted()) {
                onResult(true); return
            }
            Shizuku.addRequestPermissionResultListener(object : Shizuku.OnRequestPermissionResultListener {
                override fun onRequestPermissionResult(requestCode: Int, grantResult: Int) {
                    try { Shizuku.removeRequestPermissionResultListener(this) } catch (_: Throwable) {}
                    onResult(grantResult == PackageManager.PERMISSION_GRANTED)
                }
            })
            Shizuku.requestPermission(1001)
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku permission request failed: ${t.message}")
            onResult(false)
        }
    }

    fun requestDhizukuPermission(context: Context, onResult: (Boolean) -> Unit = {}) {
        try {
            Dhizuku.init(context)
            if (!Dhizuku.isAvailable()) {
                onResult(false); return
            }
            if (Dhizuku.isPermissionGranted()) {
                onResult(true); return
            }
            Dhizuku.requestPermission(object : DhizukuRequestPermissionListener() {
                override fun onRequestPermission(grantResult: Int) {
                    onResult(grantResult == PackageManager.PERMISSION_GRANTED)
                }
            })
        } catch (t: Throwable) {
            Log.w(TAG, "Dhizuku permission request failed: ${t.message}")
            onResult(false)
        }
    }

    /**
     * One-shot pre-launch boost. Call on a background thread.
     * Never throws; never starts persistent services.
     * @return number of candidate background apps targeted for cleanup.
     */
    @JvmStatic
    fun runPreLaunchBoost(context: Context, targetPackage: String?): Int {
        val backend = activeBackend(context)
        if (backend == Backend.NONE) return 0
        val start = System.currentTimeMillis()
        return try {
            val whitelist = buildWhitelist(context, targetPackage)
            val candidates = getBackgroundCandidates(context, whitelist)
            if (candidates.isEmpty()) return 0
            when (backend) {
                Backend.SHIZUKU -> boostWithShizuku(candidates)
                Backend.DHIZUKU -> boostWithDhizuku(context, candidates)
                Backend.NONE -> {}
            }
            Log.i(TAG, "Boost ($backend) processed ${candidates.size} apps in ${System.currentTimeMillis() - start}ms")
            candidates.size
        } catch (t: Throwable) {
            Log.w(TAG, "Boost failed: ${t.message}")
            0
        }
    }

    private fun buildWhitelist(context: Context, targetPackage: String?): Set<String> {
        val wl = hashSetOf(
            context.packageName,
            "com.aether.launcher",
            "com.aether.launcher.alpha",
            "moe.shizuku.privileged.api",
            "com.rosan.dhizuku"
        )
        if (!targetPackage.isNullOrBlank()) wl += targetPackage
        // keep enabled accessibility services
        try {
            val enabled = android.provider.Settings.Secure.getString(
                context.contentResolver, android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: ""
            enabled.split(':').forEach { comp ->
                val pkg = comp.substringBefore('/')
                if (pkg.isNotBlank()) wl += pkg
            }
        } catch (_: Throwable) {}
        // keep keyboard/ime
        try {
            val ime = android.provider.Settings.Secure.getString(context.contentResolver, android.provider.Settings.Secure.DEFAULT_INPUT_METHOD)
            val pkg = ime?.substringBefore('/')
            if (!pkg.isNullOrBlank()) wl += pkg
        } catch (_: Throwable) {}
        // keep active music player best-effort (don't kill audio session owner heuristically) - skip nothing extra, whitelist is conservative
        try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            if (am?.isMusicActive == true) {
                // conservative: we cannot identify package reliably without QUERY usage stats; rely on system/foreground checks below
            }
        } catch (_: Throwable) {}
        return wl
    }

    private fun isSystemPackage(context: Context, pkg: String): Boolean {
        return try {
            val ai = context.packageManager.getApplicationInfo(pkg, 0)
            (ai.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM) != 0 ||
                    (ai.flags and android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
        } catch (_: Throwable) {
            true
        }
    }

    private fun getBackgroundCandidates(context: Context, whitelist: Set<String>): List<String> {
        val pm = context.packageManager
        val packages = try {
            pm.getInstalledApplications(PackageManager.GET_META_DATA).map { it.packageName }
        } catch (_: Throwable) {
            emptyList()
        }
        val selfUid = Process.myUid()
        return packages.asSequence()
            .filter { it.isNotBlank() }
            .filter { it !in whitelist }
            .filter { !isSystemPackage(context, it) }
            .filter { pkg ->
                try { pm.getApplicationInfo(pkg, 0).uid != selfUid } catch (_: Throwable) { false }
            }
            .take(60) // bound work for snappiness
            .toList()
    }

    private fun shizukuNewProcess(cmd: Array<String>): Any? {
        return try {
            val m = Shizuku::class.java.getDeclaredMethod(
                "newProcess",
                Array<String>::class.java,
                Array<String>::class.java,
                String::class.java
            )
            m.isAccessible = true
            m.invoke(null, cmd, null, null)
        } catch (t: Throwable) {
            Log.w(TAG, "Shizuku newProcess unavailable: ${t.message}")
            null
        }
    }

    private fun waitForProcess(proc: Any?) {
        if (proc == null) return
        try {
            proc.javaClass.getMethod("waitFor").invoke(proc)
        } catch (_: Throwable) {
        } finally {
            try { proc.javaClass.getMethod("destroy").invoke(proc) } catch (_: Throwable) {}
        }
    }

    private fun boostWithShizuku(packages: List<String>) {
        for (pkg in packages) {
            try {
                val p = shizukuNewProcess(arrayOf("sh", "-c", "am force-stop $pkg"))
                waitForProcess(p)
            } catch (t: Throwable) {
                Log.w(TAG, "Shizuku force-stop failed for $pkg: ${t.message}")
            }
        }
    }

    private fun boostWithDhizuku(context: Context, packages: List<String>) {
        // Prefer Dhizuku remote process (runs with device owner identity) for real effect.
        var usedProcess = false
        try {
            Dhizuku.init(context)
            if (Dhizuku.isPermissionGranted()) {
                for (pkg in packages) {
                    try {
                        val p = Dhizuku.newProcess(arrayOf("sh", "-c", "am force-stop $pkg"), null, null)
                        try { p.waitFor() } finally { try { p.destroy() } catch (_: Throwable) {} }
                        usedProcess = true
                    } catch (t: Throwable) {
                        Log.w(TAG, "Dhizuku force-stop failed for $pkg: ${t.message}")
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Dhizuku process boost unavailable: ${t.message}")
        }

        // Best-effort DPM suspend/unsuspend nudge when process path not usable.
        if (!usedProcess) {
            try {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager ?: return
                val admin = resolveDeviceAdminComponent(context) ?: return
                for (pkg in packages) {
                    try {
                        val suspended = dpm.setPackagesSuspended(admin, arrayOf(pkg), true)
                        if (suspended != null && suspended.isEmpty()) {
                            dpm.setPackagesSuspended(admin, arrayOf(pkg), false)
                        }
                    } catch (_: Throwable) { }
                }
            } catch (_: Throwable) { }
        }
    }

    private fun resolveDeviceAdminComponent(context: Context): ComponentName? {
        return try {
            val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            val admins = dpm?.activeAdmins
            admins?.firstOrNull() ?: admins?.firstOrNull { it.packageName == "com.rosan.dhizuku" }
        } catch (_: Throwable) {
            null
        }
    }
}
