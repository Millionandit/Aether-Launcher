/*
 * This file is part of Neo Launcher
 * Copyright (c) 2026   Neo Launcher Team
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

package com.neoapps.neolauncher.compose.components.preferences

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.android.launcher3.R
import com.neoapps.neolauncher.compose.icons.Phosphor
import com.neoapps.neolauncher.compose.icons.phosphor.Check
import com.neoapps.neolauncher.preferences.VibePreset
import com.neoapps.neolauncher.util.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

private data class VibeSwatch(
    val preset: VibePreset,
    val backdrop: List<Color>,
    val surface: Color,
    val labelColor: Color,
)

private val VIBE_SWATCHES = listOf(
    VibeSwatch(
        VibePreset.AETHER_GLASS,
        listOf(Color(0xFF25446B), Color(0xFF44365F), Color(0xFF133A4C)),
        Color(0xAA263348),
        Color.White,
    ),
    VibeSwatch(
        VibePreset.PURE_MINIMAL,
        listOf(Color(0xFFE8E6E1), Color(0xFFD8DCE0), Color(0xFFC8D0D8)),
        Color(0x22000000),
        Color(0xFF22262B),
    ),
    VibeSwatch(
        VibePreset.MONOCHROME_PRO,
        listOf(Color(0xFF1B1D22), Color(0xFF2B2E36), Color(0xFF0E1014)),
        Color(0xCC0B0E14),
        Color(0xFFF2F3F5),
    ),
    VibeSwatch(
        VibePreset.POWER_GRID,
        listOf(Color(0xFF123A4C), Color(0xFF1B2838), Color(0xFF0B1D2A)),
        Color(0xAA1B2838),
        Color.White,
    ),
)

/** One-tap horizontal Vibe Presets row shown at the top of Home and Theme settings. */
@Composable
fun VibePresetsCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = context.prefs
    val activePreset by prefs.vibePreset.getState()
    val scope = rememberCoroutineScope()
    val scrollState = rememberScrollState()

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            text = stringResource(R.string.aether_vibe_presets),
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(scrollState),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            VIBE_SWATCHES.forEach { swatch ->
                val selected = activePreset == swatch.preset.id
                Card(
                    modifier = Modifier
                        .width(156.dp)
                        .clip(RoundedCornerShape(18.dp))
                        .border(
                            width = if (selected) 2.dp else 1.dp,
                            color = if (selected) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.outlineVariant
                            },
                            shape = RoundedCornerShape(18.dp),
                        )
                        .clickable {
                            scope.launch(Dispatchers.IO) {
                                swatch.preset.apply(prefs)
                            }
                        },
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
                    ),
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(72.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(Brush.linearGradient(swatch.backdrop)),
                        ) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopStart)
                                    .padding(8.dp)
                                    .size(width = 52.dp, height = 16.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(swatch.surface)
                                    .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(8.dp))
                            )
                            Row(
                                modifier = Modifier
                                    .align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 8.dp)
                                    .height(18.dp)
                                    .clip(CircleShape)
                                    .background(swatch.surface)
                                    .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                                horizontalArrangement = Arrangement.SpaceEvenly,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                repeat(4) {
                                    Box(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .clip(CircleShape)
                                            .background(swatch.labelColor.copy(alpha = 0.45f))
                                    )
                                }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                text = stringResource(swatch.preset.labelRes),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                modifier = Modifier.weight(1f),
                            )
                            if (selected) {
                                Spacer(modifier = Modifier.width(4.dp))
                                Icon(
                                    imageVector = Phosphor.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
