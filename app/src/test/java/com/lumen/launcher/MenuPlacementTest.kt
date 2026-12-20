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

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

// A 1920×1080 screen, a 600×400 menu, 40 px gap and 64 px margin.
private fun place(start: Int, end: Int, top: Int) = placeBeside(start, end, top, w = 600, h = 400, screenW = 1920, screenH = 1080, gap = 40, margin = 64)

class MenuPlacementTest :
    FunSpec({
        test("opens right of the tile when there is room") {
            place(start = 100, end = 400, top = 200) shouldBe (400 + 40 to 200)
        }

        test("opens left of a tile in the last column") {
            place(start = 1500, end = 1800, top = 200) shouldBe (1500 - 40 - 600 to 200)
        }

        test("stays on screen near the bottom and top") {
            place(start = 100, end = 400, top = 900).second shouldBe 1080 - 64 - 400
            place(start = 100, end = 400, top = 10).second shouldBe 64
        }

        test("a menu taller than the screen starts at the top margin") {
            placeBeside(100, 400, 500, w = 600, h = 2000, screenW = 1920, screenH = 1080, gap = 40, margin = 64).second shouldBe 64
        }

        test("a menu that fits exactly still opens right") {
            val lastFit = 1920 - 64 - 600 - 40
            place(start = lastFit - 300, end = lastFit, top = 200).first shouldBe lastFit + 40
            place(start = lastFit - 299, end = lastFit + 1, top = 200).first shouldBe lastFit - 299 - 40 - 600
        }
    })
