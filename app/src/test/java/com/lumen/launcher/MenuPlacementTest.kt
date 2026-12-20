package com.lumen.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class MenuPlacementTest {
    // A 1920×1080 screen, a 600×400 menu, 40 px gap and 64 px margin.
    private fun place(start: Int, end: Int, top: Int) =
        placeBeside(start, end, top, w = 600, h = 400, screenW = 1920, screenH = 1080, gap = 40, margin = 64)

    @Test
    fun opensRightOfTheTileWhenThereIsRoom() {
        assertEquals(400 + 40 to 200, place(start = 100, end = 400, top = 200))
    }

    @Test
    fun opensLeftOfATileInTheLastColumn() {
        assertEquals(1500 - 40 - 600 to 200, place(start = 1500, end = 1800, top = 200))
    }

    @Test
    fun staysOnScreenNearTheBottomAndTop() {
        assertEquals(1080 - 64 - 400, place(start = 100, end = 400, top = 900).second)
        assertEquals(64, place(start = 100, end = 400, top = 10).second)
    }

    @Test
    fun aMenuTallerThanTheScreenStartsAtTheTopMargin() {
        val top = placeBeside(100, 400, 500, w = 600, h = 2000, screenW = 1920, screenH = 1080, gap = 40, margin = 64).second
        assertEquals(64, top)
    }

    @Test
    fun aMenuThatFitsExactlyStillOpensRight() {
        val lastFit = 1920 - 64 - 600 - 40
        assertEquals(lastFit + 40, place(start = lastFit - 300, end = lastFit, top = 200).first)
        assertEquals(lastFit - 299 - 40 - 600, place(start = lastFit - 299, end = lastFit + 1, top = 200).first)
    }
}
