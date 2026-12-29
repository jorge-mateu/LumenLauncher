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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityEvent
import com.lumen.launcher.data.PrefsChoices
import com.lumen.launcher.data.TileStore
import com.lumen.launcher.domain.ArrangeHome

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

    // Null on the other builds: they have no Amazon home screen to replace.
    private val fireTv = if (FIRE_TV) FireTvHome(this, handler, ::fireTvHome, { bar.hide() }, { foreground }) else null

    private fun fireTvHome() {
        when (barAction(KeyEvent.KEYCODE_HOME, bar.shown, launcherShown, !shownDock?.first.isNullOrEmpty())) {
            BarAction.OPEN -> {
                barOver = foreground
                bar.show(SystemClock.uptimeMillis())
            }
            else -> fullHome.run()
        }
    }

    // Fire OS: the Home action would only be dropped and logged like the key, so start the launcher itself.
    private fun goHome() {
        if (FIRE_TV) startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) else performGlobalAction(GLOBAL_ACTION_HOME)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val pkg = e.packageName?.toString() ?: return
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (bar.shown) {
                if (pkg == packageName && e.className != MainActivity::class.java.name) return // the bar's own window
                if (pkg != barOver) bar.hide() // another app or the home screen came up by other means
            }
            foreground = pkg
            if (fireTv?.onWindow(pkg, e.className) == true) return
        }
        if (pkg == foreground) lastReaction = e.eventTime
    }

    override fun onKeyEvent(e: KeyEvent): Boolean {
        // Every build: Fire OS never sends Home here; there the press comes from its log (FireTvHome).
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
        fireTv?.start()
        remember(this, wanted = true)
    }

    override fun onUnbind(intent: Intent?): Boolean {
        handler.removeCallbacks(fullHome)
        fireTv?.stop()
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

        const val DOCK_LOAD_MS = 3000L

        // The system has this service bound.
        @Volatile var connected = false

        /** Puts the device to sleep, as its power button does; null while the service is not bound. */
        @Volatile var sleep: (() -> Unit)? = null

        // Set by MainActivity: window events can't tell hidden from shown.
        @Volatile var launcherShown = false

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
