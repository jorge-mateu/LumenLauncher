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

import android.animation.ObjectAnimator
import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import android.view.animation.DecelerateInterpolator
import android.widget.ScrollView

/**
 * Home screen scroller. The stock ScrollView jumps the minimum distance that reveals the
 * focused view; this one glides, keeps the top section whole and centres grid rows.
 */
class HomeScrollView(context: Context, attrs: AttributeSet?) : ScrollView(context, attrs) {
    private var animator: ObjectAnimator? = null
    private val rect = Rect()

    // We place the focused row ourselves, so the built-in adjustment must do nothing.
    override fun computeScrollDeltaToGetChildRectOnScreen(rect: Rect) = 0

    override fun requestChildFocus(child: View, focused: View) {
        super.requestChildFocus(child, focused)
        if (focused.isLaidOut) {
            glideTo(targetFor(focused))
            return
        }
        // A tile that was just rebuilt has no position yet: wait for layout, then place it
        // without animating so the screen does not appear to jump away and back.
        focused.addOnLayoutChangeListener(object : OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                v.removeOnLayoutChangeListener(this)
                if (!v.isFocused) return
                animator?.cancel()
                scrollY = targetFor(v)
            }
        })
    }

    private fun targetFor(focused: View): Int {
        val content = getChildAt(0) ?: return 0
        val grid = findViewById<View>(R.id.rows) ?: return 0
        focused.getDrawingRect(rect)
        offsetDescendantRectToMyCoords(focused, rect) // content coordinates, unaffected by scrollY
        if (rect.top < grid.top) return 0 // header and dock always show together
        val max = (content.height - height).coerceAtLeast(0)
        return (rect.centerY() - height / 2).coerceIn(0, max)
    }

    private fun glideTo(target: Int) {
        animator?.cancel()
        if (target == scrollY) return
        animator = ObjectAnimator.ofInt(this, "scrollY", scrollY, target).apply {
            duration = 320
            interpolator = DecelerateInterpolator(1.8f)
            start()
        }
    }
}
