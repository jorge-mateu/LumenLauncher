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

package com.lumen.launcher.data

import android.content.Context
import android.content.SharedPreferences
import com.lumen.launcher.domain.Choices

/** The user's choices, each in its own preferences file of [store]. */
class PrefsChoices(store: Context) : Choices {
    private val favoritePrefs = store.getSharedPreferences("favorites", Context.MODE_PRIVATE)
    private val hiddenPrefs = store.getSharedPreferences("hidden", Context.MODE_PRIVATE)
    private val orderPrefs = store.getSharedPreferences("order", Context.MODE_PRIVATE)

    override fun favorites() = favoritePrefs.keys()

    override fun hidden() = hiddenPrefs.keys()

    override fun order(): List<String> = orderPrefs.getString(ORDER, null)?.split('\n').orEmpty()

    override fun toggleFavorite(key: String) = favoritePrefs.toggle(key)

    override fun toggleHidden(key: String) = hiddenPrefs.toggle(key)

    override fun reorder(keys: List<String>) = orderPrefs.edit().putString(ORDER, keys.joinToString("\n")).apply()

    private fun SharedPreferences.keys(): Set<String> = getStringSet(PACKAGES, emptySet()).orEmpty().toSet()

    private fun SharedPreferences.toggle(key: String) {
        val set = keys().toMutableSet()
        if (!set.add(key)) set.remove(key)
        edit().putStringSet(PACKAGES, set).apply()
    }

    private companion object {
        const val PACKAGES = "packages"
        const val ORDER = "keys"
    }
}
