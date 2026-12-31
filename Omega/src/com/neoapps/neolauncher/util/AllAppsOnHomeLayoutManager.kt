package com.neoapps.neolauncher.util

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Process
import com.aether.virtualcore.VirtualAppLaunchActivity
import com.aether.virtualcore.VirtualCore
import com.android.launcher3.LauncherAppState
import com.android.launcher3.LauncherSettings
import com.android.launcher3.LauncherState
import com.android.launcher3.model.data.AppInfo
import com.android.launcher3.model.data.WorkspaceItemInfo
import com.neoapps.neolauncher.NeoLauncher
import com.neoapps.neolauncher.preferences.HOME_LAYOUT_ALL_APPS_ON_HOME
import com.neoapps.neolauncher.preferences.HOME_LAYOUT_CLASSIC
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Applies the "All Apps on Home" layout: every app (host and sandboxed) is placed directly on
 * the home screen workspace, and the swipe-up app drawer is turned off entirely.
 */
object AllAppsOnHomeLayoutManager {
    suspend fun apply(context: Context): Boolean = withContext(Dispatchers.Main) {
        val launcher = runCatching { NeoLauncher.getLauncher(context) }.getOrNull()
            ?: return@withContext false
        val modelWriter = runCatching { launcher.modelWriter }.getOrNull()
            ?: return@withContext false
        val dp = launcher.deviceProfile
        val cols = dp.inv.numColumns.coerceAtLeast(4)
        val rows = dp.inv.numRows.coerceAtLeast(4)

        // --- 1. Collect host apps -------------------------------------------------
        val hostApps = ArrayList<AppInfo>()
        runCatching {
            launcher.allApps.orEmpty().forEach { app ->
                if (app.intent != null && app.title?.toString()?.isNotBlank() == true) {
                    hostApps.add(app)
                }
            }
        }
        // When the drawer is already disabled the model may not expose all-apps entries;
        // rebuild the host list straight from LauncherApps so nothing is lost.
        if (hostApps.isEmpty()) {
            runCatching {
                val launcherApps = context.getSystemService(LauncherApps::class.java)
                val activities = launcherApps?.getActivityList(null, Process.myUserHandle())
                activities?.forEach { info ->
                    val launchIntent = Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_LAUNCHER)
                        .setComponent(ComponentName(info.applicationInfo.packageName, info.name))
                        .setFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    hostApps.add(AppInfo().apply {
                        componentName = ComponentName(info.applicationInfo.packageName, info.name)
                        title = info.applicationInfo.loadLabel(context.packageManager)
                        user = Process.myUserHandle()
                        intent = launchIntent
                    })
                }
            }
        }

        // --- 2. Collect sandboxed (virtual) apps ----------------------------------
        val virtualApps = runCatching { VirtualCore.getVirtualApps(context) }
            .getOrDefault(emptyList())
            .filter { !it.packageName.isNullOrBlank() }
        val sandboxPkgs = virtualApps.map { it.packageName }.toSet()

        val iconCache = runCatching { LauncherAppState.getInstance(context).iconCache }.getOrNull()
        val virtualAppInfos = ArrayList<AppInfo>()
        for (vr in virtualApps) {
            runCatching {
                virtualAppInfos.add(AppInfo().apply {
                    componentName = ComponentName(context.packageName, VirtualAppLaunchActivity::class.java.name)
                    title = vr.label?.takeIf { it.isNotBlank() } ?: vr.packageName
                    container = LauncherSettings.Favorites.CONTAINER_ALL_APPS
                    user = Process.myUserHandle()
                    // Route through the virtual launch trampoline (same package, so the
                    // non-exported activity is reachable) and mark it for SandboxLauncher.
                    intent = Intent(VirtualCore.ACTION_LAUNCH_VIRTUAL)
                        .setComponent(ComponentName(context.packageName, VirtualAppLaunchActivity::class.java.name))
                        .putExtra(VirtualCore.EXTRA_PACKAGE, vr.packageName)
                        .putExtra("aether_virtual", true)
                    if (iconCache != null) bitmap = iconCache.getDefaultIcon(user)
                })
            }
        }

        // Host entries that are actually sandbox apps must use the virtual launch intent.
        val combined = ArrayList<AppInfo>()
        combined.addAll(hostApps.filterNot { app ->
            val pkg = app.componentName?.packageName
                ?: app.intent?.component?.packageName
                ?: app.intent?.getPackage()
            pkg != null && pkg in sandboxPkgs
        })
        combined.addAll(virtualAppInfos)
        if (combined.isEmpty()) return@withContext false

        // --- 3. Clear desktop items/folders (keep the hotseat) --------------------
        runCatching {
            modelWriter.deleteItemsFromDatabase({ info ->
                info.container == LauncherSettings.Favorites.CONTAINER_DESKTOP || info is com.android.launcher3.model.data.FolderInfo
            }, "all_apps_on_home_layout_reset")
        }

        // --- 4. Distribute every app across workspace pages -----------------------
        var screen = 0
        var col = 0
        var row = 0
        var added = 0

        fun advance() {
            col++
            if (col >= cols) {
                col = 0
                row++
            }
            // The workspace loader derives its page order from desktop items, so
            // writing to a new screenId automatically creates the page on reload.
            if (row >= rows) {
                row = 0
                screen++
            }
        }

        combined
            .sortedBy { it.title?.toString()?.lowercase() ?: "" }
            .forEach { app ->
                runCatching {
                    val wi = WorkspaceItemInfo(app)
                    wi.rank = added
                    wi.container = LauncherSettings.Favorites.CONTAINER_DESKTOP
                    wi.screenId = screen
                    wi.cellX = col
                    wi.cellY = row
                    modelWriter.addItemToDatabase(
                        wi, LauncherSettings.Favorites.CONTAINER_DESKTOP, screen, col, row
                    )
                    added++
                    advance()
                }
            }

        if (added == 0) return@withContext false

        // --- 5. Persist the drawer-disabled layout and reload the workspace -------
        launcher.prefs.homeLayoutMode.setValue(HOME_LAYOUT_ALL_APPS_ON_HOME)
        launcher.prefs.drawerEnabled.setValue(false)
        runCatching {
            launcher.stateManager.goToState(LauncherState.NORMAL, false)
        }
        runCatching { launcher.model.forceReload() }
        true
    }
}

/**
 * Restores the clean default single-page Classic Grid workspace by resetting the
 * Favorites / workspaceScreens database and letting the model reload the device's
 * default_workspace layout (Aether Hero Clock & Battery + Quick Pulse widgets,
 * default dock and essential bottom row).
 */
object ClassicGridLayoutManager {
    suspend fun apply(context: Context): Boolean = withContext(Dispatchers.Main) {
        val launcher = runCatching { NeoLauncher.getLauncher(context) }.getOrNull()
            ?: return@withContext false
        val dbController = runCatching { launcher.model.modelDbController }.getOrNull()
            ?: return@withContext false

        // createEmptyDB() drops Favorites + workspaceScreens and sets the
        // EMPTY_DATABASE_CREATED flag, so forceReload() loads default_workspace_*.xml.
        val reset = withContext(Dispatchers.IO) {
            runCatching { dbController.createEmptyDB() }.isSuccess
        }
        if (!reset) return@withContext false

        launcher.prefs.homeLayoutMode.setValue(HOME_LAYOUT_CLASSIC)
        launcher.prefs.drawerEnabled.setValue(true)
        runCatching {
            launcher.stateManager.goToState(LauncherState.NORMAL, false)
        }
        runCatching { launcher.model.forceReload() }
        true
    }
}
