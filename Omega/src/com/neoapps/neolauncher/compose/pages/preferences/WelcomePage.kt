package com.neoapps.neolauncher.compose.pages.preferences

import android.app.WallpaperManager
import android.app.role.RoleManager
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import com.android.launcher3.R
import com.android.launcher3.Utilities
import com.neoapps.neolauncher.compose.components.JoinDiscordButton
import com.neoapps.neolauncher.compose.components.StarOnGitHubCard
import com.neoapps.neolauncher.compose.components.ViewWithActionBar
import com.neoapps.neolauncher.compose.components.preferences.LiquidGlassPreset
import com.neoapps.neolauncher.compose.components.preferences.LiquidGlassPresetRow
import com.neoapps.neolauncher.compose.icons.Phosphor
import com.neoapps.neolauncher.compose.icons.phosphor.CaretRight
import com.neoapps.neolauncher.compose.icons.phosphor.Check
import com.neoapps.neolauncher.compose.icons.phosphor.Monitor
import com.neoapps.neolauncher.compose.icons.phosphor.PaintBrush
import com.neoapps.neolauncher.compose.icons.phosphor.SquaresFour
import com.neoapps.neolauncher.preferences.HOME_LAYOUT_ALL_APPS_ON_HOME
import com.neoapps.neolauncher.preferences.HOME_LAYOUT_CLASSIC
import com.neoapps.neolauncher.util.prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class QuickThemeColors(
    val accent: Color,
    val surface: Color,
    val surfaceAlt: Color,
    val on: Color,
    val bitmap: ImageBitmap? = null,
)

