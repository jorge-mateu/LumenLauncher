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

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.PowerManager
import android.provider.Settings
import android.view.View
import android.view.WindowManager

enum class HomePress { SHORT, LONG }

/**
 * Home on Fire OS, for [BackToHomeService].
 *
 * Fire OS never hands Home to an accessibility service (it keeps the key from apps
 * Amazon did not sign) and always opens Amazon's home screen. With Amazon's own "restrict remote
 * buttons" setting on, its key policy drops Home and only logs the press: this reads that log
 * and does what Home does on the other TVs. Needs READ_LOGS and WRITE_SECURE_SETTINGS, both
 * granted by scripts/install.sh; without them nothing changes.
 * The same setting drops the remote's app buttons, so those are opened from the log too.
 * shortcut: it also drops the voice button, and starting Alexa needs a permission only Amazon's apps get; no upgrade known.
 *
 * All of it runs on [handler]'s thread, except reading the log.
 */
class FireTvHome(
    private val service: AccessibilityService,
    private val handler: Handler,
    private val onHome: () -> Unit,
    private val hideBar: () -> Unit,
    private val foreground: () -> String?,
) {
    @Volatile private var homeLog: Process? = null

    @Volatile private var watching = false

    // Fire OS's setup app writes the setting back to 0 during boot: put it back while the log is being read.
    private val keepRestricted = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            if (watching && Settings.Global.getInt(service.contentResolver, RESTRICT_KEYS, 0) != 1) restrictHome(true)
        }
    }

    fun start() {
        val needed = listOf(Manifest.permission.READ_LOGS, Manifest.permission.WRITE_SECURE_SETTINGS)
        if (needed.any { service.checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) return
        watching = true
        service.contentResolver.registerContentObserver(Settings.Global.getUriFor(RESTRICT_KEYS), false, keepRestricted)
        val keyUid = runCatching { service.packageManager.getApplicationInfo(KEY_LOGGER, 0).uid }.getOrNull()
        Thread { watch(keyUid) }.start()
    }

    fun stop() {
        handler.removeCallbacks(replaceAmazonHome) // no more window events would stop it
        handler.removeCallbacks(dropCurtain)
        dropCurtain.run()
        val wasWatching = watching
        watching = false
        service.contentResolver.unregisterContentObserver(keepRestricted)
        homeLog?.destroy() // ends the reader
        if (wasWatching) restrictHome(false) // here too: the process may be killed before the reader thread gets to it
    }

    private fun watch(keyUid: Int?) {
        // Again if logcat dies while the service is bound: with the setting on and nobody reading, Home would do nothing.
        while (watching) {
            val log =
                runCatching {
                    Runtime.getRuntime().exec(arrayOf("logcat", "-v", "uid", "-T", "1", "-s", "FireTVKeyPolicyManager:I", "$KEY_TAG:I", "ActivityManager:I"))
                }.getOrNull()
                    ?: break
            homeLog = log
            if (watching) { // or unbound while logcat was starting: nobody else would stop this one
                restrictHome(true)
                runCatching { log.inputStream.bufferedReader().forEachLine { onLogLine(it, keyUid) } }
            }
            log.destroy()
            if (watching) Thread.sleep(1000)
        }
        // Not reading any more (unbound, or no logcat): Home must work the stock way again.
        watching = false // or keepRestricted would put the setting straight back
        restrictHome(false)
    }

    // Any app can log these tags and texts; only lines written by Fire OS itself count.
    private fun onLogLine(line: String, keyUid: Int?) {
        when (logUid(line)) {
            android.os.Process.SYSTEM_UID -> when (homePress(line)) {
                HomePress.SHORT -> handler.post(onHome)
                HomePress.LONG -> handler.post(::openMenu)
                null -> if (isAmazonHomeStart(line)) handler.post { if (!amazonHomeWanted) hideAmazonHome() }
            }
            keyUid -> APP_KEYS[appKey(line)]?.let { pkg -> handler.post { openApp(pkg) } }
        }
    }

    private fun restrictHome(on: Boolean) = runCatching { Settings.Global.putInt(service.contentResolver, RESTRICT_KEYS, if (on) 1 else 0) }

    private fun openApp(pkg: String) {
        val apps = service.packageManager
        val intent = apps.getLeanbackLaunchIntentForPackage(pkg) ?: apps.getLaunchIntentForPackage(pkg) ?: return // not installed
        hideBar()
        runCatching { service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun launcher() = Intent(service, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /**
     * Home held: Amazon's own menu only opens for apps that hold a permission of the system, so the
     * launcher shows one of its own with the same entries (MainActivity.showHomeMenu).
     */
    private fun openMenu() {
        hideBar()
        service.startActivity(launcher().putExtra(EXTRA_HOME_MENU, true))
    }

    /**
     * A window of [pkg] came to the front. True if it was Amazon's home screen, now being replaced.
     *
     * Fire OS ignores the chosen home app and protects its own launcher from being disabled, so
     * Home always shows Amazon's home screen. Replace it with this launcher as soon as it appears.
     * Android still holds the start back about 5 s after a Home press (its app-switch guard), and
     * Fire OS handles Home before accessibility services see the key, so this cannot be faster.
     * The shell user is exempt, but Fire OS 7.6 refuses adb connections from the TV itself (even
     * to its LAN address, even with an allowed key), so Wolf Launcher Manager's adb start is out.
     */
    fun onWindow(pkg: String, cls: CharSequence?): Boolean {
        if (isAmazonHome(cls) && !amazonHomeWanted) {
            hideAmazonHome()
            return true
        }
        // This launcher is in front again; a moment more, so its first frame is under the curtain, not Amazon's.
        if (curtain != null && pkg == service.packageName && cls == MainActivity::class.java.name) {
            handler.removeCallbacks(dropCurtain)
            handler.postDelayed(dropCurtain, 100)
        }
        return false
    }

    // A second Home press while the first start is held back runs that start underneath Amazon's
    // home: this launcher sends a window event but stays hidden, and Amazon's home, already in
    // front, sends none. So keep asking until this launcher is really resumed, unless the user
    // opened something else meanwhile.
    private val replaceAmazonHome = object : Runnable {
        override fun run() {
            // Asleep nothing resumes, so this would ask every second all night; the start already made is enough,
            // and Amazon's window showing up on waking starts it again.
            val asleep = !service.getSystemService(PowerManager::class.java).isInteractive
            val elsewhere = foreground().let { it != AMAZON_LAUNCHER && it != service.packageName }
            if (asleep || BackToHomeService.launcherShown || elsewhere) {
                handler.removeCallbacks(dropCurtain)
                dropCurtain.run()
                return
            }
            service.startActivity(launcher())
            handler.postDelayed(this, 1000)
        }
    }

    // Fire OS still opens Amazon's home screen by itself (ten minutes into sleep, or with nothing else
    // to show). A black window hides it from the moment its start is logged, or its window appears,
    // until this launcher is back in front; never longer than CURTAIN_MS.
    private var curtain: View? = null
    private val dropCurtain = Runnable {
        curtain?.let { runCatching { service.getSystemService(WindowManager::class.java).removeViewImmediate(it) } }
        curtain = null
    }

    private fun hideAmazonHome() {
        if (curtain == null) {
            val black = View(service).apply { setBackgroundColor(Color.BLACK) }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.OPAQUE,
            ).apply { title = "Lumen curtain" }
            if (runCatching { service.getSystemService(WindowManager::class.java).addView(black, params) }.isSuccess) curtain = black
        }
        handler.removeCallbacks(dropCurtain)
        handler.postDelayed(dropCurtain, CURTAIN_MS)
        handler.removeCallbacks(replaceAmazonHome)
        service.startActivity(launcher())
        handler.postDelayed(replaceAmazonHome, 1000) // asks again until this launcher is really shown
    }

    companion object {
        const val AMAZON_LAUNCHER = "com.amazon.tv.launcher"
        const val EXTRA_HOME_MENU = "home_menu"
        private const val RESTRICT_KEYS = "com.amazon.tv.oobe.RESTRICT_REMOTE_BUTTONS"
        private const val KEY_LOGGER = "com.amazon.tv.devicecontrol"
        private const val KEY_TAG = "com_amazon_devicecont.." // as logged: the tag is cut short by its writer
        private const val CURTAIN_MS = 3000L

        // shortcut: what this stick's remote opened on 2026-12-29 (Amazon sends the mapping from its
        // servers and offers no way to read it); other remotes need their own table.
        private val APP_KEYS = mapOf(
            290 to "com.netflix.ninja",
            291 to "com.amazon.firebat", // Prime Video
            292 to "com.disney.disneyplus",
            296 to "com.amazon.bueller.music",
        )

        // Set by MainActivity when the user opens Amazon's launcher from here, cleared on return.
        @Volatile var amazonHomeWanted = false

        // Only the home screen: search and other screens of the Amazon launcher keep working.
        fun isAmazonHome(cls: CharSequence?) = cls?.startsWith("$AMAZON_LAUNCHER.ui.HomeActivity") == true

        /** Activity manager's log line for a start of Amazon's home screen: about 0.3 s before it is drawn. */
        // Only the system's own start (uid 1000): Amazon's settings app opens the same screen from its uid for its settings tab, which stays.
        fun isAmazonHomeStart(line: String) = "START u0 " in line && "cmp=$AMAZON_LAUNCHER/.ui.HomeActivity" in line && line.endsWith("from uid 1000")

        /** Who wrote a `logcat -v uid` line: the third field, which logcat fills in and an app cannot forge. */
        fun logUid(line: String) = line.trim().split(Regex(" +"), 4).getOrNull(2)?.toIntOrNull()

        /** The key code of a remote app button going down in Fire OS's key log ("Received Key name: APP_KEY_1, code: 290, action: 0"), or null. */
        fun appKey(line: String) = line.takeIf { it.endsWith(", action: 0") && "Received Key name: APP_KEY_" in it }
            ?.substringAfter(", code: ")?.substringBefore(',')?.toIntOrNull()

        /** A line of Fire OS's key policy log: which Home press it dropped, or null for anything else. */
        fun homePress(line: String) = when {
            line.endsWith("won't process home key") -> HomePress.SHORT
            line.endsWith("won't process long home press") -> HomePress.LONG
            else -> null
        }
    }
}
