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

import com.lumen.launcher.domain.AppEntry

/**
 * Our own artwork for tiles whose stock banner clashes with the rest of the screen:
 * TV inputs and the TV maker's utility apps. A white glyph on a two-colour gradient,
 * each dark enough that the glyph keeps at least 3:1 contrast at its lightest point.
 */
class TileStyle(val glyph: Int, val top: Int, val bottom: Int)

private fun style(glyph: Int, top: Long, bottom: Long) = TileStyle(glyph, top.toInt(), bottom.toInt())

/** Null means the app keeps its own banner. Utility apps are matched by what their package name says they do. */
fun styleFor(app: AppEntry): TileStyle? {
    val pkg = app.packageName
    return when {
        app.isInput -> style(app.iconRes, 0xFF6E6E73, 0xFF3A3A3C) // graphite
        pkg == "com.sony.dtv.tvx" -> style(R.drawable.ic_tv, 0xFF1F9447, 0xFF166E33) // green: unlike the red, blue, black and orange banners beside it
        "programguide" in pkg -> style(R.drawable.ic_guide, 0xFFE0600A, 0xFFB8440A) // orange
        "titlelist" in pkg -> style(R.drawable.ic_recordings, 0xFFF0443A, 0xFFC01A14) // red
        "timer" in pkg -> style(R.drawable.ic_timer, 0xFFAF52DE, 0xFF7D2FB0) // purple
        "mirroring" in pkg -> style(R.drawable.ic_mirroring, 0xFF0E8FA6, 0xFF0A6C80) // teal
        else -> null
    }
}