@Composable
fun WelcomePage(onFinished: () -> Unit = {}) {
    val context = LocalContext.current
    val prefs = context.prefs
    val wallpaperColors = rememberWallpaperColors()
    val useQuicktheme by prefs.quickthemeEnabled.getState()
    val glassOpacity by prefs.glassOpacity.getState()
    val layoutMode by prefs.homeLayoutMode.getState()
    val iconShape by prefs.profileIconShape.getState()
    val quickDrawer by prefs.quickDrawerEnabled.getState()
    val keepSandboxWarm by prefs.keepSandboxWarm.getState()

    var step by rememberSaveable { mutableIntStateOf(0) }
    val total = 4

    val accent = if (useQuicktheme) wallpaperColors.accent else Color(0xFF7DD3FC)
    val card = (if (useQuicktheme) wallpaperColors.surface else Color(0xFF1A2230)).copy(alpha = glassOpacity.coerceIn(0.25f, 0.95f))
    val cardAlt = (if (useQuicktheme) wallpaperColors.surfaceAlt else Color(0xFF243044)).copy(alpha = (glassOpacity + 0.08f).coerceIn(0.30f, 0.98f))
    val stroke = Color.White.copy(alpha = 0.20f)
    val textOn = Color.White

    val stepIcon = listOf(Phosphor.SquaresFour, Phosphor.Monitor, Phosphor.PaintBrush, Phosphor.Check)[step]
    val stepSubtitle = listOf(
        R.string.welcome_layout_desc,
        R.string.welcome_drawer_glass_desc,
        R.string.welcome_quicktheme_desc,
        R.string.welcome_default_desc,
    )[step]

    val roleLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    fun finish() {
        prefs.welcomeSetupSeen.setValue(true)
        prefs.welcomeShown.setValue(true)
        onFinished()
    }

    fun requestDefaultLauncher() {
        if (Utilities.ATLEAST_Q) {
            val rm = context.getSystemService(RoleManager::class.java)
            if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_HOME) && !rm.isRoleHeld(RoleManager.ROLE_HOME)) {
                roleLauncher.launch(rm.createRequestRoleIntent(RoleManager.ROLE_HOME))
                return
            }
        }
        runCatching {
            context.startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    ViewWithActionBar(
        title = stringResource(R.string.welcome_title),
        showBackButton = false,
    ) { paddingValues ->
        Surface(
            modifier = Modifier
                .fillMaxSize()
                .padding(paddingValues),
            color = MaterialTheme.colorScheme.background
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                WelcomePreview(
                    wallpaper = wallpaperColors.bitmap,
                    accent = accent,
                    card = card,
                    cardAlt = cardAlt,
                    stroke = stroke,
                    layoutMode = layoutMode,
                    iconShape = iconShape,
                    quickDrawerEnabled = quickDrawer,
                    textOn = textOn,
                )

                StepIndicator(step = step, total = total, accent = accent, stroke = stroke)

                GlassPanel(card = card, stroke = stroke) {
                    AnimatedContent(
                        targetState = step,
                        transitionSpec = {
                            (slideInHorizontally(
                                animationSpec = spring(dampingRatio = 0.78f, stiffness = 380f),
                                initialOffsetX = { if (targetState > initialState) it / 3 else -it / 3 }
                            ) + fadeIn(spring(dampingRatio = 0.78f, stiffness = 380f))) togetherWith
                                    (slideOutHorizontally(
                                        animationSpec = spring(dampingRatio = 1f, stiffness = 380f),
                                        targetOffsetX = { if (targetState > initialState) -it / 4 else it / 4 }
                                    ) + fadeOut())
                        },
                        label = "welcome_step"
                    ) { s ->
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Box(
                                    modifier = Modifier
                                        .size(44.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(accent.copy(alpha = 0.18f))
                                        .border(1.dp, stroke, RoundedCornerShape(14.dp)),
                                    contentAlignment = Alignment.Center
                                ) { Icon(stepIcon, contentDescription = null, tint = accent) }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        stringResource(
                                            when (s) {
                                                0 -> R.string.welcome_layout_title
                                                1 -> R.string.welcome_drawer_glass_title
                                                2 -> R.string.welcome_style_title
                                                else -> R.string.welcome_default_title
                                            }
                                        ),
                                        style = MaterialTheme.typography.titleLarge,
                                        color = textOn,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        stringResource(stepSubtitle),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = textOn.copy(alpha = 0.78f)
                                    )
                                }
                            }

                            when (s) {
                                0 -> StepLayout(layoutMode = layoutMode, accent = accent, stroke = stroke, textOn = textOn,
                                    onSelect = { prefs.homeLayoutMode.setValue(it) })
                                1 -> StepDrawerGlass(
                                    quickDrawer = quickDrawer,
                                    glassOpacity = glassOpacity,
                                    accent = accent, stroke = stroke, textOn = textOn,
                                    onQuickDrawer = { prefs.quickDrawerEnabled.setValue(it) },
                                    onOpacity = { prefs.glassOpacity.setValue(it) },
                                )
                                2 -> StepStyle(
                                    useQuicktheme = useQuicktheme,
                                    iconShape = iconShape,
                                    accent = accent, stroke = stroke, textOn = textOn,
                                    onQuicktheme = { prefs.quickthemeEnabled.setValue(it) },
                                    onShape = { prefs.profileIconShape.setValue(it) },
                                )
                                else -> StepDefault(
                                    keepSandboxWarm = keepSandboxWarm,
                                    onKeepSandboxWarm = { prefs.keepSandboxWarm.setValue(it) },
                                    accent = accent,
                                    stroke = stroke,
                                    textOn = textOn,
                                    onSetDefault = { requestDefaultLauncher() },
                                )
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    if (step > 0) {
                        OutlinedButton(onClick = { step -= 1 }) {
                            Icon(Phosphor.CaretRight, contentDescription = null, modifier = Modifier.scale(scaleX = -1f, scaleY = 1f))
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.welcome_back))
                        }
                    } else {
                        TextButton(onClick = { finish() }) { Text(stringResource(R.string.welcome_skip), color = textOn.copy(alpha = 0.7f)) }
                    }

                    Button(
                        onClick = { if (step < total - 1) step += 1 else finish() },
                        colors = ButtonDefaults.buttonColors(containerColor = accent, contentColor = Color(0xFF102030))
                    ) {
                        Text(stringResource(if (step < total - 1) R.string.welcome_next else R.string.welcome_enter), fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.width(6.dp))
                        Icon(if (step < total - 1) Phosphor.CaretRight else Phosphor.Check, contentDescription = null)
                    }
                }
                Spacer(Modifier.height(12.dp))
            }
        }
    }
}

