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
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private fun app(label: String, pkg: String) = AppEntry(label, pkg, "intent:x")

class TileStyleTest :
    FunSpec({
        test("inputs and utility apps get their own artwork but ordinary apps keep their banner") {
            styleFor(AppEntry("HDMI 1", "input:hdmi1", "intent:x", R.drawable.ic_input))?.glyph shouldBe R.drawable.ic_input
            styleFor(app("Timer", "com.sony.dtv.timers"))?.glyph shouldBe R.drawable.ic_timer
            styleFor(app("Netflix", "com.netflix.ninja")) shouldBe null
        }

        test("every utility app gets its own glyph and an input keeps its icon") {
            styleFor(app("TV", "com.sony.dtv.tvx"))?.glyph shouldBe R.drawable.ic_tv
            styleFor(app("Guide", "com.sony.dtv.programguide"))?.glyph shouldBe R.drawable.ic_guide
            styleFor(app("Recordings", "com.sony.dtv.titlelist"))?.glyph shouldBe R.drawable.ic_recordings
            styleFor(app("Mirroring", "com.sony.dtv.screenmirroring"))?.glyph shouldBe R.drawable.ic_mirroring
            // An input whose id happens to say "timer" is still an input.
            styleFor(AppEntry("HDMI", "input:timer", "intent:x", R.drawable.ic_input))?.glyph shouldBe R.drawable.ic_input
        }
    })
