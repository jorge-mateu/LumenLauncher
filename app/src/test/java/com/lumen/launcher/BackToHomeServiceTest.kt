package com.lumen.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackToHomeServiceTest {
    private val tv = "com.sony.dtv.tvx"
    private fun home(pressedIn: String = tv, nowIn: String = tv, reaction: Long = 0, otherKey: Long = 0) =
        BackToHomeService.shouldGoHome(pressedIn, nowIn, pressedAt = 10_000, lastReaction = reaction, lastOtherKey = otherKey)

    @Test
    fun goesHomeOnlyWhenADeadEndAppIgnoredBack() {
        assertTrue(home())
        val airScreen = "com.ionitech.airscreen"
        assertFalse("app reacted", home(pressedIn = airScreen, nowIn = airScreen, reaction = 10_100))
        assertTrue("TCL live TV shows its info bar on every Back", home(pressedIn = "com.tcl.tv", nowIn = "com.tcl.tv", reaction = 10_100))
        assertFalse("app left on its own", home(nowIn = "com.lumen.launcher"))
        assertFalse("other apps handle Back", home(pressedIn = "com.netflix.ninja", nowIn = "com.netflix.ninja"))
    }

    @Test
    fun backRightAfterUsingABannerOrMenuOnlyClosesIt() {
        assertFalse("pressed OK 2 s ago", home(otherKey = 8_000))
        assertTrue("last key 6 s ago", home(otherKey = 4_000))
    }

    @Test
    fun findsTheServiceInTheEnabledListInEitherForm() {
        val pkg = "com.lumen.launcher"
        val cls = "com.lumen.launcher.BackToHomeService"
        assertTrue(BackToHomeService.isListed("a.b/a.b.S:$pkg/$cls", pkg, cls))
        assertTrue(BackToHomeService.isListed("$pkg/.BackToHomeService", pkg, cls))
        assertFalse(BackToHomeService.isListed("", pkg, cls))
        assertFalse(BackToHomeService.isListed(null, pkg, cls))
        assertFalse(BackToHomeService.isListed("com.overdevs.at4k/com.overdevs.at4k.Hra", pkg, cls))
        assertEquals("a.b/a.b.S", BackToHomeService.withoutService("a.b/a.b.S:$pkg/$cls", pkg, cls))
        assertEquals("a.b/a.b.S", BackToHomeService.withoutService("$pkg/.BackToHomeService:a.b/a.b.S", pkg, cls))
        assertEquals("", BackToHomeService.withoutService("$pkg/$cls", pkg, cls))
        assertEquals("", BackToHomeService.withoutService(null, pkg, cls))
    }

    @Test
    fun addingKeepsOtherServices() {
        assertEquals("x/y", BackToHomeService.withService(null, "x/y"))
        assertEquals("a/b:x/y", BackToHomeService.withService("a/b", "x/y"))
    }

    @Test
    fun replacesOnlyTheFireTvHomeScreen() {
        assertTrue(BackToHomeService.isFireTvHome("com.amazon.tv.launcher.ui.HomeActivity_vNext"))
        assertFalse("search and other launcher screens stay", BackToHomeService.isFireTvHome("com.amazon.tv.launcher.ui.SearchActivity"))
        assertFalse(BackToHomeService.isFireTvHome(null))
    }

    @Test
    fun goingHomeAtTheEdges() {
        assertTrue("last key exactly MENU_MS ago", home(otherKey = 5_000))
        assertFalse("1 ms short of MENU_MS", home(otherKey = 5_001))
        val airScreen = "com.ionitech.airscreen"
        assertTrue("reaction before the press", home(pressedIn = airScreen, nowIn = airScreen, reaction = 9_999))
        assertFalse("reaction at the press itself", home(pressedIn = airScreen, nowIn = airScreen, reaction = 10_000))
        assertFalse("no window known", BackToHomeService.shouldGoHome(null, null, 10_000, 0, 0))
    }

    @Test
    fun homeOverAnAppOpensTheDockBarAndBackOrHomeCloseIt() {
        val s = BackToHomeService
        val home = 3
        val back = 4
        fun act(key: Int, barShown: Boolean = false, launcherShown: Boolean = false, hasDock: Boolean = true) =
            s.barAction(key, barShown, launcherShown, hasDock)
        assertEquals(BarAction.OPEN, act(home))
        assertEquals("already on the home screen", BarAction.NONE, act(home, launcherShown = true))
        assertEquals("nothing pinned: plain Home", BarAction.NONE, act(home, hasDock = false))
        assertEquals("Back belongs to the app", BarAction.NONE, act(back))
        assertEquals(BarAction.CLOSE, act(back, barShown = true))
        assertEquals("second Home goes to the full home screen", BarAction.HOME, act(home, barShown = true))
        assertEquals("arrows and OK go to the bar's own window", BarAction.NONE, act(21, barShown = true))
    }

    @Test
    fun shortFormOnlyForClassesInsideThePackageAndEmptyEntriesAreDropped() {
        assertFalse(BackToHomeService.isListed("x.y/.S", "x.y", "other.S"))
        assertTrue(BackToHomeService.isListed("x.y/other.S", "x.y", "other.S"))
        assertEquals("a/b:c/d", BackToHomeService.withoutService("a/b::c/d", "x.y", "x.y.S"))
        assertEquals("x/y", BackToHomeService.withService("", "x/y"))
    }
}