@Composable
private fun StepLayout(layoutMode: String, accent: Color, stroke: Color, textOn: Color, onSelect: (String) -> Unit) {
    val options = listOf(
        Triple(HOME_LAYOUT_CLASSIC, R.string.welcome_layout_classic, R.string.welcome_layout_classic_desc),
        Triple(HOME_LAYOUT_ALL_APPS_ON_HOME, R.string.home_layout_all_apps, R.string.welcome_layout_all_apps_desc),
    )
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { (key, title, desc) ->
            val selected = layoutMode == key
            val bg = if (selected) accent.copy(alpha = 0.18f) else Color.White.copy(alpha = 0.04f)
            val border = if (selected) accent.copy(alpha = 0.9f) else stroke
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(bg).border(if (selected) 1.5.dp else 1.dp, border, RoundedCornerShape(20.dp)).clickable { onSelect(key) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(modifier = Modifier.size(42.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.08f)), contentAlignment = Alignment.Center) {
                    Icon(if (key == HOME_LAYOUT_ALL_APPS_ON_HOME) Phosphor.SquaresFour else Phosphor.Monitor, contentDescription = null, tint = if (selected) accent else textOn)
                }
                Column(Modifier.weight(1f)) {
                    Text(stringResource(title), color = textOn, fontWeight = FontWeight.SemiBold)
                    Text(stringResource(desc), color = textOn.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
                }
                if (selected) Icon(Phosphor.Check, contentDescription = null, tint = accent)
            }
        }
    }
}

@Composable
private fun StepDrawerGlass(
    quickDrawer: Boolean,
    glassOpacity: Float,
    accent: Color,
    stroke: Color,
    textOn: Color,
    onQuickDrawer: (Boolean) -> Unit,
    onOpacity: (Float) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.welcome_quick_drawer), color = textOn, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.welcome_quick_drawer_desc), color = textOn.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = quickDrawer, onCheckedChange = onQuickDrawer)
        }
        Text(stringResource(R.string.welcome_glass_opacity), color = textOn, style = MaterialTheme.typography.labelLarge)
        Slider(value = glassOpacity, onValueChange = onOpacity, valueRange = 0.25f..0.95f)
        val context = LocalContext.current
        val activePreset = LiquidGlassPreset.entries.firstOrNull { kotlin.math.abs(it.opacity - glassOpacity) < 0.02f }
        LiquidGlassPresetRow(activePreset = activePreset, onSelect = { it.apply(context) })
        Box(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(accent.copy(alpha = 0.10f)).border(1.dp, stroke, RoundedCornerShape(16.dp)).padding(12.dp)
        ) {
            Text(stringResource(R.string.welcome_glass_hint), color = textOn.copy(alpha = 0.8f), style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun StepStyle(
    useQuicktheme: Boolean,
    iconShape: String,
    accent: Color,
    stroke: Color,
    textOn: Color,
    onQuicktheme: (Boolean) -> Unit,
    onShape: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.welcome_quicktheme_title), color = textOn, fontWeight = FontWeight.Medium)
                Text(stringResource(R.string.welcome_quicktheme_desc), color = textOn.copy(alpha = 0.72f), style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = useQuicktheme, onCheckedChange = onQuicktheme)
        }
        Text(stringResource(R.string.welcome_icon_shape), color = textOn, style = MaterialTheme.typography.labelLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                "squircle" to R.string.welcome_shape_squircle,
                "circle" to R.string.welcome_shape_circle,
                "system" to R.string.welcome_shape_system,
            ).forEach { (value, label) ->
                val selected = iconShape == value
                val bg = if (selected) accent.copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f)
                Box(
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(bg).border(1.dp, if (selected) accent else stroke, RoundedCornerShape(999.dp)).clickable { onShape(value) }.padding(horizontal = 14.dp, vertical = 9.dp)
                ) { Text(stringResource(label), color = textOn, style = MaterialTheme.typography.bodyMedium) }
            }
        }
    }
}

