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
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.drawable.BitmapDrawable
import android.os.SystemClock
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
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
/**
 * The bar's frosted background as [width]x[height] ARGB pixels, top row first: a cool dark grey whose
 * brightness varies a little from pixel to pixel (the grain), clear at the top edge and easing to
 * 84% opaque over the first [fade] rows.
 */
internal fun frostPixels(width: Int, height: Int, fade: Int): IntArray {
    val random = java.util.Random(7) // fixed seed: the same grain on every show
    return IntArray(width * height) { i ->
        val t = ((i / width) / fade.toFloat()).coerceAtMost(1f)
        val alpha = (FROST_ALPHA * t * t * (3 - 2 * t)).toInt() // smoothstep: no visible line where the fade ends
        val grey = FROST_GREY + random.nextInt(2 * FROST_GRAIN + 1) - FROST_GRAIN
        (alpha shl 24) or (grey shl 16) or (grey shl 8) or (grey + 4)
    }
}

internal const val FROST_ALPHA = 0xD6
internal const val FROST_GREY = 0x26
internal const val FROST_GRAIN = 5

@Volatile internal var shownDock: Pair<List<AppEntry>, Map<String, TileArt>>? = null

/**
 * The dock alone, sliding up from the bottom over the app on screen (as Home does on LG's webOS):
 * switching apps without leaving the one that is playing. It is a window of the accessibility
 * service, so the app underneath stays resumed. Draws what the home screen already holds in
 * memory: no disk read, no app query.
 */
class DockBar(private val service: AccessibilityService, private val open: (Intent) -> Unit) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private var bar: HorizontalScrollView? = null
    val shown get() = bar != null
    private val idle = Runnable { hide() }

    @Volatile private var frost: Bitmap? = null // kept for the service's life (about 0.3 MB)

    private val metrics get() = service.resources.displayMetrics
    private fun dp(v: Int) = (v * metrics.density).toInt()

    // The home screen's tile size, five to a screen: the cached artwork fits it exactly.
    private val tileWidth get() = (metrics.widthPixels - 2 * dp(54) - 4 * dp(22)) / 5
    private val tileHeight get() = tileWidth * 173 / 306
    private val height get() = tileHeight + dp(40) + dp(32)

    /** Builds the frosted background before the first Home press needs it, off the main thread. */
    fun warmUp() = Thread { frost(height, dp(40)) }.start()

    private fun frost(height: Int, fade: Int) = frost?.takeIf { it.height == height }
        ?: Bitmap.createBitmap(frostPixels(FROST_WIDTH, height, fade), FROST_WIDTH, height, Bitmap.Config.ARGB_8888).also { frost = it }

    /** A key was pressed: the bar stays another [IDLE_MS]. */
    fun stay() {
        val panel = bar ?: return
        panel.removeCallbacks(idle)
        panel.postDelayed(idle, IDLE_MS)
    }

    /** [keyAt]: when Home was pressed, in `uptimeMillis` (SurfaceFlinger's clock: scripts/bar-bench.sh times the first frame from it). */
    fun show(keyAt: Long) {
        val (apps, art) = shownDock ?: return
        if (bar != null || apps.isEmpty()) return
        val start = SystemClock.elapsedRealtime()
        val waited = SystemClock.uptimeMillis() - keyAt
        val c = ContextThemeWrapper(service, R.style.Theme_Lumen)
        val gap = dp(22)
        val tileWidth = tileWidth
        val tileHeight = tileHeight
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
        val height = height
        val panel = HorizontalScrollView(c).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            // Frosted like Control Centre: an even, milky grey with fine grain, dense behind the tiles.
            // shortcut: grain, not a blur of the app. An overlay cannot blur the window under it before
            // Android 12 (these TVs run 9 and 11); there, FLAG_BLUR_BEHIND with blurBehindRadius is the upgrade.
            background = BitmapDrawable(c.resources, frost(height, dp(40))).apply {
                setTileModeXY(Shader.TileMode.REPEAT, Shader.TileMode.CLAMP)
            }
            addView(row, WRAP_CONTENT, WRAP_CONTENT)
            translationY = height.toFloat()
        }
        val params = WindowManager.LayoutParams(
            MATCH_PARENT,
            height,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            // NOT_FOCUSABLE: the app under the bar keeps the window focus (TCL's live TV put its channel
            // banner up on losing it); the service hands the remote's keys to [key]. A pointer (air
            // mouse) still reaches the tiles, and the app above the bar.
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.BOTTOM
            title = "Lumen dock bar"
        }
        // The service may be on its way out (unbinding): no window then, rather than a crash inside its key callback.
        if (runCatching { wm.addView(panel, params) }.isFailure) return
        bar = panel
        row.getChildAt(0).requestFocusFromTouch() // FromTouch: also right after a pointer was used
        // bar_ms: show() alone. wait_ms: Home pressed -> show() began.
        Log.i("Lumen", "BENCH bar_ms=${SystemClock.elapsedRealtime() - start} wait_ms=$waited tiles=${apps.size} key_at=$keyAt")
        stay()
        panel.animate().translationY(0f).setDuration(SLIDE_MS).setInterpolator(easeOut).start()
    }

    /** A key while the bar is shown: arrows move along the tiles, OK opens one. True when the bar took the key. */
    fun key(e: KeyEvent): Boolean {
        val row = bar?.getChildAt(0) as? LinearLayout ?: return false
        val down = e.action == KeyEvent.ACTION_DOWN

        // Past either end there is no child: the focus stays where it is.
        fun move(step: Int) = row.getChildAt(row.indexOfChild(row.focusedChild) + step)?.requestFocusFromTouch()
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> if (down) move(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> if (down) move(1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (!down) row.focusedChild?.performClick()
        }
        // Up and down are taken too, or live TV under the bar would change channel.
        return e.keyCode in BAR_KEYS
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
        val BAR_KEYS = setOf(
            KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT,
            KeyEvent.KEYCODE_DPAD_UP,
            KeyEvent.KEYCODE_DPAD_DOWN,
            KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_ENTER,
        )
        const val FROST_WIDTH = 256 // the strip repeats sideways; wide enough that the grain shows no pattern
        const val IDLE_MS = 30_000L // left alone this long, the bar goes away by itself
    }
}
