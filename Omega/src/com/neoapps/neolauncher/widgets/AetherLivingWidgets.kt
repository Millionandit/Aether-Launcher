/*
 * This file is part of Aether Launcher
 * Copyright (c) 2026   Aether Launcher Team
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as
 * published by the Free Software Foundation, either version 3 of the
 * License, or (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.neoapps.neolauncher.widgets

import android.app.ActivityManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.StatFs
import android.provider.AlarmClock
import android.provider.Settings
import android.util.Log
import android.widget.RemoteViews
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** Shared state and refresh entry point for the two built-in Aether living widgets. */
object AetherLivingWidgets {

    val HERO_COMPONENT = ComponentName(
        BuildConfig.APPLICATION_ID,
        AetherHeroWidgetProvider::class.java.name
    )
    val PULSE_COMPONENT = ComponentName(
        BuildConfig.APPLICATION_ID,
        AetherPulseWidgetProvider::class.java.name
    )

    /** Registers a process-level receiver for fast clock/battery/storage refreshes. */
    fun registerLiveUpdates(context: Context) {
        val appContext = context.applicationContext
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                runCatching { refresh(ctx) }
            }
        }
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_TICK)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(Intent.ACTION_LOCALE_CHANGED)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_DEVICE_STORAGE_LOW)
            addAction(Intent.ACTION_MEDIA_MOUNTED)
        }
        runCatching { appContext.registerReceiver(receiver, filter) }
    }

    fun refresh(context: Context) {
        val manager = AppWidgetManager.getInstance(context) ?: return
        val heroIds = runCatching { manager.getAppWidgetIds(HERO_COMPONENT) }
            .getOrNull() ?: IntArray(0)
        if (heroIds.isNotEmpty()) {
            AetherHeroWidgetProvider.updateAll(context, manager, heroIds)
        }
        val pulseIds = runCatching { manager.getAppWidgetIds(PULSE_COMPONENT) }
            .getOrNull() ?: IntArray(0)
        if (pulseIds.isNotEmpty()) {
            AetherPulseWidgetProvider.updateAll(context, manager, pulseIds)
        }
    }

    internal fun readBattery(context: Context): Pair<Int, Boolean> {
        val sticky = runCatching {
            context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        val level = sticky?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = sticky?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
        val percent = if (level >= 0 && scale > 0) (level * 100 / scale) else -1
        val plugged = sticky?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        return percent to (plugged != 0)
    }

    internal fun readMemoryBytes(): Pair<Long, Long> {
        var totalKb = 0L
        var availableKb = 0L
        runCatching {
            File("/proc/meminfo").forEachLine { line ->
                when {
                    line.startsWith("MemTotal:") -> totalKb = parseMeminfoKb(line)
                    line.startsWith("MemAvailable:") -> availableKb = parseMeminfoKb(line)
                }
            }
        }
        if (totalKb > 0L && availableKb > 0L) {
            return availableKb * 1024L to totalKb * 1024L
        }
        return 0L to 0L
    }

    private fun parseMeminfoKb(line: String): Long {
        val parts = line.split(Regex("\\s+"))
        return parts.getOrNull(1)?.toLongOrNull() ?: 0L
    }

    internal fun fallbackAvailMem(context: Context): Long {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val info = ActivityManager.MemoryInfo()
        return runCatching {
            am?.getMemoryInfo(info)
            info.availMem
        }.getOrDefault(0L)
    }

    internal fun formatSize(bytes: Long): String {
        if (bytes <= 0L) return "--"
        val gb = bytes / (1024.0 * 1024.0 * 1024.0)
        return if (gb >= 1.0) {
            String.format(Locale.getDefault(), "%.1f GB", gb)
        } else {
            String.format(Locale.getDefault(), "%.0f MB", bytes / (1024.0 * 1024.0))
        }
    }

    internal fun formatGb(bytes: Long): String {
        if (bytes <= 0L) return "-- GB"
        return String.format(Locale.getDefault(), "%.1f GB", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    internal fun usagePercent(used: Long, total: Long): Int {
        if (total <= 0L) return 0
        return ((used * 100L) / total).toInt().coerceIn(0, 100)
    }
}

/** 4x2 monochrome frosted hero clock, date and live battery pill. Tapping opens Clock. */
class AetherHeroWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateAll(context, appWidgetManager, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) return
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = runCatching {
            manager.getAppWidgetIds(AetherLivingWidgets.HERO_COMPONENT)
        }.getOrNull() ?: IntArray(0)
        if (ids.isNotEmpty()) updateAll(context, manager, ids)
    }

    companion object {
        fun updateAll(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray
        ) {
            if (ids.isEmpty()) return
            try {
                val views = RemoteViews(context.packageName, R.layout.widget_aether_hero)
                val now = Calendar.getInstance()
                val clockText = SimpleDateFormat("HH:mm", Locale.getDefault()).format(now.time)
                val dateText = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(now.time)
                val (percent, charging) = AetherLivingWidgets.readBattery(context)
                val batteryText = if (percent in 0..100) {
                    "$percent%  •  ${if (charging) "Charging" else "On battery"}"
                } else {
                    "Battery"
                }
                views.setTextViewText(R.id.widget_hero_clock, clockText)
                views.setTextViewText(R.id.widget_hero_date, dateText)
                views.setTextViewText(R.id.widget_hero_battery, batteryText)
                views.setOnClickPendingIntent(R.id.widget_hero_root, clockIntent(context))
                for (id in ids) {
                    runCatching { manager.updateAppWidget(id, views) }
                }
            } catch (t: Throwable) {
                Log.w("AetherLivingWidgets", "Hero widget update failed", t)
            }
        }

        private fun clockIntent(context: Context): PendingIntent {
            val pm = context.packageManager
            val candidates = listOf(
                Intent(AlarmClock.ACTION_SHOW_ALARMS),
                Intent(Intent.ACTION_MAIN).addCategory("android.intent.category.APP_CLOCK"),
                Intent(AlarmClock.ACTION_SET_ALARM),
                Intent(Settings.ACTION_DATE_SETTINGS)
            )
            val resolved = candidates.firstOrNull { candidate ->
                candidate.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching {
                    pm.resolveActivity(candidate, PackageManager.MATCH_DEFAULT_ONLY) != null
                }.getOrDefault(false)
            } ?: Intent(Settings.ACTION_DATE_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            return PendingIntent.getActivity(
                context,
                4101,
                resolved,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}

/** 4x1 frosted utility card with live RAM and storage visual gauges. */
class AetherPulseWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        updateAll(context, appWidgetManager, appWidgetIds)
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == AppWidgetManager.ACTION_APPWIDGET_UPDATE) return
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = runCatching {
            manager.getAppWidgetIds(AetherLivingWidgets.PULSE_COMPONENT)
        }.getOrNull() ?: IntArray(0)
        if (ids.isNotEmpty()) updateAll(context, manager, ids)
    }

    companion object {
        fun updateAll(
            context: Context,
            manager: AppWidgetManager,
            ids: IntArray
        ) {
            if (ids.isEmpty()) return
            try {
                val views = RemoteViews(context.packageName, R.layout.widget_aether_pulse)

                val (memAvail, memTotal) = AetherLivingWidgets.readMemoryBytes()
                val avail = if (memAvail > 0L) memAvail else AetherLivingWidgets.fallbackAvailMem(context)
                val total = if (memTotal > 0L) memTotal else avail
                val used = (total - avail).coerceAtLeast(0L)
                val ramPercent = AetherLivingWidgets.usagePercent(used, total)
                views.setTextViewText(
                    R.id.widget_pulse_ram,
                    "RAM  ${AetherLivingWidgets.formatGb(used)} / ${AetherLivingWidgets.formatGb(total)}"
                )
                views.setTextViewText(
                    R.id.widget_pulse_ram_detail,
                    "$ramPercent% used  •  ${AetherLivingWidgets.formatSize(avail)} free"
                )
                views.setProgressBar(R.id.widget_pulse_ram_bar, 100, ramPercent, false)

                val storage = runCatching {
                    val stat = StatFs(context.filesDir.path)
                    val free = stat.availableBytes.coerceAtLeast(0L)
                    val all = stat.totalBytes.coerceAtLeast(free)
                    val storageUsed = (all - free).coerceAtLeast(0L)
                    val percent = AetherLivingWidgets.usagePercent(storageUsed, all)
                    Triple("Storage  ${AetherLivingWidgets.formatGb(free)} free", "$percent% used", percent)
                }.getOrDefault(Triple("Storage  -- GB free", "--% used", 0))
                views.setTextViewText(R.id.widget_pulse_storage, storage.first)
                views.setTextViewText(R.id.widget_pulse_storage_detail, storage.second)
                views.setProgressBar(R.id.widget_pulse_storage_bar, 100, storage.third, false)

                for (id in ids) {
                    runCatching { manager.updateAppWidget(id, views) }
                }
            } catch (t: Throwable) {
                Log.w("AetherLivingWidgets", "Pulse widget update failed", t)
            }
        }
    }
}
