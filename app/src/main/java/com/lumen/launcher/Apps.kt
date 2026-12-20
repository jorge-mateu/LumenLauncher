package com.lumen.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.ResolveInfo
import android.media.tv.TvContract
import android.media.tv.TvInputInfo
import android.media.tv.TvInputManager
import java.util.stream.Collectors

/** [packageName] is the stable key; TV inputs use "input:<id>" and set [iconRes]. */
data class AppEntry(val label: String, val packageName: String, val intent: Intent, val iconRes: Int = 0) {
    val isInput get() = packageName.startsWith(INPUT_PREFIX)
}

private const val INPUT_PREFIX = "input:"

/** Every launchable app except this launcher; the TV (leanback) entry wins over the phone one. */
fun loadApps(context: Context): List<AppEntry> {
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
        AppEntry(info.loadLabel(pm).toString(), pkg, launch)
    }.collect(Collectors.toList())
}

/** Physical inputs (HDMI, AV...) as tiles; empty on devices without a TV input service. */
fun loadInputs(context: Context): List<AppEntry> {
    val manager = context.getSystemService(Context.TV_INPUT_SERVICE) as? TvInputManager ?: return emptyList()
    return runCatching {
        manager.tvInputList
            .filter { it.isPassthroughInput && it.parentId == null && !it.isHidden(context) }
            .map {
                val label = (it.loadCustomLabel(context) ?: it.loadLabel(context)).toString()
                val view = Intent(Intent.ACTION_VIEW, TvContract.buildChannelUriForPassthroughInput(it.id))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val icon = if (it.type == TvInputInfo.TYPE_HDMI) R.drawable.ic_input else R.drawable.ic_input_av
                AppEntry(label, INPUT_PREFIX + it.id, view, icon)
            }
    }.getOrDefault(emptyList())
}

/** False on devices with no HDMI/AV inputs (a stick), where the sources button has nothing to offer. Hidden input tiles count. */
fun hasInputs(apps: List<AppEntry>, hidden: Set<String>) = apps.any { it.isInput } || hidden.any { it.startsWith(INPUT_PREFIX) }

/**
 * Favorites (the dock) first, the rest second; [hidden] apps are left out. Apps the user has moved follow [order];
 * the others come after, sorted by label with TV inputs last.
 */
fun splitApps(
    apps: List<AppEntry>,
    favorites: Set<String>,
    order: List<String> = emptyList(),
    hidden: Set<String> = emptySet(),
): Pair<List<AppEntry>, List<AppEntry>> {
    val position = order.withIndex().associate { it.value to it.index }
    return apps
        .filter { it.packageName !in hidden }
        .sortedWith(compareBy({ position[it.packageName] ?: Int.MAX_VALUE }, { it.isInput }, { it.label.lowercase() }))
        .partition { it.packageName in favorites }
}

/** The arrangement the user made by moving tiles: package keys in display order. */
class AppOrder(context: Context) {
    private val prefs = context.getSharedPreferences("order", Context.MODE_PRIVATE)

    fun get(): List<String> = prefs.getString(KEY, null)?.split('\n').orEmpty()

    fun set(keys: List<String>) = prefs.edit().putString(KEY, keys.joinToString("\n")).apply()

    private companion object {
        const val KEY = "keys"
    }
}

/** A saved set of package keys: "favorites" (the dock) or "hidden". */
class PackageSet(context: Context, name: String) {
    private val prefs = context.getSharedPreferences(name, Context.MODE_PRIVATE)

    fun get(): Set<String> = prefs.getStringSet(KEY, emptySet()).orEmpty().toSet()

    /** Returns true when the package was added. */
    fun toggle(packageName: String): Boolean {
        val set = get().toMutableSet()
        val added = set.add(packageName)
        if (!added) set.remove(packageName)
        prefs.edit().putStringSet(KEY, set).apply()
        return added
    }

    private companion object {
        const val KEY = "packages"
    }
}