@Composable
private fun StepDefault(
    keepSandboxWarm: Boolean,
    onKeepSandboxWarm: (Boolean) -> Unit,
    accent: Color,
    stroke: Color,
    textOn: Color,
    onSetDefault: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.welcome_default_desc), color = textOn.copy(alpha = 0.8f))
        Button(onClick = onSetDefault, colors = ButtonDefaults.buttonColors(containerColor = accent.copy(alpha = 0.22f), contentColor = textOn)) {
            Text(stringResource(R.string.welcome_set_default))
        }
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, stroke, RoundedCornerShape(16.dp))
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Keep Sandbox Warm", color = textOn, fontWeight = FontWeight.Medium)
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(accent.copy(alpha = 0.22f))
                            .border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(999.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            "Recommended",
                            color = accent,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                }
                Text(
                    "Pre-starts the sandbox daemon while Aether Launcher is open so games and microG launch instantly.",
                    color = textOn.copy(alpha = 0.74f),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Switch(checked = keepSandboxWarm, onCheckedChange = onKeepSandboxWarm)
        }
        StarOnGitHubCard()
        JoinDiscordButton(modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun WelcomePreview(
    wallpaper: ImageBitmap?,
    accent: Color,
    card: Color,
    cardAlt: Color,
    stroke: Color,
    layoutMode: String,
    iconShape: String,
    quickDrawerEnabled: Boolean,
    textOn: Color,
) {
    val iconRadius = when (iconShape) {
        "circle" -> 18.dp
        "squircle" -> 12.dp
        else -> 10.dp
    }
    val drawerAlpha by animateFloatAsState(if (quickDrawerEnabled) 1f else 0.22f, spring(dampingRatio = 0.78f, stiffness = 260f), label = "drawer")
    Box(modifier = Modifier.fillMaxWidth().aspectRatio(1.25f).clip(RoundedCornerShape(28.dp)).border(1.dp, stroke, RoundedCornerShape(28.dp))) {
        if (wallpaper != null) {
            Image(wallpaper, contentDescription = null, modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF2B3548), Color(0xFF151A24)))))
        }
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.18f)))
        Column(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Box(modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(card).border(1.dp, stroke, RoundedCornerShape(18.dp)).padding(horizontal = 14.dp, vertical = 10.dp)) {
                Column {
                    Text("12:30", color = textOn, fontSize = 28.sp, fontWeight = FontWeight.SemiBold)
                    Text("Tue, Dec 15", color = textOn.copy(alpha = 0.78f), style = MaterialTheme.typography.bodySmall)
                }
            }
            Box(modifier = Modifier.fillMaxWidth().weight(1f).padding(vertical = 12.dp)) {
                if (layoutMode == HOME_LAYOUT_ALL_APPS_ON_HOME) {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            repeat(3) { i ->
                                Box(
                                    Modifier.weight(1f).height(46.dp).clip(RoundedCornerShape(16.dp))
                                        .background(cardAlt).border(1.dp, accent.copy(alpha = 0.5f), RoundedCornerShape(16.dp)),
                                    contentAlignment = Alignment.Center
                                ) { Text(listOf("Games", "Social", "Labs")[i], color = textOn.copy(alpha = 0.9f), fontSize = 11.sp) }
                            }
                        }
                        PreviewIconGrid(iconRadius = iconRadius, accent = accent, showLabels = true, textOn = textOn, count = 8)
                    }
                } else {
                    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                        PreviewIconGrid(iconRadius = iconRadius, accent = accent, showLabels = true, textOn = textOn, count = 8)
                    }
                }
            }
            Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(cardAlt).border(1.dp, stroke.copy(alpha = 0.16f), RoundedCornerShape(22.dp)).padding(horizontal = 16.dp, vertical = 10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf(accent, Color(0xFF8BE0A6), Color(0xFFFFC97A), Color(0xFFF59AA5)).forEach { c ->
                        Box(Modifier.size(34.dp).clip(RoundedCornerShape(iconRadius)).background(c.copy(alpha = 0.9f)))
                    }
                }
            }
        }
        // Left-edge Quick-Drawer handle
        Box(
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 3.dp)
                .size(width = 4.dp, height = 72.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(accent.copy(alpha = 0.20f + 0.55f * drawerAlpha))
        )
    }
}

