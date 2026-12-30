package com.neoapps.neolauncher.compose.components.preferences

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.neoapps.neolauncher.util.prefs
import kotlin.math.abs
import kotlin.math.roundToInt

/** Live opacity published by the glass-opacity slider while the user is dragging it. */
object LiquidGlassPreviewState {
    private var liveOpacity by mutableStateOf<Float?>(null)
    val currentOpacity: Float? get() = liveOpacity

    fun preview(opacity: Float) {
        liveOpacity = opacity.coerceIn(0.20f, 1f)
    }

    fun commit() {
        liveOpacity = null
    }
}

enum class LiquidGlassPreset(
    val label: String,
    val opacity: Float,
    val tintHex: String,
) {
    Clear("Clear", 0.35f, "custom|#ff1B2838"),
    Frosted("Frosted", 0.62f, "custom|#ff263348"),
    Obsidian("Obsidian", 0.88f, "custom|#ff0B0E14");

    fun apply(context: Context) {
        val prefs = context.prefs
        prefs.glassOpacity.setValue(opacity)
        prefs.drawerBackgroundOpacity.setValue(opacity)
        prefs.drawerCustomBackground.setValue(true)
        prefs.drawerBackgroundColor.setValue(tintHex)
        prefs.dockCustomBackground.setValue(true)
        prefs.dockBackgroundColor.setValue(tintHex)
        prefs.desktopCustomFolderBackground.setValue(true)
        prefs.desktopFolderBackgroundColor.setValue(tintHex)
    }
}

/** One-tap glass presets that set balanced transparency and tint values together. */
@Composable
fun LiquidGlassPresetRow(
    activePreset: LiquidGlassPreset?,
    onSelect: (LiquidGlassPreset) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LiquidGlassPreset.entries.forEach { preset ->
            FilterChip(
                selected = activePreset == preset,
                onClick = { onSelect(preset) },
                label = {
                    Text(
                        preset.label,
                        style = MaterialTheme.typography.labelMedium,
                        maxLines = 1,
                    )
                },
            )
        }
    }
}

/**
 * Compact live preview of the Liquid-Glass surfaces.
 * Uses only lightweight alpha compositing plus subtle 1dp border strokes,
 * with no real-time GPU blur passes.
 */
@Composable
fun LiquidGlassPreviewCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs = context.prefs
    val storedOpacity by prefs.glassOpacity.getState()
    val dockTintValue by prefs.dockBackgroundColor.getState()
    val drawerTintValue by prefs.drawerBackgroundColor.getState()

    val opacity = LiquidGlassPreviewState.currentOpacity ?: storedOpacity
    val tint = parseCustomTint(dockTintValue)
        ?: parseCustomTint(drawerTintValue)
        ?: Color(0xFF1A2230)
    val activePreset = LiquidGlassPreset.entries.firstOrNull {
        abs(it.opacity - opacity) < 0.02f && parseCustomTint(it.tintHex) == tint
    }
    val glassFill = tint.copy(alpha = opacity.coerceIn(0.20f, 1f))
    val borderStroke = Color.White.copy(alpha = 0.20f)

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "Live Liquid-Glass Preview",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    "${(opacity * 100).roundToInt()}%",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                )
            }

            // Simulated wallpaper backdrop with a floating widget card and dock bar.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(132.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(
                        Brush.linearGradient(
                            listOf(
                                Color(0xFF25446B),
                                Color(0xFF44365F),
                                Color(0xFF133A4C),
                            )
                        )
                    )
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(start = 14.dp, top = 14.dp)
                        .size(width = 156.dp, height = 42.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(glassFill)
                        .border(1.dp, borderStroke, RoundedCornerShape(14.dp)),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Text(
                        "Quick Drawer",
                        modifier = Modifier.padding(horizontal = 12.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = Color.White.copy(alpha = 0.90f),
                    )
                }

                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp)
                        .height(46.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(glassFill)
                        .border(1.dp, borderStroke, RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    repeat(4) {
                        Box(
                            modifier = Modifier
                                .size(24.dp)
                                .clip(CircleShape)
                                .background(Color.White.copy(alpha = 0.26f))
                                .border(1.dp, borderStroke, CircleShape)
                        )
                    }
                }
            }

            LiquidGlassPresetRow(activePreset = activePreset, onSelect = { it.apply(context) })
        }
    }
}

private fun parseCustomTint(value: String): Color? {
    if (!value.startsWith("custom|")) return null
    return runCatching { Color(android.graphics.Color.parseColor(value.removePrefix("custom|"))) }.getOrNull()
}
