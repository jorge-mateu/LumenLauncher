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

private fun app(label: String, pkg: String) = AppEntry(label, pkg, "intent:#Intent;end")

private fun List<AppEntry>.keys() = map { it.packageName }

class SplitAppsTest :
    FunSpec({
        test("favorites go to the dock and both lists sort by label") {
            val apps = listOf(app("vlc", "p.vlc"), app("Kodi", "p.kodi"), app("Apple TV", "p.atv"))

            val (dock, rest) = splitApps(apps, setOf("p.vlc"))

            dock.keys() shouldBe listOf("p.vlc")
            rest.keys() shouldBe listOf("p.atv", "p.kodi")
        }

        test("the sources button shows only where there are inputs") {
            val hdmi = AppEntry("HDMI 1", "input:hdmi1", "intent:x", 1)
            hasInputs(listOf(app("Kodi", "p.kodi")), setOf("p.vlc")) shouldBe false // a stick
            hasInputs(listOf(app("Kodi", "p.kodi"), hdmi), emptySet()) shouldBe true
            hasInputs(listOf(app("Kodi", "p.kodi")), setOf("input:hdmi1")) shouldBe true // TV with its HDMI tile hidden
        }

        test("hidden apps leave both dock and grid") {
            val apps = listOf(app("Kodi", "p.kodi"), app("VLC", "p.vlc"), app("Apple TV", "p.atv"))

            val (dock, rest) = splitApps(apps, setOf("p.vlc", "p.kodi"), hidden = setOf("p.vlc", "p.atv"))

            dock.keys() shouldBe listOf("p.kodi")
            rest.keys() shouldBe emptyList()
        }

        test("moved apps follow the saved order and new apps go last") {
            val apps = listOf(app("Apple TV", "p.atv"), app("Kodi", "p.kodi"), app("VLC", "p.vlc"), app("Arte", "p.new"))

            val (_, rest) = splitApps(apps, emptySet(), order = listOf("p.vlc", "p.atv", "p.kodi"))

            rest.keys() shouldBe listOf("p.vlc", "p.atv", "p.kodi", "p.new")
        }

        test("inputs go after apps unless the user moved them, and labels sort ignoring case") {
            val av = AppEntry("AV", "input:av", "intent:x", 1)
            val apps = listOf(av, app("vlc", "p.vlc"), app("Kodi", "p.kodi"))

            splitApps(apps, emptySet()).second.keys() shouldBe listOf("p.kodi", "p.vlc", "input:av")
            splitApps(apps, emptySet(), order = listOf("input:av")).second.keys() shouldBe listOf("input:av", "p.kodi", "p.vlc")
        }
    })
