package com.lumen.launcher

import android.content.Intent
import org.junit.Assert.assertEquals
import org.junit.Test

class SplitAppsTest {
    private fun app(label: String, pkg: String) = AppEntry(label, pkg, Intent())

    @Test
    fun favoritesGoToDockAndBothListsSortByLabel() {
        val apps = listOf(app("vlc", "p.vlc"), app("Kodi", "p.kodi"), app("Apple TV", "p.atv"))

        val (dock, rest) = splitApps(apps, setOf("p.vlc"))

        assertEquals(listOf("p.vlc"), dock.map { it.packageName })
        assertEquals(listOf("p.atv", "p.kodi"), rest.map { it.packageName })
    }

    @Test
    fun inputsAndUtilityAppsGetOwnArtworkButOrdinaryAppsKeepTheirBanner() {
        assertEquals(R.drawable.ic_input, styleFor(AppEntry("HDMI 1", "input:hdmi1", Intent(), R.drawable.ic_input))?.glyph)
        assertEquals(R.drawable.ic_timer, styleFor(app("Timer", "com.sony.dtv.timers"))?.glyph)
        assertEquals(null, styleFor(app("Netflix", "com.netflix.ninja")))
    }

    @Test
    fun sourcesButtonOnlyWhereThereAreInputs() {
        val hdmi = AppEntry("HDMI 1", "input:hdmi1", Intent(), R.drawable.ic_input)
        assertEquals(false, hasInputs(listOf(app("Kodi", "p.kodi")), setOf("p.vlc"))) // a stick
        assertEquals(true, hasInputs(listOf(app("Kodi", "p.kodi"), hdmi), emptySet()))
        assertEquals(true, hasInputs(listOf(app("Kodi", "p.kodi")), setOf("input:hdmi1"))) // TV with its HDMI tile hidden
    }

    @Test
    fun hiddenAppsLeaveBothDockAndGrid() {
        val apps = listOf(app("Kodi", "p.kodi"), app("VLC", "p.vlc"), app("Apple TV", "p.atv"))

        val (dock, rest) = splitApps(apps, setOf("p.vlc", "p.kodi"), hidden = setOf("p.vlc", "p.atv"))

        assertEquals(listOf("p.kodi"), dock.map { it.packageName })
        assertEquals(emptyList<String>(), rest.map { it.packageName })
    }

    @Test
    fun movedAppsFollowSavedOrderAndNewAppsGoLast() {
        val apps = listOf(app("Apple TV", "p.atv"), app("Kodi", "p.kodi"), app("VLC", "p.vlc"), app("Arte", "p.new"))

        val (_, rest) = splitApps(apps, emptySet(), order = listOf("p.vlc", "p.atv", "p.kodi"))

        assertEquals(listOf("p.vlc", "p.atv", "p.kodi", "p.new"), rest.map { it.packageName })
    }

    @Test
    fun inputsGoAfterAppsUnlessTheUserMovedThemAndLabelsSortIgnoringCase() {
        val av = AppEntry("AV", "input:av", Intent(), R.drawable.ic_input_av)
        val apps = listOf(av, app("vlc", "p.vlc"), app("Kodi", "p.kodi"))

        assertEquals(listOf("p.kodi", "p.vlc", "input:av"), splitApps(apps, emptySet()).second.map { it.packageName })
        assertEquals(
            listOf("input:av", "p.kodi", "p.vlc"),
            splitApps(apps, emptySet(), order = listOf("input:av")).second.map { it.packageName },
        )
    }

    @Test
    fun everyUtilityAppGetsItsOwnGlyphAndAnInputKeepsItsIcon() {
        assertEquals(R.drawable.ic_tv, styleFor(app("TV", "com.sony.dtv.tvx"))?.glyph)
        assertEquals(R.drawable.ic_guide, styleFor(app("Guide", "com.sony.dtv.programguide"))?.glyph)
        assertEquals(R.drawable.ic_recordings, styleFor(app("Recordings", "com.sony.dtv.titlelist"))?.glyph)
        assertEquals(R.drawable.ic_mirroring, styleFor(app("Mirroring", "com.sony.dtv.screenmirroring"))?.glyph)
        // An input whose id happens to say "timer" is still an input.
        assertEquals(R.drawable.ic_input, styleFor(AppEntry("HDMI", "input:timer", Intent(), R.drawable.ic_input))?.glyph)
    }
}
