package com.neoapps.neolauncher.slidemenu

import android.annotation.SuppressLint
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.dynamicanimation.animation.FloatPropertyCompat
import androidx.dynamicanimation.animation.SpringAnimation
import androidx.dynamicanimation.animation.SpringForce
import com.aether.virtualcore.VirtualCore
import com.android.launcher3.R
import com.android.launcher3.allapps.AppInfoComparator
import com.android.launcher3.LauncherState
import com.android.launcher3.model.data.AppInfo
import com.neoapps.neolauncher.NeoLauncher
import com.neoapps.neolauncher.compose.icons.Phosphor
import com.neoapps.neolauncher.compose.icons.phosphor.MagnifyingGlass
import com.neoapps.neolauncher.compose.icons.phosphor.SquaresFour
import kotlin.math.abs

class SlideMenuController(private val launcher: NeoLauncher) {
    private val dragLayer: FrameLayout = launcher.dragLayer
    private val workspace: View = launcher.workspace
    private val hotseat: View? = launcher.hotseat
    private val scrim = View(launcher).apply {
        setBackgroundColor(0x66000000)
        alpha = 0f
        visibility = View.GONE
    }
    private val panel = ComposeView(launcher).apply { visibility = View.GONE }
    private val handle = View(launcher)
    private var openProgress = 0f
    private var isOpen = false
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var dragStartProgress = 0f
    private val panelWidthPx get() = (launcher.resources.displayMetrics.widthPixels * 0.78f).coerceAtMost(dp(340f))
    private val enabled get() = launcher.prefs.quickDrawerEnabled.getValue()

    fun attach() {
        val panelLp = FrameLayout.LayoutParams(panelWidthPx.toInt(), FrameLayout.LayoutParams.MATCH_PARENT).apply {
            gravity = Gravity.START
        }
        panel.layoutParams = panelLp
        panel.translationX = -panelWidthPx
        panel.setContent {
            MaterialTheme {
                SlideMenuPanel(
                    onClose = { animateTo(false) },
                    onLaunch = { launchApp(it) }
                )
            }
        }


        scrim.layoutParams = FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        scrim.setOnClickListener { animateTo(false) }

        val handleBg = GradientDrawable().apply {
            cornerRadii = floatArrayOf(0f, 0f, dp(12f), dp(12f), dp(12f), dp(12f), 0f, 0f)
            setColor(0x55222A36)
            setStroke(dp(1f).toInt(), 0x55FFFFFF)
        }
        handle.background = handleBg
        handle.contentDescription = launcher.getString(R.string.slide_menu_toggle)
        val handleLp = FrameLayout.LayoutParams(dp(10f).toInt(), dp(96f).toInt()).apply {
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }
        handle.layoutParams = handleLp
        handle.setOnClickListener { if (enabled || isOpen) animateTo(!isOpen) }
        handle.visibility = if (enabled) View.VISIBLE else View.GONE

        dragLayer.addView(scrim)
        dragLayer.addView(panel)
        dragLayer.addView(handle)
        installEdgeGesture()
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun installEdgeGesture() {
        dragLayer.setOnTouchListener { _, ev ->
            if (!enabled && !isOpen) return@setOnTouchListener false
            if (launcher.isInState(LauncherState.NORMAL).not() && !isOpen) return@setOnTouchListener false
            // do not hijack drags that started on interactive controls (e.g. QSB)
            if (!dragging && !isOpen && ev.actionMasked == MotionEvent.ACTION_DOWN) {
                val touchedInteractive = isInteractiveTouch(ev)
                if (touchedInteractive) return@setOnTouchListener false
            }
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.x; downY = ev.y; dragging = false; dragStartProgress = openProgress
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.x - downX
                    val dy = ev.y - downY
                    val edge = dp(28f)
                    val canStart = (!isOpen && downX <= edge && dx > dp(10f) && abs(dx) > abs(dy) * 1.2f) ||
                            (isOpen && downX <= panelWidthPx && dx < -dp(6f) && abs(dx) > abs(dy) * 1.2f) ||
                            dragging
                    if (canStart) {
                        dragging = true
                        panel.visibility = View.VISIBLE
                        scrim.visibility = View.VISIBLE
                        val p = (dragStartProgress + dx / panelWidthPx).coerceIn(0f, 1f)
                        setProgress(p)
                        return@setOnTouchListener true
                    }
                    false
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        dragging = false
                        val vx = ev.x - downX
                        val target = if (vx > dp(18f)) true else if (vx < -dp(18f)) false else openProgress > 0.45f
                        animateTo(target)
                        return@setOnTouchListener true
                    }
                    false
                }
                else -> false
            }
        }
    }

    private var progressAnim: SpringAnimation? = null
    private val progressProp = object : FloatPropertyCompat<SlideMenuController>("slideProgress") {
        override fun getValue(obj: SlideMenuController): Float = obj.openProgress
        override fun setValue(obj: SlideMenuController, value: Float) { obj.setProgress(value.coerceIn(0f, 1f)) }
    }

    private fun animateTo(open: Boolean) {
        isOpen = open
        panel.visibility = View.VISIBLE
        scrim.visibility = View.VISIBLE
        progressAnim?.cancel()
        val end = if (open) 1f else 0f
        progressAnim = SpringAnimation(this, progressProp).apply {
            spring = SpringForce(end).apply { dampingRatio = 0.78f; stiffness = 380f }
            setStartValue(openProgress)
            addEndListener { _, _, _, _ ->
                if (!isOpen) {
                    panel.visibility = View.GONE
                    scrim.visibility = View.GONE
                }
            }
            start()
        }
    }

    private fun setProgress(p: Float) {
        openProgress = p
        val w = panelWidthPx
        panel.translationX = -w * (1f - p)
        scrim.alpha = p * 0.45f
        val scale = 1f - (0.10f * p)
        val tx = w * 0.86f * p
        workspace.translationX = tx
        workspace.scaleX = scale
        workspace.scaleY = scale
        workspace.pivotX = workspace.width * 0.85f
        workspace.pivotY = workspace.height * 0.5f
        hotseat?.translationX = tx
        hotseat?.scaleX = 1f - (0.05f * p)
        hotseat?.scaleY = 1f - (0.05f * p)
        handle.alpha = 1f - p
        handle.visibility = if (!enabled || p > 0.98f) View.INVISIBLE else View.VISIBLE
    }

    private fun isInteractiveTouch(ev: MotionEvent): Boolean {
        val x = ev.x.toInt()
        val y = ev.y.toInt()
        val loc = IntArray(2)
        val targets = listOfNotNull(launcher.hotseat?.qsb, launcher.hotseat)
        for (v in targets) {
            v.getLocationOnScreen(loc)
            val l = loc[0]; val t = loc[1]
            val r = l + v.width; val b = t + v.height
            val rawX = ev.rawX.toInt(); val rawY = ev.rawY.toInt()
            if (rawX in l..r && rawY in t..b) {
                // allow edge handle zone only when starting at very left
                if (ev.x <= dp(28f) && !isOpen) continue
                return true
            }
        }
        return false
    }

    private fun launchApp(app: AppInfo) {
        animateTo(false)
        launcher.startActivitySafely(null, app.intent, app)
    }

    private fun dp(v: Float): Float = v * launcher.resources.displayMetrics.density
}

