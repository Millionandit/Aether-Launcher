package com.neoapps.neolauncher.sandbox

import android.app.Activity
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.accompanist.drawablepainter.rememberDrawablePainter
import com.neoapps.neolauncher.theme.OmegaAppTheme

/**
 * Immediate frosted-glass "Launching ..." feedback for sandboxed app taps.
 * Shown on the launcher window the instant an app is tapped and dismissed once
 * the launcher resumes (launch finished / failed) or after a safety timeout.
 */
class SandboxLaunchOverlay(private val activity: Activity) {
    private data class Info(val label: String, val icon: Drawable?)

    private var state by mutableStateOf<Info?>(null)
    private var view: ComposeView? = null
    private val handler = Handler(Looper.getMainLooper())
    private var timeout = Runnable { dismiss() }

    fun show(label: String, icon: Drawable?) {
        handler.removeCallbacks(timeout)
        state = Info(label.ifBlank { "app" }, icon)
        if (view == null) {
            val v = ComposeView(activity).apply {
                layoutParams = FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
                elevation = 1000f
                isClickable = true
            }
            activity.findViewById<ViewGroup>(android.R.id.content)?.addView(v)
            v.setContent {
                OmegaAppTheme {
                    val info = state
                    AnimatedVisibility(
                        visible = info != null,
                        enter = fadeIn(tween(90)),
                        exit = fadeOut(tween(100)),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (info != null) OverlayContent(info.label, info.icon)
                    }
                }
            }
            view = v
        }
        view?.isClickable = true
        handler.postDelayed(timeout, 10_000L)
    }

    /** Update icon/label asynchronously without blocking the tap path. */
    fun update(label: String? = null, icon: Drawable? = null) {
        val current = state ?: return
        state = current.copy(
            label = label?.takeIf { it.isNotBlank() } ?: current.label,
            icon = icon ?: current.icon,
        )
    }

    fun dismiss() {
        handler.removeCallbacks(timeout)
        if (state == null) return
        state = null
        view?.isClickable = false
    }

    fun destroy() {
        dismiss()
        view?.let { runCatching { (it.parent as? ViewGroup)?.removeView(it) } }
        view = null
    }

    @Composable
    private fun OverlayContent(label: String, icon: Drawable?) {
        val accent = MaterialTheme.colorScheme.primary

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.58f)),
            contentAlignment = Alignment.Center
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(18.dp),
                modifier = Modifier.width(280.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(104.dp)
                        .clip(RoundedCornerShape(30.dp))
                        .background(accent.copy(alpha = 0.20f))
                        .border(1.dp, Color.White.copy(alpha = 0.28f), RoundedCornerShape(30.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    if (icon != null) {
                        Image(
                            painter = rememberDrawablePainter(icon),
                            contentDescription = null,
                            modifier = Modifier.size(64.dp)
                        )
                    } else {
                        Text("A", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = "Launching $label...",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center
                    )
                    Text(
                        text = "Starting secure sandbox",
                        color = Color.White.copy(alpha = 0.72f),
                        fontSize = 13.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}
