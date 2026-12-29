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
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import com.lumen.launcher.data.PrefsChoices
import com.lumen.launcher.data.TileStore
import com.lumen.launcher.domain.ArrangeHome

enum class HomePress { SHORT, LONG }

/**
 * Some apps ignore Back when there is nothing left to close (Sony and TCL live TV, AirScreen), leaving the
 * user stuck. Back always reaches the app first; this presses Home only when the app showed no
 * window change within [WAIT_MS] and the user was not just using a banner or menu.
 * Reads key codes and package names of window events only, never screen content.
 */
class BackToHomeService : AccessibilityService() {
    private val handler = Handler(Looper.getMainLooper())
    private var foreground: String? = null
    private var lastReaction = 0L
    private var lastOtherKey = 0L
    private val barHolder = lazy {
        DockBar(this) { runCatching { startActivity(Intent(it).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }
    private val bar by barHolder
    private var barOver: String? = null // the app the dock bar was opened over
    private var homeHeld = false // Home is still down from the press that opened the bar
    private val fullHome = Runnable {
        homeHeld = false // also the way out if that press's release never arrives
        bar.hide()
        goHome()
    }

    /**
     * Fire OS never hands Home to this service (its accessibility layer keeps the key from apps
     * Amazon did not sign) and always opens Amazon's home screen. With Amazon's own "restrict remote
     * buttons" setting on, its key policy drops Home and only logs the press: this reads that log
     * and does what Home does on the other TVs. Needs READ_LOGS and WRITE_SECURE_SETTINGS, both
     * granted by scripts/install.sh; without them nothing changes.
     * The same setting drops the remote's app buttons, so those are opened from the log too.
     * shortcut: it also drops the voice button, and starting Alexa needs a permission only Amazon's apps get; no upgrade known.
     */
    @Volatile private var homeLog: Process? = null

    @Volatile private var watching = false

    // Fire OS's setup app writes the setting back to 0 during boot: put it back while the log is being read.
    private val keepRestricted = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            if (watching && Settings.Global.getInt(contentResolver, FIRE_TV_RESTRICT_KEYS, 0) != 1) restrictFireTvHome(true)
        }
    }

    private fun watchFireTvHome() {
        if (listOf(Manifest.permission.READ_LOGS, Manifest.permission.WRITE_SECURE_SETTINGS).any { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }) return
        watching = true
        contentResolver.registerContentObserver(Settings.Global.getUriFor(FIRE_TV_RESTRICT_KEYS), false, keepRestricted)
        val keyUid = runCatching { packageManager.getApplicationInfo(FIRE_TV_KEY_LOGGER, 0).uid }.getOrNull()
        Thread {
            // Again if logcat dies while the service is bound: with the setting on and nobody reading, Home would do nothing.
            while (watching) {
                val log =
                    runCatching {
                        Runtime.getRuntime().exec(arrayOf("logcat", "-v", "uid", "-T", "1", "-s", "FireTVKeyPolicyManager:I", "$FIRE_TV_KEY_TAG:I", "ActivityManager:I"))
                    }.getOrNull()
                        ?: break
                homeLog = log
                if (!watching) { // unbound while logcat was starting: nobody would stop this one
                    log.destroy()
                    break
                }
                restrictFireTvHome(true)
                runCatching {
                    log.inputStream.bufferedReader().forEachLine { line ->
                        // Any app can log these tags and texts; only lines written by Fire OS itself count.
                        when (fireTvLogUid(line)) {
                            android.os.Process.SYSTEM_UID -> when (fireTvHomePress(line)) {
                                HomePress.SHORT -> handler.post(::fireTvHome)
                                HomePress.LONG -> handler.post(::fireTvHomeMenu)
                                null -> if (isFireTvHomeStart(line)) handler.post { if (!amazonHomeWanted) hideAmazonHome() }
                            }
                            keyUid -> FIRE_TV_APP_KEYS[fireTvAppKey(line)]?.let { pkg -> handler.post { openApp(pkg) } }
                        }
                    }
                }
                log.destroy()
                if (watching) Thread.sleep(1000)
            }
            // Not reading any more (unbound, or no logcat): Home must work the stock way again.
            watching = false // or keepRestricted would put the setting straight back
            restrictFireTvHome(false)
        }.start()
    }

    private fun openApp(pkg: String) {
        val intent = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg) ?: return // not installed
        bar.hide()
        runCatching { startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }

    private fun restrictFireTvHome(on: Boolean) = runCatching { Settings.Global.putInt(contentResolver, FIRE_TV_RESTRICT_KEYS, if (on) 1 else 0) }

    private fun fireTvHome() {
        when (barAction(KeyEvent.KEYCODE_HOME, bar.shown, launcherShown, !shownDock?.first.isNullOrEmpty())) {
            BarAction.OPEN -> {
                barOver = foreground
                bar.show(SystemClock.uptimeMillis())
            }
            else -> fullHome.run()
        }
    }

    /**
     * Home held: Amazon's own menu only opens for apps that hold a permission of the system, so the
     * launcher shows one of its own with the same entries (MainActivity.showHomeMenu).
     */
    private fun fireTvHomeMenu() {
        bar.hide()
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(EXTRA_HOME_MENU, true))
    }

