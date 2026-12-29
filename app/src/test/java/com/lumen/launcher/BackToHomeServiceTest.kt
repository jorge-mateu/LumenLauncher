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

import io.kotest.assertions.withClue
import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

private const val TV = "com.sony.dtv.tvx"
private const val AIR_SCREEN = "com.ionitech.airscreen"

private fun home(pressedIn: String = TV, nowIn: String = TV, reaction: Long = 0, otherKey: Long = 0) =
    BackToHomeService.shouldGoHome(pressedIn, nowIn, pressedAt = 10_000, lastReaction = reaction, lastOtherKey = otherKey)

class BackToHomeServiceTest :
    FunSpec({
        test("goes home only when a dead-end app ignored Back") {
            home() shouldBe true
            withClue("app reacted") { home(pressedIn = AIR_SCREEN, nowIn = AIR_SCREEN, reaction = 10_100) shouldBe false }
            withClue("TCL live TV shows its info bar on every Back") {
                home(pressedIn = "com.tcl.tv", nowIn = "com.tcl.tv", reaction = 10_100) shouldBe true
            }
            withClue("app left on its own") { home(nowIn = "com.lumen.launcher") shouldBe false }
            withClue("other apps handle Back") { home(pressedIn = "com.netflix.ninja", nowIn = "com.netflix.ninja") shouldBe false }
        }

        test("Back right after using a banner or menu only closes it") {
            withClue("pressed OK 2 s ago") { home(otherKey = 8_000) shouldBe false }
            withClue("last key 6 s ago") { home(otherKey = 4_000) shouldBe true }
        }

        test("finds the service in the enabled list in either form") {
            val pkg = "com.lumen.launcher"
            val cls = "com.lumen.launcher.BackToHomeService"
            BackToHomeService.isListed("a.b/a.b.S:$pkg/$cls", pkg, cls) shouldBe true
            BackToHomeService.isListed("$pkg/.BackToHomeService", pkg, cls) shouldBe true
            BackToHomeService.isListed("", pkg, cls) shouldBe false
            BackToHomeService.isListed(null, pkg, cls) shouldBe false
            BackToHomeService.isListed("com.overdevs.at4k/com.overdevs.at4k.Hra", pkg, cls) shouldBe false
            BackToHomeService.withoutService("a.b/a.b.S:$pkg/$cls", pkg, cls) shouldBe "a.b/a.b.S"
            BackToHomeService.withoutService("$pkg/.BackToHomeService:a.b/a.b.S", pkg, cls) shouldBe "a.b/a.b.S"
            BackToHomeService.withoutService("$pkg/$cls", pkg, cls) shouldBe ""
            BackToHomeService.withoutService(null, pkg, cls) shouldBe ""
        }

        test("adding keeps other services") {
            BackToHomeService.withService(null, "x/y") shouldBe "x/y"
            BackToHomeService.withService("a/b", "x/y") shouldBe "a/b:x/y"
        }

        test("replaces only the Fire TV home screen") {
            BackToHomeService.isFireTvHome("com.amazon.tv.launcher.ui.HomeActivity_vNext") shouldBe true
            withClue("search and other launcher screens stay") {
                BackToHomeService.isFireTvHome("com.amazon.tv.launcher.ui.SearchActivity") shouldBe false
            }
            BackToHomeService.isFireTvHome(null) shouldBe false
        }

        test("going home at the edges") {
            withClue("last key exactly MENU_MS ago") { home(otherKey = 5_000) shouldBe true }
            withClue("1 ms short of MENU_MS") { home(otherKey = 5_001) shouldBe false }
            withClue("reaction before the press") { home(pressedIn = AIR_SCREEN, nowIn = AIR_SCREEN, reaction = 9_999) shouldBe true }
            withClue("reaction at the press itself") { home(pressedIn = AIR_SCREEN, nowIn = AIR_SCREEN, reaction = 10_000) shouldBe false }
            withClue("no window known") { BackToHomeService.shouldGoHome(null, null, 10_000, 0, 0) shouldBe false }
        }

        test("Home over an app opens the dock bar, and Back or Home close it") {
            val home = 3
            val back = 4
            fun act(key: Int, barShown: Boolean = false, launcherShown: Boolean = false, hasDock: Boolean = true) =
                BackToHomeService.barAction(key, barShown, launcherShown, hasDock)
            act(home) shouldBe BarAction.OPEN
            withClue("already on the home screen") { act(home, launcherShown = true) shouldBe BarAction.NONE }
            withClue("nothing pinned: plain Home") { act(home, hasDock = false) shouldBe BarAction.NONE }
            withClue("Back belongs to the app") { act(back) shouldBe BarAction.NONE }
            act(back, barShown = true) shouldBe BarAction.CLOSE
            withClue("second Home goes to the full home screen") { act(home, barShown = true) shouldBe BarAction.HOME }
            withClue("arrows and OK go to the bar's own window") { act(21, barShown = true) shouldBe BarAction.NONE }
        }

        test("short form only for classes inside the package, and empty entries are dropped") {
            BackToHomeService.isListed("x.y/.S", "x.y", "other.S") shouldBe false
            BackToHomeService.isListed("x.y/other.S", "x.y", "other.S") shouldBe true
            BackToHomeService.withoutService("a/b::c/d", "x.y", "x.y.S") shouldBe "a/b:c/d"
            BackToHomeService.withService("", "x/y") shouldBe "x/y"
        }

        test("Fire OS logs the Home presses it drops") {
            val log = "12-29 01:31:43.758 I/FireTVKeyPolicyManager(  531): block remote keys setting is enabled, won't process "
            BackToHomeService.fireTvHomePress(log + "home key") shouldBe HomePress.SHORT
            BackToHomeService.fireTvHomePress(log + "long home press") shouldBe HomePress.LONG
            BackToHomeService.fireTvHomePress(log + "search key") shouldBe null
            val key = "12-29 01:45:00.313  1403  2066 I com_amazon_devicecont..: Received Key name: "
            BackToHomeService.fireTvAppKey(key + "APP_KEY_1, code: 290, action: 0") shouldBe 290
            withClue("the release") { BackToHomeService.fireTvAppKey(key + "APP_KEY_1, code: 290, action: 1") shouldBe null }
            BackToHomeService.fireTvAppKey(key + "DPAD_DOWN, code: 20, action: 0") shouldBe null
            BackToHomeService.fireTvLogUid("12-29 02:13:22.878  1000   528   547 I ActivityManager: START u0 {} from uid 1000") shouldBe 1000
            withClue("an app forging the system's line") {
                val forged = "12-29 02:13:22.878 10099  4242  4242 I ActivityManager: 1000 528 547 I ActivityManager: START u0 {} from uid 1000"
                BackToHomeService.fireTvLogUid(forged) shouldBe 10099
            }
            BackToHomeService.fireTvLogUid("--------- beginning of main") shouldBe null
            val start = "12-29 01:54:14.297 I/ActivityManager(  521): START u0 {act=android.intent.action.MAIN cat=[android.intent.category.HOME] flg=0x10000000 cmp="
            BackToHomeService.isFireTvHomeStart(start + "com.amazon.tv.launcher/.ui.HomeActivity_vNext (has extras)} from uid 1000") shouldBe true
            withClue("Amazon's settings menu stays") {
                BackToHomeService.isFireTvHomeStart(start + "com.amazon.tv.launcher/.ui.MainSettingsActivity} from uid 10218") shouldBe
                    false
            }
            withClue("Amazon's settings tab, opened by its settings app") {
                BackToHomeService.isFireTvHomeStart(
                    start + "com.amazon.tv.launcher/.ui.HomeActivity_vNext (has extras)} from uid 10064",
                ) shouldBe
                    false
            }
            BackToHomeService.isFireTvHomeStart("12-29 01:54:14.626 I/ActivityManager(  521): Displayed com.amazon.tv.launcher/.ui.HomeActivity_vNext: +315ms") shouldBe
                false
        }
    })
