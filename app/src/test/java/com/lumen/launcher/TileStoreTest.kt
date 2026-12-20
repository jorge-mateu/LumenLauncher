package com.lumen.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TileStoreTest {
    @Test
    fun snapshotLinesRoundTripAndLabelsLoseTabsAndNewlines() {
        val row = SnapshotRow("p.kodi", "Ko\tdi\nTV", "intent:#Intent;end", "app", "p.kodi-1-234x132.raw")
        assertEquals(row.copy(label = "Ko di TV"), SnapshotRow.parse(row.toLine()))
        assertEquals("a tile saved without art", "", SnapshotRow.parse("input:hdmi1\tHDMI 1\tintent:x\thdmi\t")?.tag)
    }

    // The reader then takes it as "no snapshot" and falls back to the full load.
    @Test
    fun aLineWithMissingFieldsIsNoRow() {
        assertNull(SnapshotRow.parse("p.kodi\tKodi"))
        assertNull(SnapshotRow.parse(""))
    }
}
