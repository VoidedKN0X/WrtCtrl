package com.vknxworks.wrtctrl.data.router

import com.vknxworks.wrtctrl.data.api.UciSection
import com.vknxworks.wrtctrl.data.router.TrafficRules.Problem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficRulesTest {
    private fun section(vararg options: Pair<String, Any>) = UciSection(
        "cfg0a92bd", "rule", true, 7,
        JsonObject(options.associate { (k, v) -> k to if (v is List<*>) JsonArray(v.map { JsonPrimitive(it.toString()) }) else JsonPrimitive(v.toString()) }),
    )

    private val ok = TrafficRule("Allow web", "wan", "lan", "tcp", "", "192.168.0.50", "80 443", "ACCEPT")

    @Test fun readsARuleAsLuciWritesIt() {
        val r = TrafficRules.of(section("name" to "Allow-IGMP", "src" to "wan", "proto" to listOf("igmp"), "family" to "ipv4", "target" to "accept"))
        assertEquals(TrafficRule("Allow-IGMP", "wan", "", "igmp", "", "", "", "ACCEPT"), r)
        val web = TrafficRules.of(section("name" to "Web", "src" to "wan", "dest" to "lan", "proto" to listOf("tcp", "udp"), "dest_ip" to listOf("192.168.0.50", "192.168.0.51"), "dest_port" to "80 443"))
        assertEquals("tcp udp", web.proto)
        assertEquals("192.168.0.50 192.168.0.51", web.destIp)
        assertEquals("DROP", web.target)
    }

    @Test fun protocolSpellings() {
        assertEquals("tcp udp", TrafficRules.normalProto(emptyList()))
        assertEquals("tcp udp", TrafficRules.normalProto(listOf("tcpudp")))
        assertEquals("tcp udp", TrafficRules.normalProto(listOf("udp tcp")))
        assertEquals("all", TrafficRules.normalProto(listOf("any")))
        assertEquals("icmp", TrafficRules.normalProto(listOf("ICMP")))
    }

    @Test fun aCompleteRuleHasNoProblems() {
        assertEquals(emptySet<Problem>(), TrafficRules.problems(ok))
        assertEquals(emptySet<Problem>(), TrafficRules.problems(ok.copy(srcIp = "!10.0.0.0/8 fd00::/64", destPort = "8000-8010")))
    }

    @Test fun whatIsRefused() {
        assertEquals(setOf(Problem.NAME), TrafficRules.problems(ok.copy(name = "  ")))
        assertEquals(setOf(Problem.NAME), TrafficRules.problems(ok.copy(name = BLOCK_RULE_PREFIX + "tv")))
        assertEquals(setOf(Problem.ZONES), TrafficRules.problems(ok.copy(src = "", dest = "")))
        assertEquals(setOf(Problem.SRC_IP), TrafficRules.problems(ok.copy(srcIp = "192.168.0.300")))
        assertEquals(setOf(Problem.DEST_IP), TrafficRules.problems(ok.copy(destIp = "192.168.0.0/33")))
        assertEquals(setOf(Problem.PORT), TrafficRules.problems(ok.copy(destPort = "0")))
        assertEquals(setOf(Problem.PORT), TrafficRules.problems(ok.copy(destPort = "9000-8000")))
        assertEquals(setOf(Problem.PORT), TrafficRules.problems(ok.copy(destPort = "http")))
    }

    @Test fun portsAreIgnoredWhereTheyMeanNothing() {
        val ping = ok.copy(proto = "icmp", destPort = "left over")
        assertEquals(emptySet<Problem>(), TrafficRules.problems(ping))
        assertFalse(TrafficRules.values(ping).containsKey("dest_port"))
        assertFalse(TrafficRules.hasPorts("all"))
        assertTrue(TrafficRules.hasPorts("tcp udp"))
    }

    @Test fun writesOnlyWhatIsFilledIn() {
        assertEquals(
            mapOf("name" to "Allow web", "src" to "wan", "dest" to "lan", "proto" to "tcp", "dest_ip" to "192.168.0.50", "dest_port" to listOf("80", "443"), "target" to "ACCEPT"),
            TrafficRules.values(ok.copy(name = " Allow web ")),
        )
        val input = TrafficRules.values(TrafficRule("SSH", "lan", "", "tcp", "", "", "22", "ACCEPT"))
        assertFalse(input.containsKey("dest"))
        assertEquals("22", input["dest_port"])
    }

    @Test fun anEditedRuleLosesWhatWasEmptied() {
        val old = section("name" to "Web", "src" to "wan", "dest" to "lan", "dest_ip" to "192.168.0.50", "dest_port" to "80", "icmp_type" to listOf("echo-request"))
        val edited = TrafficRules.of(old).copy(dest = "", destIp = "", proto = "icmp")
        assertEquals(listOf("dest", "dest_ip", "dest_port"), TrafficRules.cleared(edited, old))
        // Unchanged, the rule keeps everything except what never fitted: ICMP types on a TCP + UDP rule.
        assertEquals(listOf("icmp_type"), TrafficRules.cleared(TrafficRules.of(old), old))
        val ping = section("name" to "Ping", "src" to "wan", "proto" to "icmp", "icmp_type" to listOf("echo-request"))
        assertEquals(emptyList<String>(), TrafficRules.cleared(TrafficRules.of(ping), ping))
        assertEquals(listOf("icmp_type"), TrafficRules.cleared(TrafficRules.of(ping).copy(proto = "tcp"), ping))
    }

    @Test fun warnsWhenTheInternetIsLetIn() {
        val outside = setOf("wan")
        assertTrue(TrafficRules.letsTheInternetIn(ok, outside))
        assertTrue(TrafficRules.letsTheInternetIn(ok.copy(src = "*"), outside))
        assertFalse(TrafficRules.letsTheInternetIn(ok.copy(target = "DROP"), outside))
        assertFalse(TrafficRules.letsTheInternetIn(ok.copy(src = "lan"), outside))
    }

    @Test fun addresses() {
        assertTrue(TrafficRules.isAddress("192.168.0.0/24"))
        assertTrue(TrafficRules.isAddress("fd00::1"))
        assertTrue(TrafficRules.isAddress("!192.168.0.10"))
        assertFalse(TrafficRules.isAddress("192.168.0"))
        assertFalse(TrafficRules.isAddress("192.168.0.1/"))
        assertFalse(TrafficRules.isAddress("example.org"))
        assertFalse(TrafficRules.isAddress("fd00::/129"))
    }
}
