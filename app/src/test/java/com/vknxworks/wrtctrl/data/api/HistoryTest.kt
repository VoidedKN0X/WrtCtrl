package com.vknxworks.wrtctrl.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HistoryTest {
    private val load = """
                          shortterm            midterm           longterm

        1766300000: 1.2000000000e-01 8.0000000000e-02 5.0000000000e-02
        1766300600: 2.5000000000e-01 1.0000000000e-01 6.0000000000e-02
        1766301200: -nan -nan -nan
        1766301800: nan nan nan
    """.trimIndent()

    @Test fun parsesNamesTimesAndGaps() {
        val d = parseRrdFetch(load)!!
        assertEquals(listOf("shortterm", "midterm", "longterm"), d.names)
        assertEquals(listOf(1766300000L, 1766300600L, 1766301200L, 1766301800L), d.times)
        assertEquals(listOf(0.12, 0.25, null, null), d.column("shortterm"))
        assertEquals(0.06, d.column("longterm")!![1]!!, 1e-9)
        assertNull(d.column("nothing"))
    }

    @Test fun decimalCommaAndBrokenRows() {
        val d = parseRrdFetch("value\n\n100: 1,5e+00\n200: 2.5e+00 9\nabc: 1\n300: 3.5e+00\n")!!
        assertEquals(listOf(100L, 300L), d.times)
        assertEquals(listOf(1.5, 3.5), d.column("value"))
    }

    @Test fun anErrorMessageIsNotData() {
        assertNull(parseRrdFetch("ERROR: opening '/tmp/rrd/x.rrd': No such file or directory"))
        assertNull(parseRrdFetch(""))
    }

    private val plugins = mapOf(
        "cpu-0" to listOf("percent-active.rrd"),
        "cpu-1" to listOf("percent-idle.rrd", "percent-user.rrd"),
        "cpu-2" to listOf("cpu-user.rrd"),
        "load" to listOf("load.rrd"),
        "memory" to listOf("memory-used.rrd", "memory-free.rrd", "memory-cached.rrd"),
        "interface-eth0" to listOf("if_octets.rrd", "if_packets.rrd"),
        "interface-br-lan" to listOf("if_octets.rrd"),
        "interface-bad name;rm" to listOf("if_octets.rrd"),
        "thermal-thermal_zone0" to listOf("temperature.rrd"),
        "conntrack" to listOf("conntrack.rrd", "percent-used.rrd"),
        "ping" to listOf("ping-example.org.rrd", "ping_droprate-example.org.rrd"),
        "iwinfo-phy0-ap0" to listOf("signal_noise.rrd"),
    )

    @Test fun graphsFromTheFoldersCollectdWrites() {
        val g = historyGraphs("/tmp/rrd/OpenWrt", plugins)
        assertEquals(
            listOf("CPU:0", "CPU:1", "LOAD:", "MEMORY:", "TRAFFIC:br-lan", "TRAFFIC:eth0", "TEMPERATURE:thermal_zone0", "CONNECTIONS:", "PING:example.org"),
            g.map { it.id },
        )
        assertTrue(g[1].lines.single().invertPercent)
        assertEquals("/tmp/rrd/OpenWrt/interface-eth0/if_octets.rrd", g.first { it.id == "TRAFFIC:eth0" }.lines[0].path)
        assertEquals(listOf("rx", "tx"), g.first { it.id == "TRAFFIC:eth0" }.lines.map { it.ds })
        assertEquals(listOf("used", "cached"), g.first { it.kind == HistoryKind.MEMORY }.lines.map { it.label })
    }

    @Test fun namesThatCouldDoHarmAreRefused() {
        assertTrue(isSafeRrdName("interface-br-lan"))
        assertTrue(isSafeRrdName("ping-example.org.rrd"))
        assertFalse(isSafeRrdName("a b"))
        assertFalse(isSafeRrdName("../etc"))
        assertFalse(isSafeRrdName("-s"))
        assertFalse(isSafeRrdName("a/b"))
        assertFalse(isSafeRrdName(""))
    }

    @Test fun dataDropsTheUnfinishedEndAndInvertsIdle() {
        val graph = HistoryGraph(HistoryKind.LOAD, "", listOf(HistoryLine("p", "shortterm", "load1"), HistoryLine("p", "longterm", "load15")))
        val d = historyData(graph, mapOf("p" to parseRrdFetch(load)))
        assertEquals(2, d.times.size)
        assertEquals(listOf(0.12, 0.25), d.values[0])
        assertFalse(d.isEmpty)

        val idle = HistoryGraph(HistoryKind.CPU, "1", listOf(HistoryLine("i", "value", "busy", invertPercent = true)))
        val busy = historyData(idle, mapOf("i" to parseRrdFetch("value\n1: 9.0e+01\n2: 2.5e+01\n")))
        assertEquals(listOf(10.0, 75.0), busy.values[0])
    }

    @Test fun aFileThatCouldNotBeReadIsAGap() {
        val graph = HistoryGraph(HistoryKind.MEMORY, "", listOf(HistoryLine("u", "value", "used"), HistoryLine("c", "value", "cached")))
        val d = historyData(graph, mapOf("u" to parseRrdFetch("value\n1: 1.0e+00\n2: 2.0e+00\n"), "c" to null))
        assertEquals(listOf(1.0, 2.0), d.values[0])
        assertEquals(listOf(null, null), d.values[1])
        assertTrue(historyData(graph, mapOf("u" to null, "c" to null)).isEmpty)
    }

    @Test fun spansAskForAboutTheSameNumberOfRows() {
        assertEquals(25, HistorySpan.HOUR.resolution)
        assertEquals(600, HistorySpan.DAY.resolution)
        assertEquals(4200, HistorySpan.WEEK.resolution)
    }
}
