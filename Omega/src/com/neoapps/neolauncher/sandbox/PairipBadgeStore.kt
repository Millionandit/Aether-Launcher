package com.neoapps.neolauncher.sandbox

import android.content.Context

enum class PairipStatus {
    NONE,
    PATCHED,
    PROTECTED,
}

/** Lightweight UI state for the Pairip badge shown in Sandbox Manager. */
object PairipBadgeStore {
    private const val PREFS = "aether_pairip_status"
    private const val KEY_PREFIX = "status_"

    fun set(context: Context, packageName: String, status: PairipStatus) {
        if (packageName.isBlank()) return
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_PREFIX + packageName, status.name)
            .apply()
    }

    fun get(context: Context, packageName: String): PairipStatus {
        val raw = context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_PREFIX + packageName, PairipStatus.NONE.name)
            ?: PairipStatus.NONE.name
        return runCatching { PairipStatus.valueOf(raw) }.getOrDefault(PairipStatus.NONE)
    }

    fun clear(context: Context, packageName: String) {
        if (packageName.isBlank()) return
        context.applicationContext
            .getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit()
            .remove(KEY_PREFIX + packageName)
            .apply()
    }
}
