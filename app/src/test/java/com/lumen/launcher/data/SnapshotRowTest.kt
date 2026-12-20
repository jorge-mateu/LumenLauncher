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

package com.lumen.launcher.data

import io.kotest.core.spec.style.FunSpec
import io.kotest.matchers.shouldBe

class SnapshotRowTest :
    FunSpec({
        test("snapshot lines round-trip and labels lose tabs and newlines") {
            val row = SnapshotRow("p.kodi", "Ko\tdi\nTV", "intent:#Intent;end", "app", "p.kodi-1-234x132.raw")
            SnapshotRow.parse(row.toLine()) shouldBe row.copy(label = "Ko di TV")
            // A tile saved without art.
            SnapshotRow.parse("input:hdmi1\tHDMI 1\tintent:x\thdmi\t")?.tag shouldBe ""
        }

        // readLines also breaks at a lone carriage return: left in, it cut the line and lost the snapshot on every start.
        test("a carriage return in a label does not split the line") {
            val line = SnapshotRow("p.x", "Mi\rApp", "intent:x", "app", "icon").toLine()
            line.lines().size shouldBe 1
            SnapshotRow.parse(line)?.label shouldBe "Mi App"
        }

        // The reader then takes it as "no snapshot" and falls back to the full load.
        test("a line with missing fields is no row") {
            SnapshotRow.parse("p.kodi\tKodi") shouldBe null
            SnapshotRow.parse("") shouldBe null
        }
    })