    // Fire OS: the Home action would only be dropped and logged like the key, so start the launcher itself.
    private fun goHome() {
        if (FIRE_TV) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else performGlobalAction(GLOBAL_ACTION_HOME)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        // Fire OS ignores the chosen home app and protects its own launcher from being disabled, so
        // Home always shows Amazon's home screen. Replace it with this launcher as soon as it appears.
        // Android still holds the start back about 5 s after a Home press (its app-switch guard), and
        // Fire OS handles Home before accessibility services see the key, so this cannot be faster.
        // The shell user is exempt, but Fire OS 7.6 refuses adb connections from the TV itself (even
        // to its LAN address, even with an allowed key), so Wolf Launcher Manager's adb start is out.
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (bar.shown) {
                if (pkg == packageName && e.className != MainActivity::class.java.name) return // the bar's own window
                if (pkg != barOver) bar.hide() // another app or the home screen came up by other means
            }
            foreground = pkg
        }
        if (FIRE_TV && e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (isFireTvHome(e.className) && !amazonHomeWanted) {
                hideAmazonHome()
                return
            }
            // This launcher is in front again; a moment more, so its first frame is under the curtain, not Amazon's.
            if (curtain != null && pkg == packageName && e.className == MainActivity::class.java.name) {
                handler.removeCallbacks(dropCurtain)
                handler.postDelayed(dropCurtain, 100)
            }
        }
        if (pkg == foreground) lastReaction = e.eventTime
    }

    // A second Home press while the first start is held back runs that start underneath Amazon's
    // home: this launcher sends a window event but stays hidden, and Amazon's home, already in
    // front, sends none. So keep asking until this launcher is really resumed, unless the user
    // opened something else meanwhile.
    private val replaceFireTvHome = object : Runnable {
        override fun run() {
            // Asleep nothing resumes, so this would ask every second all night; the start already made is enough,
            // and Amazon's window showing up on waking starts it again.
            val asleep = !getSystemService(PowerManager::class.java).isInteractive
            if (asleep || launcherShown || foreground != FIRE_TV_LAUNCHER && foreground != packageName) {
                handler.removeCallbacks(dropCurtain)
                dropCurtain.run()
                return
            }
            startActivity(Intent(this@BackToHomeService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            handler.postDelayed(this, 1000)
        }
    }

    // Fire OS still opens Amazon's home screen by itself (ten minutes into sleep, or with nothing else
    // to show). A black window hides it from the moment its start is logged, or its window appears,
    // until this launcher is back in front; never longer than CURTAIN_MS.
    private var curtain: View? = null
    private val dropCurtain = Runnable {
        curtain?.let { runCatching { getSystemService(WindowManager::class.java).removeViewImmediate(it) } }
        curtain = null
    }

    private fun hideAmazonHome() {
        if (curtain == null) {
            val black = View(this).apply { setBackgroundColor(Color.BLACK) }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.OPAQUE,
            ).apply { title = "Lumen curtain" }
            if (runCatching { getSystemService(WindowManager::class.java).addView(black, params) }.isSuccess) curtain = black
        }
        handler.removeCallbacks(dropCurtain)
        handler.postDelayed(dropCurtain, CURTAIN_MS)
        handler.removeCallbacks(replaceFireTvHome)
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        handler.postDelayed(replaceFireTvHome, 1000) // asks again until this launcher is really shown
    }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        // Every build: Fire OS never sends Home here; there the press comes from its log (watchFireTvHome).
        bar.stay()
        // The press that opened the bar: its repeats do nothing and its release only ends the hold.
        if (homeHeld && e.keyCode == KeyEvent.KEYCODE_HOME) {
            if (e.action == KeyEvent.ACTION_UP) {
                homeHeld = false
                handler.removeCallbacks(fullHome)
            }
            return true
        }
        val action = barAction(e.keyCode, bar.shown, launcherShown, !shownDock?.first.isNullOrEmpty())
        // Both halves of the key are taken. The bar opens on the press (waiting for the release cost
        // the time the button is held); held on, Home goes to the full home screen. A timer, not key
        // repeats: the system adds those after services have seen the key. Closing stays on the release.
        if (action == BarAction.OPEN) {
            if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
                barOver = foreground
                bar.show(e.eventTime)
                homeHeld = true
                handler.postDelayed(fullHome, ViewConfiguration.getLongPressTimeout().toLong())
            }
        } else if (e.action == KeyEvent.ACTION_UP) {
            when (action) {
                BarAction.CLOSE -> bar.hide()
                BarAction.HOME -> fullHome.run()
                else -> Unit
            }
        }
        if (action != BarAction.NONE) return true
        // The remote's Apps button: Android TV hands it only to the system launcher, which is
        // disabled, so it did nothing. Open this launcher instead, from any app.
        if (e.keyCode == KeyEvent.KEYCODE_ALL_APPS) {
            if (e.action == KeyEvent.ACTION_UP) goHome()
            return true
        }
        // Sony remote's Google Play button (BUTTON_8) opens Prime Video instead, as the user chose.
        // Sony only: other brands may use BUTTON_8 for something else.
        if (SONY && e.keyCode == KeyEvent.KEYCODE_BUTTON_8) {
            val prime = packageManager.getLeanbackLaunchIntentForPackage(PRIME_VIDEO) ?: return false // not installed: Play Store as before
            if (e.action == KeyEvent.ACTION_UP) startActivity(prime.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return true
        }
        if (bar.shown) return bar.key(e) // the bar's window has no focus: its keys come through here; the rest (volume) go on
        val pkg = foreground
        if (pkg !in DEAD_ENDS) return false
        if (e.keyCode != KeyEvent.KEYCODE_BACK) {
            if (e.action == KeyEvent.ACTION_DOWN) lastOtherKey = e.downTime
            return false
        }
        if (e.action != KeyEvent.ACTION_UP) return false
        val pressedAt = e.downTime // reactions on key-down count too
        val otherKeyAt = lastOtherKey
        lastOtherKey = 0 // so a second Back in a row goes home
        handler.postDelayed({
            if (shouldGoHome(pkg, foreground, pressedAt, lastReaction, otherKeyAt)) {
                Log.i("Lumen", "back ignored by $pkg, going home")
                goHome()
            }
        }, WAIT_MS)
        return false
    }

    override fun onInterrupt() {}

    // Turning the service off in Settings unbinds it first; a force-stop kills the process with no
    // callback. So "wanted" stays true only when the user did not switch it off themselves.
    /**
     * The bar draws the dock the home screen holds in memory. In a process where that screen has not
     * been shown yet (restarted after an update, or killed for memory), Home would find no dock and
     * skip the bar: this reads it from the home screen's saved snapshot instead.
     */
    private fun loadDock() {
        if (shownDock != null) return
        val store = createDeviceProtectedStorageContext()
        // Width 0: only read here, and the snapshot names its artwork files itself.
        val tiles = TileStore(this, store, 0) { app -> styleFor(app)?.let { crispGlyph(it.glyph) } }
        val (apps, art) = tiles.readSnapshot() ?: return
        val dock = ArrangeHome(PrefsChoices(store))(apps).dock
        if (shownDock == null) shownDock = dock to dock.mapNotNull { app -> art[app.packageName]?.let { app.packageName to it } }.toMap()
    }

    override fun onServiceConnected() {
        connected = true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) sleep = { performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN) }
        bar.warmUp()
        // Later, so that at boot it does not compete with the home screen, which fills the dock itself.
        handler.postDelayed({ Thread(::loadDock).start() }, DOCK_LOAD_MS)
        if (FIRE_TV) watchFireTvHome()
        remember(this, wanted = true)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        handler.removeCallbacks(replaceFireTvHome) // no more window events would stop it
        handler.removeCallbacks(fullHome)
        handler.removeCallbacks(dropCurtain)
        dropCurtain.run()
        if (FIRE_TV) {
            val wasWatching = watching
            watching = false
            contentResolver.unregisterContentObserver(keepRestricted)
            homeLog?.destroy() // ends the reader
            if (wasWatching) restrictFireTvHome(false) // here too: the process may be killed before the reader thread gets to it
        }
        homeHeld = false
        if (barHolder.isInitialized()) bar.dismiss() // its window and its 30 s timer belong to this binding
        connected = false
        sleep = null
        remember(this, wanted = false)
        return super.onUnbind(intent)
    }

    companion object {
        private fun prefs(c: Context) = c.createDeviceProtectedStorageContext().getSharedPreferences("back_service", Context.MODE_PRIVATE)

        // commit, not apply: after an unbind the process may be killed straight away.
        private fun remember(c: Context, wanted: Boolean) {
            prefs(c).edit().putBoolean("wanted", wanted).commit()
        }

        /**
         * Android removes an app's accessibility service from the enabled list when the app is
         * force-stopped. If the user had it on and did not switch it off, put it back. Needs
         * WRITE_SECURE_SETTINGS, which only adb can grant (scripts/install.sh); without it, nothing.
         *
         * [rebind], a few seconds after the launcher started: the service can also stay listed and
         * never be bound again (Android 11 after two force-stops in a row, "Crashed services" in
         * `dumpsys accessibility`). Taking it off the list and putting it back binds it. Blocks
         * for [REBIND_GAP_MS]: call it on a thread of its own.
         */
        fun restoreAfterForceStop(c: Context, rebind: Boolean = false) {
            if (!prefs(c).getBoolean("wanted", false)) return
            if (c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) != PackageManager.PERMISSION_GRANTED) return
            val key = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            val cls = BackToHomeService::class.java.name
            var enabled = Settings.Secure.getString(c.contentResolver, key)
            if (isListed(enabled, c.packageName, cls)) {
                if (!rebind || connected) return
                enabled = withoutService(enabled, c.packageName, cls)
                Settings.Secure.putString(c.contentResolver, key, enabled)
                Thread.sleep(REBIND_GAP_MS) // written back at once, the system saw no change and left it unbound
                // Read again: a service switched on or off during the wait must not be undone.
                enabled = withoutService(Settings.Secure.getString(c.contentResolver, key), c.packageName, cls)
            }
            Settings.Secure.putString(c.contentResolver, key, withService(enabled, "${c.packageName}/$cls"))
            Settings.Secure.putInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            Log.i("Lumen", "back service was off after a force-stop (rebind=$rebind), switched it back on")
        }

        /** The setting is "pkg/cls:pkg/.cls:..." and accepts both the full and the short class form. */
        fun isListed(enabled: String?, pkg: String, cls: String) = enabled.orEmpty().split(':').any {
            it == "$pkg/$cls" || (cls.startsWith("$pkg.") && it == "$pkg/${cls.removePrefix(pkg)}")
        }

        fun withoutService(enabled: String?, pkg: String, cls: String) =
            enabled.orEmpty().split(':').filter { it.isNotEmpty() && !isListed(it, pkg, cls) }.joinToString(":")

        fun withService(enabled: String?, service: String) = if (enabled.isNullOrEmpty()) service else "$enabled:$service"

        // Only the home screen: search and other screens of the Amazon launcher keep working.
        fun isFireTvHome(cls: CharSequence?) = cls?.startsWith("$FIRE_TV_LAUNCHER.ui.HomeActivity") == true
        const val FIRE_TV_LAUNCHER = "com.amazon.tv.launcher"
        const val FIRE_TV_RESTRICT_KEYS = "com.amazon.tv.oobe.RESTRICT_REMOTE_BUTTONS"

        const val CURTAIN_MS = 3000L
        const val DOCK_LOAD_MS = 3000L

        /** Activity manager's log line for a start of Amazon's home screen: about 0.3 s before it is drawn. */
        // Only the system's own start (uid 1000): Amazon's settings app opens the same screen from its uid for its settings tab, which stays.
        fun isFireTvHomeStart(line: String) = "START u0 " in line && "cmp=$FIRE_TV_LAUNCHER/.ui.HomeActivity" in line && line.endsWith("from uid 1000")

        const val FIRE_TV_KEY_LOGGER = "com.amazon.tv.devicecontrol"

        /** Who wrote a `logcat -v uid` line: the third field, which logcat fills in and an app cannot forge. */
        fun fireTvLogUid(line: String) = line.trim().split(Regex(" +"), 4).getOrNull(2)?.toIntOrNull()

        const val FIRE_TV_KEY_TAG = "com_amazon_devicecont.." // as logged: the tag is cut short by its writer

        // shortcut: what this stick's remote opened on 2026-12-29 (Amazon sends the mapping from its servers and offers no way to read it); other remotes need their own table.
        val FIRE_TV_APP_KEYS = mapOf(
            290 to "com.netflix.ninja",
            291 to "com.amazon.firebat", // Prime Video
            292 to "com.disney.disneyplus",
            296 to "com.amazon.bueller.music",
        )

        /** The key code of a remote app button going down in Fire OS's key log ("Received Key name: APP_KEY_1, code: 290, action: 0"), or null. */
        fun fireTvAppKey(line: String) = line.takeIf { it.endsWith(", action: 0") && "Received Key name: APP_KEY_" in it }
            ?.substringAfter(", code: ")?.substringBefore(',')?.toIntOrNull()

        /** A line of Fire OS's key policy log: which Home press it dropped, or null for anything else. */
        fun fireTvHomePress(line: String) = when {
            line.endsWith("won't process home key") -> HomePress.SHORT
            line.endsWith("won't process long home press") -> HomePress.LONG
            else -> null
        }

        // The system has this service bound.
        @Volatile var connected = false

        /** Puts the device to sleep, as its power button does; null while the service is not bound. */
        @Volatile var sleep: (() -> Unit)? = null

        const val EXTRA_HOME_MENU = "home_menu"

        // Set by MainActivity: window events can't tell hidden from shown.
        @Volatile var launcherShown = false

        // Set by MainActivity when the user opens Amazon's launcher from here, cleared on return.
        @Volatile var amazonHomeWanted = false

        const val WAIT_MS = 500L
        const val REBIND_GAP_MS = 1000L
        const val PRIME_VIDEO = "com.amazon.amazonvideo.livingroom"

        // Recent keys are the sign that Back is closing a banner or menu. A channel banner stays about 5 s.
        const val MENU_MS = 5000L

        // Live TV apps where Back never leaves. Their window changes say nothing: Sony's sends none,
        // TCL's answers every Back with its info bar. So only recent keys count there.
        val LIVE_TV = setOf("com.sony.dtv.tvx", "com.tcl.tv")
        val DEAD_ENDS = LIVE_TV + "com.ionitech.airscreen"

        /**
         * What a key does to the dock bar: Home over an app opens it (when the dock holds anything
         * and has been drawn), Back closes it, and Home again goes on to the full home screen (as
         * does holding the Home that opened it: see [onKeyEvent]).
         */
        fun barAction(keyCode: Int, barShown: Boolean, launcherShown: Boolean, hasDock: Boolean) = when {
            barShown && keyCode == KeyEvent.KEYCODE_BACK -> BarAction.CLOSE
            barShown && keyCode == KeyEvent.KEYCODE_HOME -> BarAction.HOME
            !barShown && keyCode == KeyEvent.KEYCODE_HOME && !launcherShown && hasDock -> BarAction.OPEN
            else -> BarAction.NONE
        }

        fun shouldGoHome(pressedIn: String?, nowIn: String?, pressedAt: Long, lastReaction: Long, lastOtherKey: Long) = pressedIn == nowIn &&
            pressedIn in DEAD_ENDS &&
            (pressedIn in LIVE_TV || lastReaction < pressedAt) &&
            pressedAt - lastOtherKey >= MENU_MS
    }
}
