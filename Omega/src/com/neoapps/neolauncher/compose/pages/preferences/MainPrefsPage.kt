/*
 * This file is part of Neo Launcher
 * Copyright (c) 2022   Neo Launcher Team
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

package com.neoapps.neolauncher.compose.pages.preferences

import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.adaptive.ExperimentalMaterial3AdaptiveApi
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.material3.adaptive.layout.AnimatedPane
import androidx.compose.material3.adaptive.layout.ListDetailPaneScaffoldRole
import androidx.compose.material3.adaptive.navigation.BackNavigationBehavior
import androidx.compose.material3.adaptive.navigation.NavigableListDetailPaneScaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.android.launcher3.BuildConfig
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.neoapps.neolauncher.compose.components.CheckForUpdatesButton
import com.neoapps.neolauncher.compose.components.OverflowMenu
import com.neoapps.neolauncher.compose.components.ViewWithActionBar
import com.neoapps.neolauncher.compose.components.plus
import com.neoapps.neolauncher.compose.components.preferences.PreferenceGroup
import com.neoapps.neolauncher.compose.icons.Phosphor
import com.neoapps.neolauncher.compose.icons.phosphor.Home
import com.neoapps.neolauncher.compose.icons.phosphor.Infinity
import com.neoapps.neolauncher.compose.icons.phosphor.Power
import com.neoapps.neolauncher.compose.navigation.LocalPaneNavigator
import com.neoapps.neolauncher.compose.navigation.NavRoute
import com.neoapps.neolauncher.compose.objects.PageItem
import com.neoapps.neolauncher.compose.pages.AppCategoriesPage
import com.neoapps.neolauncher.compose.pages.ColorSelectionPage
import com.neoapps.neolauncher.compose.pages.GestureSelectorPage
import com.neoapps.neolauncher.compose.pages.HiddenAppsPage
import com.neoapps.neolauncher.compose.pages.ProtectedAppsPage
import com.neoapps.neolauncher.compose.pages.ProtectedAppsView
import com.neoapps.neolauncher.compose.pages.BoostedGamesPage
import com.neoapps.neolauncher.compose.pages.preferences.AetherPrefsPage
import com.neoapps.neolauncher.compose.pages.preferences.SandboxManagerPage
import com.neoapps.neolauncher.compose.pages.preferences.AetherStorePage
import com.neoapps.neolauncher.preferences.NeoPrefs
import com.neoapps.neolauncher.preferences.PreferenceActivity
import com.neoapps.neolauncher.preferences.PrefKey
import kotlinx.collections.immutable.persistentListOf
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3AdaptiveApi::class)
@Composable
fun MainPrefsPage() {
    val context = LocalContext.current
    val paneNavigator = LocalPaneNavigator.current
    val prefs = NeoPrefs.getInstance()
    val showDev by prefs.developerOptionsEnabled.getState()
    val scope = rememberCoroutineScope()

    val motionScheme = MaterialTheme.motionScheme

    val uiPrefs = persistentListOf(
        PageItem.PrefsProfile,
        PageItem.PrefsDrawer,
        PageItem.PrefsDesktop,
        PageItem.PrefsDock,
        PageItem.PrefsFolder
    )
    val featuresPrefs = persistentListOf(
        PageItem.PrefsWidgetsNotifications,
        PageItem.PrefsSearchFeed,
        PageItem.PrefsGesturesDash
    )
    val labsPrefs: List<PageItem> = listOf(
        PageItem.PrefsSandbox,
        PageItem.PrefsAether,
        PageItem.PrefsStore,
    )
    val otherPrefs: List<PageItem> = listOfNotNull(
        PageItem.PrefsBackup,
        PageItem.PrefsReportSuggestions,
        // "Re-run welcome setup" is intentionally not exposed in user-facing settings.
        if (showDev) PageItem.PrefsDeveloper else null,
        PageItem.PrefsAbout
    )
    val gesturesMap = listOf(
        prefs.gestureDoubleTap,
        prefs.gestureLongPress,
        prefs.gesturePinchIn,
        prefs.gesturePinchOut,
        prefs.gestureSwipeDown,
        prefs.gestureSwipeUp,
        prefs.gestureDockSwipeUp,
        prefs.gestureHomePress,
        prefs.gestureBackPress,
        prefs.gestureLaunchAssistant,
    ).associateBy { it.key.name }
    val pageData: MutableState<NavRoute?> = remember { mutableStateOf(null) }

    LaunchedEffect(Unit) {
        PreferenceActivity.pendingDetailRoute?.let { route ->
            PreferenceActivity.pendingDetailRoute = null
            paneNavigator.navigateTo(ListDetailPaneScaffoldRole.Detail, route)
        }
    }

    fun resolveDefaultHome(): String? {
        val homeIntent: Intent = Intent(Intent.ACTION_MAIN)
            .addCategory(Intent.CATEGORY_HOME)
        val info: ResolveInfo? = context.packageManager
            .resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
        return info?.activityInfo?.packageName
    }

    NavigableListDetailPaneScaffold(
        navigator = paneNavigator,
        defaultBackBehavior = BackNavigationBehavior.PopLatest,
        listPane = {
            ViewWithActionBar(
                title = stringResource(R.string.settings_button_text),
                showBackButton = false,
                actions = {
                    CheckForUpdatesButton()
                    OverflowMenu {
                        if (BuildConfig.APPLICATION_ID != resolveDefaultHome()) {
                            DropdownMenuItem(
                                onClick = {
                                    Intent(android.provider.Settings.ACTION_HOME_SETTINGS)
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                        .let { context.startActivity(it) }
                                    (context as? Activity)?.finish()
                                    hideMenu()
                                },
                                text = { Text(text = stringResource(id = R.string.change_default_home)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Phosphor.Home,
                                        contentDescription = stringResource(id = R.string.home_screen),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            )
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant
                            )
                        }
                        DropdownMenuItem(
                            onClick = {
                                Utilities.killLauncher()
                                hideMenu()
                            },
                            text = { Text(text = stringResource(id = R.string.title__restart_launcher)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Phosphor.Power,
                                    contentDescription = stringResource(id = R.string.title__restart_launcher),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        )
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                        DropdownMenuItem(
                            onClick = {
                                hideMenu()
                                scope.launch {
                                    paneNavigator.navigateTo(
                                        ListDetailPaneScaffoldRole.Detail,
                                        NavRoute.Dev()
                                    )
                                }
                            },
                            text = { Text(text = stringResource(id = R.string.developer_options_title)) },
                            leadingIcon = {
                                Icon(
                                    imageVector = Phosphor.Infinity,
                                    contentDescription = stringResource(id = R.string.developer_options_title),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                            }
                        )
                    }
                }
            ) { paddingValues ->
                Column(
                    modifier = Modifier
                        .verticalScroll(rememberScrollState())
                        .fillMaxSize()
                        .padding(paddingValues + PaddingValues(8.dp)),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    PreferenceGroup(
                        heading = stringResource(id = R.string.pref_category__interfaces),
                        prefs = uiPrefs
                    )

                    PreferenceGroup(
                        heading = stringResource(id = R.string.pref_category__features),
                        prefs = featuresPrefs
                    )

                    Surface(
                        modifier = Modifier.padding(horizontal = 8.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        tonalElevation = 1.dp,
                        border = androidx.compose.foundation.BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                    ) {
                        Column(modifier = Modifier.padding(top = 8.dp, bottom = 8.dp)) {
                            PreferenceGroup(
                                heading = stringResource(id = R.string.aether_labs_title) + "  •  " + stringResource(id = R.string.aether_labs_badge),
                                prefs = labsPrefs
                            )
                        }
                    }
                    PreferenceGroup(
                        heading = stringResource(id = R.string.pref_category__others),
                        prefs = otherPrefs
                    )
                }
            }
        },
        detailPane = {
            pageData.value = paneNavigator.currentDestination
                ?.takeIf { it.pane == this.paneRole }?.contentKey
                ?.let { it as? NavRoute }

            pageData.value?.let { route ->
                AnimatedPane(
                    enterTransition = fadeIn(motionScheme.defaultSpatialSpec()) +
                            scaleIn(motionScheme.defaultSpatialSpec(), initialScale = 0.95f),
                    exitTransition = fadeOut(motionScheme.fastSpatialSpec())
                ) {
                    when (route) {
                        is NavRoute.Profile.IconShape -> IconShapePage(route.shapeOption)
                        is NavRoute.Profile -> ProfilePrefsPage()

                        is NavRoute.Desktop -> DesktopPrefsPage()

                        is NavRoute.Folder.FolderBG -> ColorSelectionPage(PrefKey.DESKTOP_FOLDER_BG_COLOR)
                        is NavRoute.Folder.FolderStroke -> ColorSelectionPage(PrefKey.DESKTOP_FOLDER_STROKE_COLOR)
                        is NavRoute.Folder -> FolderPrefsPage()

                        is NavRoute.Dock.BG -> ColorSelectionPage(PrefKey.DOCK_BG_COLOR)
                        is NavRoute.Dock -> DockPrefsPage()

                        is NavRoute.Drawer.BG -> ColorSelectionPage(PrefKey.DRAWER_BG_COLOR)
                        is NavRoute.Drawer.Categorize -> AppCategoriesPage()
                        is NavRoute.Drawer.Folders -> DrawerFolderPage()
                        is NavRoute.Drawer.HiddenApps -> HiddenAppsPage()
                        is NavRoute.Drawer.ProtectedApps -> ProtectedAppsPage()
                        is NavRoute.Drawer.ProtectedAppsView -> ProtectedAppsView()
                        is NavRoute.Drawer -> DrawerPrefsPage()

                        is NavRoute.Widgets.NotificationDots -> ColorSelectionPage(PrefKey.NOTIFICATION_DOTS_COLOR)
                        is NavRoute.Widgets -> WidgetsPrefsPage()

                        is NavRoute.Search.SearchProviders -> SearchProvidersPage()
                        is NavRoute.Search -> SearchPrefsPage()

                        is NavRoute.Gestures.EditDash -> EditDashPage()
                        is NavRoute.Gestures.Gesture -> GestureSelectorPage(gesturesMap[route.key]!!)
                        is NavRoute.Gestures -> GesturesPrefsPage()

                        is NavRoute.Backup.Create -> BackupCreatePage()
                        is NavRoute.Backup.Restore -> BackupRestorePage()
                        is NavRoute.Backup -> BackupMainPage()

                        is NavRoute.ReportSuggestions -> ReportSuggestionsPage()

                        is NavRoute.Aether.BoostedGames -> BoostedGamesPage()
                        is NavRoute.Aether.Store -> AetherStorePage()
                        is NavRoute.Aether.SandboxManager -> SandboxManagerPage()
                        is NavRoute.Aether -> AetherPrefsPage()

                        is NavRoute.Dev -> DevPrefsPage()

                        is NavRoute.About.License -> LicenseScreen()
                        is NavRoute.About.Translators -> TranslatorsScreen()
                        is NavRoute.About.Changelog -> ChangelogScreen()
                        is NavRoute.About.Acknowledgement -> AcknowledgementScreen()
                        is NavRoute.About -> AboutPrefPage()

                        is NavRoute.Welcome -> com.neoapps.neolauncher.compose.pages.preferences.WelcomePage()

                        else -> {}
                    }
                }
            }
        }
    )
}