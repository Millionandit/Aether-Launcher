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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import com.android.launcher3.R
import com.neoapps.neolauncher.compose.components.BaseDialog
import com.neoapps.neolauncher.compose.components.ViewWithActionBar
import com.neoapps.neolauncher.compose.components.preferences.GridSizePrefDialogUI
import com.neoapps.neolauncher.compose.components.preferences.IntSelectionPrefDialogUI
import com.neoapps.neolauncher.compose.components.preferences.PreferenceGroup
import com.neoapps.neolauncher.compose.components.preferences.StringMultiSelectionPrefDialogUI
import com.neoapps.neolauncher.compose.components.preferences.StringSelectionPrefDialogUI
import com.neoapps.neolauncher.compose.components.preferences.VibePresetsCard
import com.neoapps.neolauncher.preferences.GridSize
import com.neoapps.neolauncher.preferences.HOME_LAYOUT_ALL_APPS_ON_HOME
import com.neoapps.neolauncher.preferences.IntSelectionPref
import com.neoapps.neolauncher.preferences.StringMultiSelectionPref
import com.neoapps.neolauncher.preferences.StringSelectionPref
import com.neoapps.neolauncher.util.AllAppsOnHomeLayoutManager
import com.neoapps.neolauncher.util.ClassicGridLayoutManager
import com.neoapps.neolauncher.util.prefs
import kotlinx.coroutines.launch

@Composable
fun DesktopPrefsPage() {
    val context = LocalContext.current
    val prefs = context.prefs
    val homeLayoutMode by prefs.homeLayoutMode.getState()
    val isAllAppsOnHome = homeLayoutMode == HOME_LAYOUT_ALL_APPS_ON_HOME
    val openDialog = remember { mutableStateOf(false) }
    var dialogPref by remember { mutableStateOf<Any?>(null) }
    val onPrefDialog = { pref: Any ->
        dialogPref = pref
        openDialog.value = true
    }

    val iconPrefs = listOf(
        prefs.desktopIconScale,
        prefs.desktopHideAppLabels,
        prefs.desktopMultilineLabel,
        prefs.desktopLabelScale,
        prefs.desktopPopup,
    )

    val layoutPrefs = listOf(
        prefs.homeLayoutMode,
    )

    val gridPrefs = listOf(
        prefs.desktopGridSize,
        prefs.desktopIconAddInstalled,
        prefs.desktopAllowFullWidthWidgets,
        //prefs.desktopWidgetCornerRadius
        prefs.desktopCycleScrolling
    )
    val otherPrefs = listOfNotNull(
        //prefs.desktopHideStatusBar,
        prefs.desktopAllowEmptyScreens,
        prefs.desktopLock
    )

    val motionPrefs = listOf(
        prefs.desktopScrollTransition,
        prefs.drawerSpringPhysics,
        prefs.gestureDoubleTap,
        prefs.gestureSwipeDown,
    )

    ViewWithActionBar(
        title = stringResource(R.string.title__general_desktop)
    ) { paddingValues ->
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 8.dp),
            contentPadding = paddingValues,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {

            item {
                VibePresetsCard()
            }

            item {
                PreferenceGroup(
                    heading = stringResource(id = R.string.welcome_layout_title),
                    prefs = layoutPrefs,
                    onPrefDialog = onPrefDialog
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        scope.launch {
                            val ok = if (isAllAppsOnHome) {
                                AllAppsOnHomeLayoutManager.apply(context)
                            } else {
                                ClassicGridLayoutManager.apply(context)
                            }
                            Toast.makeText(
                                context,
                                if (ok) context.getString(R.string.home_layout_applied) else context.getString(R.string.failed),
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    shape = MaterialTheme.shapes.large,
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary)
                ) {
                    Text(
                        text = stringResource(
                            if (isAllAppsOnHome) R.string.home_layout_apply_all_apps
                            else R.string.home_layout_apply_classic
                        )
                    )
                }
                Text(
                    text = stringResource(
                        if (isAllAppsOnHome) R.string.home_layout_apply_all_apps_summary
                        else R.string.home_layout_apply_classic_summary
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                )
                // "Re-run welcome setup" is intentionally not exposed in user-facing settings.
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.cat_drawer_icons),
                    prefs = iconPrefs,
                    onPrefDialog = onPrefDialog
                )
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.cat_desktop_grid),
                    prefs = gridPrefs,
                    onPrefDialog = onPrefDialog
                )
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.aether_motion_gestures),
                    prefs = motionPrefs,
                    onPrefDialog = onPrefDialog
                )
            }

            item {
                PreferenceGroup(
                    stringResource(id = R.string.pref_category__others),
                    prefs = otherPrefs,
                    onPrefDialog = onPrefDialog
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }

        if (openDialog.value) {
            BaseDialog(openDialogCustom = openDialog) {
                when (dialogPref) {
                    is IntSelectionPref         -> IntSelectionPrefDialogUI(
                        pref = dialogPref as IntSelectionPref,
                        openDialogCustom = openDialog
                    )

                    is StringSelectionPref      -> StringSelectionPrefDialogUI(
                        pref = dialogPref as StringSelectionPref,
                        openDialogCustom = openDialog
                    )

                    is StringMultiSelectionPref -> StringMultiSelectionPrefDialogUI(
                        pref = dialogPref as StringMultiSelectionPref,
                        openDialogCustom = openDialog
                    )

                    is GridSize                 -> GridSizePrefDialogUI(
                        pref = dialogPref as GridSize,
                        openDialogCustom = openDialog
                    )
                }
            }
        }
    }
}