@Composable
private fun PreviewIconGrid(iconRadius: androidx.compose.ui.unit.Dp, accent: Color, showLabels: Boolean, textOn: Color, count: Int) {
    val colors = listOf(accent, Color(0xFF8BD4FF), Color(0xFFB7A6FF), Color(0xFFFFC97A), Color(0xFF8BE0A6), Color(0xFFF59AA5), Color(0xFFA7F0E2), Color(0xFFFFB3D9))
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        for (row in 0 until ((count + 3) / 4)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                for (col in 0 until 4) {
                    val i = row * 4 + col
                    if (i < count) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(54.dp)) {
                            Box(Modifier.size(38.dp).clip(RoundedCornerShape(iconRadius)).background(colors[i % colors.size].copy(alpha = 0.92f)))
                            if (showLabels) {
                                Spacer(Modifier.height(4.dp))
                                Box(Modifier.height(6.dp).width(34.dp).clip(RoundedCornerShape(3.dp)).background(textOn.copy(alpha = 0.55f)))
                            }
                        }
                    } else {
                        Spacer(Modifier.width(54.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun StepIndicator(step: Int, total: Int, accent: Color, stroke: Color) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        repeat(total) { i ->
            val active = i <= step
            val w by animateFloatAsState(if (i == step) 28f else 8f, spring(dampingRatio = 0.78f, stiffness = 380f), label = "dot$i")
            Box(Modifier.padding(horizontal = 4.dp).height(8.dp).width(w.dp).clip(RoundedCornerShape(999.dp)).background(if (active) accent else Color.White.copy(alpha = 0.18f)).border(1.dp, if (active) Color.Transparent else stroke.copy(alpha = 0.2f), RoundedCornerShape(999.dp)))
        }
    }
}

@Composable
private fun GlassPanel(card: Color, stroke: Color, content: @Composable () -> Unit) {
    Box(modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(card).border(1.dp, stroke, RoundedCornerShape(24.dp)).padding(16.dp)) { content() }
}

@Composable
private fun rememberWallpaperColors(): QuickThemeColors {
    val context = LocalContext.current
    val fallback = QuickThemeColors(
        accent = Color(0xFF7DD3FC),
        surface = Color(0xFF1A2230),
        surfaceAlt = Color(0xFF243044),
        on = Color.White,
        bitmap = null,
    )
    val state by produceState(initialValue = fallback) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val wm = WallpaperManager.getInstance(context)
                val drawable = runCatching { wm.drawable }.getOrNull() ?: return@runCatching fallback
                val bmp = runCatching { drawable.toBitmap() }.getOrNull() ?: return@runCatching fallback
                val small = runCatching { android.graphics.Bitmap.createScaledBitmap(bmp, 24, 24, true) }.getOrNull()
                    ?: return@runCatching fallback.copy(bitmap = bmp.asImageBitmap())
                var r = 0L; var g = 0L; var b = 0L; var n = 0L
                for (y in 0 until small.height step 2) {
                    for (x in 0 until small.width step 2) {
                        val p = small.getPixel(x, y)
                        r += android.graphics.Color.red(p)
                        g += android.graphics.Color.green(p)
                        b += android.graphics.Color.blue(p)
                        n++
                    }
                }
                if (n == 0L) return@runCatching fallback.copy(bitmap = bmp.asImageBitmap())
                val rr = (r / n).toInt().coerceIn(0, 255)
                val gg = (g / n).toInt().coerceIn(0, 255)
                val bb = (b / n).toInt().coerceIn(0, 255)
                val accent = Color(
                    (rr * 0.55f + 90).toInt().coerceIn(0, 255),
                    (gg * 0.55f + 120).toInt().coerceIn(0, 255),
                    (bb * 0.55f + 160).toInt().coerceIn(0, 255),
                )
                val surface = Color((rr * 0.18f).toInt().coerceIn(0, 60), (gg * 0.20f).toInt().coerceIn(0, 70), (bb * 0.28f).toInt().coerceIn(10, 90))
                val surfaceAlt = Color((rr * 0.28f).toInt().coerceIn(10, 80), (gg * 0.30f).toInt().coerceIn(10, 95), (bb * 0.38f).toInt().coerceIn(20, 120))
                QuickThemeColors(accent = accent, surface = surface, surfaceAlt = surfaceAlt, on = Color.White, bitmap = bmp.asImageBitmap())
            }.getOrElse { fallback }
        }
    }
    return state
}