@Composable
private fun SlideMenuPanel(onClose: () -> Unit, onLaunch: (AppInfo) -> Unit) {
    val context = LocalContext.current
    val launcher = context as? NeoLauncher
    var query by remember { mutableStateOf("") }
    var tab by remember { mutableStateOf(0) }
    val sandboxPkgs = remember {
        runCatching { VirtualCore.getUserVirtualApps(context).map { it.packageName }.toSet() }.getOrElse { emptySet() }
    }
    val apps = remember(tab, query, launcher?.allApps?.size) {
        val base = (launcher?.allApps ?: emptyList()).sortedWith(AppInfoComparator(context))
        val filtered = when (tab) {
            1 -> base.filter { isGameLike(it) || sandboxPkgs.contains(it.intent.component?.packageName) }
            2 -> base.filter { sandboxPkgs.contains(it.intent.component?.packageName) }
            else -> base
        }
        val q = query.trim().lowercase()
        if (q.isEmpty()) filtered else filtered.filter { it.title?.toString()?.lowercase()?.contains(q) == true }
    }

    Surface(
        modifier = Modifier.fillMaxHeight().fillMaxWidth(),
        color = Color(0xCC1A2230),
        shape = RoundedCornerShape(topEnd = 28.dp, bottomEnd = 28.dp)
    ) {
        Box(Modifier.fillMaxSize().background(Color(0xAA111827))) {
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Color.White.copy(alpha = 0.10f)).border(1.dp, Color.White.copy(alpha = 0.20f), RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
                        Icon(Phosphor.SquaresFour, contentDescription = null, tint = Color(0xFF7DD3FC))
                    }
                    Text(stringResource(R.string.slide_menu_title), color = Color.White, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.weight(1f))
                    Text("✕", color = Color.White.copy(alpha = 0.8f), modifier = Modifier.clickable { onClose() }.padding(8.dp))
                }

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TabChip(stringResource(R.string.slide_menu_all), tab == 0) { tab = 0 }
                    TabChip(stringResource(R.string.slide_menu_games), tab == 1) { tab = 1 }
                    TabChip(stringResource(R.string.slide_menu_sandboxed), tab == 2) { tab = 2 }
                }

                TextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    shape = RoundedCornerShape(18.dp),
                    colors = TextFieldDefaults.colors(
                        focusedContainerColor = Color.White.copy(alpha = 0.08f),
                        unfocusedContainerColor = Color.White.copy(alpha = 0.08f),
                        focusedIndicatorColor = Color.Transparent,
                        unfocusedIndicatorColor = Color.Transparent,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = Color(0xFF7DD3FC)
                    ),
                    leadingIcon = { Icon(Phosphor.MagnifyingGlass, contentDescription = null, tint = Color.White.copy(alpha = 0.8f)) },
                    placeholder = { Text(stringResource(R.string.slide_menu_search), color = Color.White.copy(alpha = 0.55f)) }
                )

                LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxSize()) {
                    items(apps, key = { it.componentKey.toString() }) { app ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { onLaunch(app) }.padding(horizontal = 8.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(Modifier.size(10.dp).clip(RoundedCornerShape(3.dp)).background(Color(0xFF7DD3FC).copy(alpha = 0.8f)))
                            Text(app.title?.toString() ?: "", color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TabChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) Color(0xFF7DD3FC).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.06f)
    val border = if (selected) Color(0xFF7DD3FC).copy(alpha = 0.7f) else Color.White.copy(alpha = 0.18f)
    Box(
        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(bg).border(1.dp, border, RoundedCornerShape(999.dp)).clickable { onClick() }.padding(horizontal = 12.dp, vertical = 8.dp)
    ) { Text(label, color = Color.White, style = MaterialTheme.typography.labelLarge) }
}

private fun isGameLike(app: AppInfo): Boolean {
    val p = app.intent.component?.packageName?.lowercase() ?: return false
    return listOf("game", "play.games", "unity", "unreal", "roblox", "minecraft").any { p.contains(it) }
}
