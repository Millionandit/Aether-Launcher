/*
 * This file is part of Neo Launcher
 * Copyright (c) 2023   Neo Launcher Team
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

package com.neoapps.neolauncher.hotseat

import android.app.WallpaperManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.Build
import android.util.AttributeSet
import androidx.core.graphics.withTranslation
import androidx.lifecycle.lifecycleScope
import com.android.launcher3.Hotseat
import com.android.launcher3.R
import com.android.launcher3.icons.GraphicsUtils.setColorAlphaBound
import com.neoapps.neolauncher.NeoLauncher
import com.neoapps.neolauncher.preferences.DockStyle
import com.neoapps.neolauncher.preferences.NeoPrefs
import com.neoapps.neolauncher.theme.AccentColorOption
import com.neoapps.neolauncher.util.dpToPx
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.launchIn
import kotlin.math.roundToInt

open class CustomHotseat @JvmOverloads constructor(
    context: Context, attrs: AttributeSet? = null, defStyleAttr: Int = 0
) : Hotseat(context, attrs, defStyleAttr) {

    val launcher = NeoLauncher.getLauncher(context)
    val prefs by lazy { NeoPrefs.getInstance() }

    private var backgroundEnable = true
    private var hotseatEnabled = prefs.dockEnabled.getValue()
    private var defaultRadius = dpToPx(24f)
    private var radius = defaultRadius
    private var dockStyle = DockStyle.fromId(prefs.dockStyle.getValue())

    private var glassOpacity = prefs.glassOpacity.getValue()
    private var backgroundColor = 0xFF0D0D0D.toInt()

    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dpToPx(1f)
        color = 0x33FFFFFF // ~20% white inner border
    }
    private val drawRect = RectF()

    init {
        if (hotseatEnabled) {
            super.setVisibility(VISIBLE)
        } else {
            super.setVisibility(GONE)
        }
        setWillNotDraw(!backgroundEnable || launcher.deviceProfile.isVerticalBarLayout)

        combine(
            prefs.dockCustomBackground.flow(),
            prefs.dockBackgroundColor.flow(),
            prefs.dockEnabled.flow(),
            prefs.profileWindowCornerRadius.flow(),
            prefs.glassOpacity.flow()
        ) { customBackground, color, show, dockRadius, opacity ->
            DockInputs(customBackground, color, show, dockRadius, opacity)
        }.combine(prefs.dockStyle.flow()) { state, styleId ->
            dockStyle = DockStyle.fromId(styleId)
            // Aether: always render Liquid Glass on dock; tint from WallpaperColors when no custom color.
            backgroundEnable = dockStyle != DockStyle.TRANSPARENT
            val base = if (state.customBackground) {
                AccentColorOption.fromString(state.color).accentColor
            } else {
                resolveWallpaperTint()
            }
            backgroundColor = base
            hotseatEnabled = state.show
            radius = if (state.dockRadius > -1) dpToPx(state.dockRadius) else defaultRadius
            glassOpacity = state.opacity
            if (hotseatEnabled) {
                super.setVisibility(VISIBLE)
            } else {
                super.setVisibility(GONE)
            }
            reload()
        }.launchIn(launcher.lifecycleScope)
    }

    private data class DockInputs(
        val customBackground: Boolean,
        val color: String,
        val show: Boolean,
        val dockRadius: Float,
        val opacity: Float,
    )

    private fun resolveWallpaperTint(): Int {
        val fallback = 0xFF161C28.toInt()
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                val wm = WallpaperManager.getInstance(context)
                val colors = wm.getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
                val base = colors?.primaryColor?.toArgb()
                    ?: colors?.secondaryColor?.toArgb()
                    ?: colors?.tertiaryColor?.toArgb()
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

    private fun reload() {
        val shouldDraw = backgroundEnable && !launcher.deviceProfile.isVerticalBarLayout
        setWillNotDraw(!shouldDraw)
        fillPaint.color = setColorAlphaBound(backgroundColor, (glassOpacity * 255).roundToInt())
        strokePaint.alpha = 51 // ~20% white
        invalidate()
    }

    override fun setVisibility(visibility: Int) {
        if (hotseatEnabled) {
            super.setVisibility(visibility)
        }
    }

    override fun draw(canvas: Canvas) {
        if (backgroundEnable) {
            drawBackground(canvas)
        }
        super.draw(canvas)
    }

    private fun drawBackground(canvas: Canvas) {
        val adjustmentX = left.toFloat() + translationX
        val adjustmentY = top.toFloat() + translationY
        val pill = dockStyle == DockStyle.FLOATING_PILL
        val horizontalInset = if (pill) dpToPx(16f) else 0f
        val verticalInset = if (pill) dpToPx(8f) else 0f
        val corner = if (pill) {
            (height.toFloat() / 2f).coerceAtLeast(dpToPx(20f))
        } else radius
        drawRect.set(
            horizontalInset + adjustmentX,
            (-radius + verticalInset) + adjustmentY,
            (width.toFloat() - horizontalInset) + adjustmentX,
            (height * 2f - verticalInset) + adjustmentY
        )
        canvas.withTranslation(-adjustmentX, -adjustmentY) {
            drawRoundRect(drawRect, corner, corner, fillPaint)
            val inset = strokePaint.strokeWidth / 2f
            drawRect.inset(inset, inset)
            drawRoundRect(drawRect, (corner - inset).coerceAtLeast(0f), (corner - inset).coerceAtLeast(0f), strokePaint)
            drawRect.inset(-inset, -inset)
        }
    }

    override fun setAlpha(alpha: Float) {
        shortcutsAndWidgets.alpha = alpha
    }

    override fun getAlpha(): Float {
        if (shortcutsAndWidgets == null) return 1f
        return shortcutsAndWidgets.alpha
    }
}
