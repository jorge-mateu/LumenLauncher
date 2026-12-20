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

/**
 * [packageName] is the stable key; TV inputs use "input:<id>" and set [iconRes]. [launch] is the
 * launch intent in its URI form, so this layer needs nothing from Android.
 */
data class AppEntry(val label: String, val packageName: String, val launch: String, val iconRes: Int = 0) {
    val isInput get() = packageName.startsWith(INPUT_PREFIX)
}

const val INPUT_PREFIX = "input:"

/** What the device offers to launch. */
interface AppRepository {
    /** Every launchable app except this launcher, plus the TV inputs. */
    fun installed(): List<AppEntry>

    /** Physical inputs (HDMI, AV...); empty on devices without a TV input service. */
    fun inputs(): List<AppEntry>
}

/** What the user chose: the dock, the hidden apps and the arrangement made by moving tiles. */
interface Choices {
    fun favorites(): Set<String>

    fun hidden(): Set<String>

    /** Package keys in display order. */
    fun order(): List<String>

    fun toggleFavorite(key: String)

    fun toggleHidden(key: String)

    fun reorder(keys: List<String>)
}

/** False on devices with no HDMI/AV inputs (a stick), where the sources button has nothing to offer. Hidden input tiles count. */
fun hasInputs(apps: List<AppEntry>, hidden: Set<String>) = apps.any { it.isInput } || hidden.any { it.startsWith(INPUT_PREFIX) }

/**
 * Favorites (the dock) first, the rest second; [hidden] apps are left out. Apps the user has moved follow [order];
 * the others come after, sorted by label with TV inputs last.
 */
fun splitApps(apps: List<AppEntry>, favorites: Set<String>, order: List<String> = emptyList(), hidden: Set<String> = emptySet()): Pair<List<AppEntry>, List<AppEntry>> {
    val position = order.withIndex().associate { it.value to it.index }
    return apps
        .filter { it.packageName !in hidden }
        .sortedWith(compareBy({ position[it.packageName] ?: Int.MAX_VALUE }, { it.isInput }, { it.label.lowercase() }))
        .partition { it.packageName in favorites }
}

/** The home screen's content: [hidden] is sorted by label, for the "show again" menu. */
data class Home(val dock: List<AppEntry>, val grid: List<AppEntry>, val hidden: List<AppEntry>, val hasInputs: Boolean)

/** Lays the given apps out by the user's choices as they are at the moment of the call. */
class ArrangeHome(private val choices: Choices) {
    operator fun invoke(apps: List<AppEntry>): Home {
        val hidden = choices.hidden()
        val (dock, grid) = splitApps(apps, choices.favorites(), choices.order(), hidden)
        return Home(dock, grid, apps.filter { it.packageName in hidden }.sortedBy { it.label.lowercase() }, hasInputs(apps, hidden))
    }
}
