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
import android.content.Intent
import android.content.pm.ResolveInfo
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import com.lumen.launcher.R
import com.lumen.launcher.domain.AppEntry
import com.lumen.launcher.domain.AppRepository
import com.lumen.launcher.domain.INPUT_PREFIX
import java.util.concurrent.CompletableFuture
import java.util.stream.Collectors

/** The launch intent, back from its URI form. Throws on a URI that is not one of ours. */
fun AppEntry.intent(): Intent = Intent.parseUri(launch, Intent.URI_INTENT_SCHEME)

private fun Intent.asLaunch() = toUri(Intent.URI_INTENT_SCHEME)

/** The apps and TV inputs as the system lists them now. */
class InstalledApps(private val context: Context) : AppRepository {
    override fun installed(): List<AppEntry> {
        // TV inputs come from a different system service: query them alongside the apps.
        // Common pool: this join must not wait behind the caller's own executor.
        val inputs = CompletableFuture.supplyAsync(::inputs)
        return apps() + inputs.join()
    }

    /** Every launchable app except this launcher; the TV (leanback) entry wins over the phone one. */
    private fun apps(): List<AppEntry> {
        val pm = context.packageManager
        val byPackage = LinkedHashMap<String, Pair<String, ResolveInfo>>()
        for (category in listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)) {
            val query = Intent(Intent.ACTION_MAIN).addCategory(category)
            for (info in pm.queryIntentActivities(query, 0)) {
                val pkg = info.activityInfo.packageName
                if (pkg == context.packageName || pkg in byPackage) continue
                byPackage[pkg] = category to info
            }
        }
        // Labels come from each app's resources: the slow part, so resolve them concurrently.
        return byPackage.entries.parallelStream().map { (pkg, found) ->
            val (category, info) = found
            val launch = Intent(Intent.ACTION_MAIN)
                .addCategory(category)
                .setClassName(pkg, info.activityInfo.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
            AppEntry(info.loadLabel(pm).toString(), pkg, launch.asLaunch())
        }.collect(Collectors.toList())
    }

    override fun inputs(): List<AppEntry> {
        val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
        return runCatching {
            manager.tvInputList
                .filter { it.isPassthroughInput && it.parentId == null && !it.isHidden(context) }
                .map {
                    val label = (it.loadCustomLabel(context) ?: it.loadLabel(context)).toString()
                    val view = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(it.id))
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    val icon = if (it.type == TvInputInfo.TYPE_HDMI) R.drawable.ic_input else R.drawable.ic_input_av
                    AppEntry(label, INPUT_PREFIX + it.id, view.asLaunch(), icon)
                }
        }.getOrDefault(emptyList())
    }
}
