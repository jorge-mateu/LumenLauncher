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

package com.lumen.launcher.domain

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe
import io.mockk.every
import io.mockk.mockk

class ArrangeHomeTest :
    FunSpec({
        val apps = listOf(
            AppEntry("VLC", "p.vlc", "intent:x"),
            AppEntry("Kodi", "p.kodi", "intent:x"),
            AppEntry("Arte", "p.arte", "intent:x"),
            AppEntry("HDMI 1", "input:hdmi1", "intent:x", 1),
        )

        fun choices(favorites: Set<String> = emptySet(), hidden: Set<String> = emptySet(), order: List<String> = emptyList()) = mockk<Choices> {
            every { favorites() } returns favorites
            every { hidden() } returns hidden
            every { order() } returns order
        }

        test("the dock, the grid and the hidden list come from the user's choices") {
            val home = ArrangeHome(choices(favorites = setOf("p.kodi"), hidden = setOf("p.vlc", "p.arte", "input:hdmi1")))(apps)

            home.dock.map { it.packageName } shouldBe listOf("p.kodi")
            home.grid shouldBe emptyList() // the input has no tile
            home.hidden.map { it.label } shouldBe listOf("Arte", "VLC") // sorted by label; an input hidden by an earlier version is not offered back
            home.hasInputs shouldBe true
        }

        // A load that started before the user hid a tile draws after it: it must not bring the tile back.
        test("each call reads the choices again") {
            val choices = choices()
            every { choices.hidden() } returnsMany listOf(emptySet(), setOf("p.vlc"))
            val arrange = ArrangeHome(choices)

            arrange(apps).grid.map { it.packageName } shouldBe listOf("p.arte", "p.kodi", "p.vlc")
            arrange(apps).grid.map { it.packageName } shouldBe listOf("p.arte", "p.kodi")
        }
    })
