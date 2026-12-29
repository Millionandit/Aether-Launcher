package com.neoapps.neolauncher.smartspace

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import com.android.launcher3.CheckLongPressHelper
import com.android.launcher3.Launcher
import com.android.launcher3.R
import com.android.launcher3.logging.StatsLogManager
import com.android.launcher3.views.OptionsPopupView
import com.google.android.systemui.smartspace.BcSmartspaceView
import com.neoapps.neolauncher.compose.navigation.Routes
import com.neoapps.neolauncher.preferences.PreferenceActivity

class SmartspaceViewContainer @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, private val previewMode: Boolean = false
) : FrameLayout(context, attrs) {

    private val longPressHelper = CheckLongPressHelper(this) { performLongClick() }
    private val smartspaceView: View

    init {
        val inflater = LayoutInflater.from(context)
        smartspaceView =
            inflater.inflate(R.layout.smartspace_enhanced, this, false) as BcSmartspaceView
        smartspaceView.previewMode = previewMode
        val density = resources.displayMetrics.density
        val radius = 24f * density
        val tint = resolveWallpaperTint()
        val glass = GradientDrawable().apply {
            cornerRadius = radius
            setColor(Color.argb(118, Color.red(tint), Color.green(tint), Color.blue(tint)))
            setStroke((1f * density).toInt(), Color.argb(51, 255, 255, 255)) // ~20% white
        }
        smartspaceView.background = glass
        val padH = (14f * density).toInt()
        val padV = (10f * density).toInt()
        smartspaceView.setPadding(padH, padV, padH, padV)
        smartspaceView.clipToOutline = true
        setOnLongClickListener {
            openOptions()
            true
        }
        addView(smartspaceView)
    }

    private fun resolveWallpaperTint(): Int {
        val fallback = Color.rgb(22, 28, 40)
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                val wm = WallpaperManager.getInstance(context)
                val colors = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                val base = colors?.primaryColor?.toArgb() ?: colors?.secondaryColor?.toArgb() ?: colors?.tertiaryColor?.toArgb()
                if (base != null) {
                    Color.rgb(
                        (Color.red(base) * 0.35f + 18f).toInt().coerceIn(0, 255),
                        (Color.green(base) * 0.35f + 22f).toInt().coerceIn(0, 255),
                        (Color.blue(base) * 0.35f + 30f).toInt().coerceIn(0, 255)
                    )
                } else fallback
            } else fallback
        }.getOrElse { fallback }
    }

    private fun openOptions() {
        if (previewMode) return

        val launcher = Launcher.getLauncher(context)
        val pos = Rect()
        launcher.dragLayer.getDescendantRectRelativeToSelf(smartspaceView, pos)
        OptionsPopupView.show<Launcher>(launcher, RectF(pos), listOf(getCustomizeOption()), true)
    }

    private fun getCustomizeOption() = OptionsPopupView.OptionItem(
        context, R.string.customize, R.drawable.ic_setting,
        StatsLogManager.LauncherEvent.IGNORE
    ) {
        context.startActivity(PreferenceActivity.navigateIntent(context, Routes.PREFS_WIDGETS))
        true
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        longPressHelper.onTouchEvent(ev)
        return longPressHelper.hasPerformedLongPress()
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        longPressHelper.onTouchEvent(ev)
        return true
    }

    override fun cancelLongPress() {
        super.cancelLongPress()
        longPressHelper.cancelLongPress()
    }
}
