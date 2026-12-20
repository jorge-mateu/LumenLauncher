/*
 * Lumen Launcher
 * Copyright (C) 2026 Jorge Mateu
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.lumen.launcher

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import com.lumen.launcher.data.TileArt
import com.lumen.launcher.data.intent
import com.lumen.launcher.domain.AppEntry

/** What a key press does to the [DockBar]. */
enum class BarAction { NONE, OPEN, CLOSE, HOME }

/** The dock as the home screen last drew it; null until the launcher has drawn once in this process. */
@Volatile internal var shownDock: Pair<List<AppEntry>, Map<String, TileArt>>? = null

/**
 * The dock alone, sliding up from the bottom over the app on screen (as Home does on LG's webOS):
 * switching apps without leaving the one that is playing. It is a window of the accessibility
 * service, so the app underneath stays resumed. Draws what the home screen already holds in
 * memory: no disk read, no app query.
 */
class DockBar(private val service: AccessibilityService, private val open: (Intent) -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var bar: View? = null
    val shown get() = bar != null
    private val idle = Runnable { hide() }

    /** A key was pressed: the bar stays another [IDLE_MS]. */
    fun stay() {
        val panel = bar ?: return
        panel.removeCallbacks(idle)
        panel.postDelayed(idle, IDLE_MS)
    }

    fun show() {
        val (apps, art) = shownDock ?: return
        if (bar != null || apps.isEmpty()) return
        val c = ContextThemeWrapper(service, R.style.Theme_Lumen)
        val metrics = c.resources.displayMetrics
        fun dp(v: Int) = (v * metrics.density).toInt()
        val gap = dp(22)
        // The home screen's tile size, five to a screen: the cached artwork fits it exactly.
        val tileWidth = (metrics.widthPixels - 2 * dp(54) - 4 * gap) / 5
        val tileHeight = tileWidth * 173 / 306
        val row = LinearLayout(c).apply {
            clipChildren = false
            clipToPadding = false
            setPadding(dp(54), dp(40), dp(54), dp(32)) // room for the focused tile's growth and the scrim's fade
        }
        apps.forEachIndexed { i, app ->
            val tile = FrameLayout(c).apply {
                isFocusable = true
                contentDescription = app.label
                setBackgroundResource(R.drawable.tile_bg)
                foreground = c.getDrawable(R.drawable.tile_focus)
                showArt(app, art[app.packageName], nameInside = true)
                onFocusChangeListener = scaleOnFocus(1.15f) // as on the home screen
                setOnClickListener {
                    hide()
                    runCatching { app.intent() }.onSuccess(open)
                }
            }
            row.addView(tile, LinearLayout.LayoutParams(tileWidth, tileHeight).apply { if (i > 0) marginStart = gap })
        }
        val height = tileHeight + dp(40) + dp(32)
        val panel = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            // A scrim, not a panel: tiles stay readable over any picture and the app shows through above.
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xCC000000.toInt(), 0x00000000))
            addView(row, WRAP_CONTENT, WRAP_CONTENT)
            translationY = height.toFloat()
        }
        val params = WindowManager.LayoutParams(
            MATCH_PARENT,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // NOT_TOUCH_MODAL: a pointer (air mouse) still reaches the app above the bar.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
            title = "Lumen dock bar"
        }
        // The service may be on its way out (unbinding): no window then, rather than a crash inside its key callback.
        if (runCatching { wm.addView(panel, params) }.isFailure) return
        bar = panel
        row.getChildAt(0).requestFocus()
        stay()
        panel.animate().translationY(0f).setDuration(SLIDE_MS).setInterpolator(easeOut).start()
    }

    fun hide() {
        val panel = bar ?: return
        bar = null
        panel.removeCallbacks(idle)
        panel.animate().translationY(panel.height.toFloat()).setDuration(SLIDE_MS).setInterpolator(easeOut)
            .withEndAction { runCatching { wm.removeView(panel) } }.start()
    }

    /** Takes the bar away at once, with no animation: the service is being unbound. */
    fun dismiss() {
        val panel = bar ?: return
        bar = null
        panel.removeCallbacks(idle)
        runCatching { wm.removeViewImmediate(panel) }
    }

    private companion object {
        const val SLIDE_MS = 200L
        const val IDLE_MS = 30_000L // left alone this long, the bar goes away by itself
    }
}
