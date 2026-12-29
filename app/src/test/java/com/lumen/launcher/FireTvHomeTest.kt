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

class FireTvHomeTest :
    FunSpec({
        test("replaces only the Fire TV home screen") {
            FireTvHome.isAmazonHome("com.amazon.tv.launcher.ui.HomeActivity_vNext") shouldBe true
            withClue("search and other launcher screens stay") {
                FireTvHome.isAmazonHome("com.amazon.tv.launcher.ui.SearchActivity") shouldBe false
            }
            FireTvHome.isAmazonHome(null) shouldBe false
        }

        test("Fire OS logs the Home presses it drops") {
            val log = "12-29 01:31:43.758 I/FireTVKeyPolicyManager(  531): block remote keys setting is enabled, won't process "
            FireTvHome.homePress(log + "home key") shouldBe HomePress.SHORT
            FireTvHome.homePress(log + "long home press") shouldBe HomePress.LONG
            FireTvHome.homePress(log + "search key") shouldBe null
            val key = "12-29 01:45:00.313  1403  2066 I com_amazon_devicecont..: Received Key name: "
            FireTvHome.appKey(key + "APP_KEY_1, code: 290, action: 0") shouldBe 290
            withClue("the release") { FireTvHome.appKey(key + "APP_KEY_1, code: 290, action: 1") shouldBe null }
            FireTvHome.appKey(key + "DPAD_DOWN, code: 20, action: 0") shouldBe null
            FireTvHome.logUid("12-29 02:13:22.878  1000   528   547 I ActivityManager: START u0 {} from uid 1000") shouldBe 1000
            withClue("an app forging the system's line") {
                val forged = "12-29 02:13:22.878 10099  4242  4242 I ActivityManager: 1000 528 547 I ActivityManager: START u0 {} from uid 1000"
                FireTvHome.logUid(forged) shouldBe 10099
            }
            FireTvHome.logUid("--------- beginning of main") shouldBe null
            val start = "12-29 01:54:14.297 I/ActivityManager(  521): START u0 {act=android.intent.action.MAIN cat=[android.intent.category.HOME] flg=0x10000000 cmp="
            FireTvHome.isAmazonHomeStart(start + "com.amazon.tv.launcher/.ui.HomeActivity_vNext (has extras)} from uid 1000") shouldBe true
            withClue("Amazon's settings menu stays") {
                FireTvHome.isAmazonHomeStart(start + "com.amazon.tv.launcher/.ui.MainSettingsActivity} from uid 10218") shouldBe
                    false
            }
            withClue("Amazon's settings tab, opened by its settings app") {
                FireTvHome.isAmazonHomeStart(
                    start + "com.amazon.tv.launcher/.ui.HomeActivity_vNext (has extras)} from uid 10064",
                ) shouldBe
                    false
            }
            FireTvHome.isAmazonHomeStart("12-29 01:54:14.626 I/ActivityManager(  521): Displayed com.amazon.tv.launcher/.ui.HomeActivity_vNext: +315ms") shouldBe
                false
        }
    })
