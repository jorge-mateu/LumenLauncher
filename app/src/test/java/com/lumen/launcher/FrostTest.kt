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
import io.kotest.matchers.ints.shouldBeInRange
import io.kotest.matchers.shouldBe

class FrostTest :
    FunSpec({
        val width = 16
        val fade = 10
        val pixels = frostPixels(width, 30, fade)
        fun alpha(row: Int) = pixels[row * width] ushr 24

        test("the frost is clear at its top edge and reaches full density where the fade ends") {
            alpha(0) shouldBe 0
            (1..fade).forEach { alpha(it) shouldBeInRange alpha(it - 1)..FROST_ALPHA }
            (fade until 30).forEach { alpha(it) shouldBe FROST_ALPHA }
        }

        test("the grain stays within its range and is the same on every show") {
            pixels.forEach { (it shr 16 and 0xFF) shouldBeInRange FROST_GREY - FROST_GRAIN..FROST_GREY + FROST_GRAIN }
            pixels.map { it shr 16 and 0xFF }.distinct().size shouldBe 2 * FROST_GRAIN + 1
            frostPixels(width, 30, fade).toList() shouldBe pixels.toList()
        }
    })
