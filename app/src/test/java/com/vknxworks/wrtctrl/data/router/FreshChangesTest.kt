package com.vknxworks.wrtctrl.data.router

import com.vknxworks.wrtctrl.FakeUbus
import com.vknxworks.wrtctrl.data.api.RouterError
import com.vknxworks.wrtctrl.data.api.RouterError.NotAsExpected.Why
import com.vknxworks.wrtctrl.data.api.UciSection
import com.vknxworks.wrtctrl.data.api.WgPeerConfig
import com.vknxworks.wrtctrl.data.api.WifiIface
import com.vknxworks.wrtctrl.data.api.now
import com.vknxworks.wrtctrl.data.api.str
import com.vknxworks.wrtctrl.data.api.uciEnable
import com.vknxworks.wrtctrl.data.api.uciFresh
import com.vknxworks.wrtctrl.data.api.uciGet
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** A change starts from what the router has now and touches nothing else. */
class FreshChangesTest {
    private val a = "AA:BB:CC:00:00:01"
    private val b = "AA:BB:CC:00:00:02"
    private val c = "AA:BB:CC:00:00:03"

    private fun section(name: String, type: String, vararg options: Pair<String, Any>) = UciSection(
        name, type, false, 0,
        JsonObject(options.associate { (k, v) -> k to if (v is List<*>) JsonArray(v.map { JsonPrimitive(it.toString()) }) else JsonPrimitive(v.toString()) as JsonElement }),
    )

    private fun refused(why: Why, block: () -> Unit) {
        try {
            block()
        } catch (e: RouterError.NotAsExpected) {
            assertEquals(why, e.why)
            return
        }
        fail("not refused: $why")
    }

    // ---------- static leases ----------

    private val laptop = section("laptop", "host", "name" to "laptop", "mac" to listOf(a.lowercase(), b, "AA:BB:CC:*:*:*"), "ip" to "192.168.0.10", "leasetime" to "2h")

    @Test fun anEditedLeaseKeepsItsOtherAddresses() {
        assertEquals(
            listOf(UciOp.Set("dhcp", "laptop", mapOf("ip" to "192.168.0.11"))),
            StaticLeases.editOps(listOf(laptop), laptop, b, b, "192.168.0.11", "laptop"),
        )
        assertEquals(
            listOf(UciOp.Set("dhcp", "laptop", mapOf("mac" to listOf(a.lowercase(), c, "AA:BB:CC:*:*:*")))),
            StaticLeases.editOps(listOf(laptop), laptop, b, c, "192.168.0.10", "laptop"),
        )
        assertEquals(emptyList<UciOp>(), StaticLeases.editOps(listOf(laptop), laptop, a, a, "192.168.0.10", "laptop"))
    }

    @Test fun addressesInOneOptionStayInOneOption() {
        val old = section("old", "host", "name" to "old.lan", "mac" to "$a $b", "ip" to "192.168.0.10")
        assertEquals(listOf(a, b), StaticLeases.macs(old))
        // The form can't show the dot of "old.lan"; that alone is no change.
        assertEquals(listOf(UciOp.Set("dhcp", "old", mapOf("mac" to "$a $c"))), StaticLeases.editOps(listOf(old), old, b, c, "192.168.0.10", "old-lan"))
        assertEquals(listOf(UciOp.Set("dhcp", "old", mapOf("mac" to a))), StaticLeases.removeOps(listOf(old), old, b))
    }

    @Test fun anAddressAddedMeanwhileStays() {
        val shown = section("laptop", "host", "name" to "laptop", "mac" to a, "ip" to "192.168.0.10")
        assertEquals(
            listOf(UciOp.Set("dhcp", "laptop", mapOf("mac" to listOf(c, b, "AA:BB:CC:*:*:*")))),
            StaticLeases.editOps(listOf(laptop), shown, a, c, "192.168.0.10", "laptop"),
        )
    }

    @Test fun removingALeaseIsAboutOneDevice() {
        assertEquals(listOf(UciOp.Set("dhcp", "laptop", mapOf("mac" to listOf(b, "AA:BB:CC:*:*:*")))), StaticLeases.removeOps(listOf(laptop), laptop, a))
        assertEquals(listOf(UciOp.Delete("dhcp", "laptop")), StaticLeases.removeOps(listOf(laptop), laptop, null))
        val one = section("tv", "host", "mac" to a)
        assertEquals(listOf(UciOp.Delete("dhcp", "tv")), StaticLeases.removeOps(listOf(one), one, a))
    }

    @Test fun aLeaseThatIsGoneOrThereAlreadyIsRefused() {
        refused(Why.GONE) { StaticLeases.editOps(emptyList(), laptop, a, a, "192.168.0.11", "laptop") }
        refused(Why.GONE) { StaticLeases.removeOps(emptyList(), laptop, null) }
        refused(Why.GONE) { StaticLeases.removeOps(listOf(laptop), laptop, c) }
        refused(Why.GONE) { StaticLeases.editOps(listOf(section("laptop", "host", "mac" to b)), laptop, a, a, "192.168.0.11", "laptop") }
        refused(Why.HAS_LEASE) { StaticLeases.addOps(listOf(laptop), a, "192.168.0.12", "again") }
        val tv = section("tv", "host", "mac" to c)
        refused(Why.HAS_LEASE) { StaticLeases.editOps(listOf(laptop, tv), tv, c, b, "", "") }
        assertEquals(1, StaticLeases.addOps(listOf(laptop), c, "192.168.0.12", "tv").size)
    }

    @Test fun anotherEntryInTheSamePlaceIsntTheOneShown() {
        fun anonymous(vararg o: Pair<String, Any>) = section("cfg0123ab", "host", *o).copy(anonymous = true)
        val shown = anonymous("mac" to a, "ip" to "192.168.0.10")
        assertEquals(shown, listOf(shown).now(shown))
        refused(Why.GONE) { listOf(anonymous("mac" to b, "ip" to "192.168.0.11")).now(shown) }
        refused(Why.GONE) { StaticLeases.removeOps(listOf(anonymous("mac" to b)), shown, null) }
        refused(Why.GONE) { listOf(shown.copy(type = "domain")).now(shown) }
        // Switched meanwhile: that is what is about to be set anyway.
        val off = anonymous("mac" to a, "ip" to "192.168.0.10", "enabled" to "0")
        assertEquals(off, listOf(off).now(shown, "enabled"))
        refused(Why.GONE) { listOf(off).now(shown) }
        // With a name of its own it's the same entry, whatever was changed in it.
        assertEquals("2h", listOf(laptop).now(section("laptop", "host", "mac" to a)).opt("leasetime"))
    }

    @Test fun aSwitchIsForTheEntryThatWasShown() = runBlocking {
        fun answer(name: String) = """{"values":{"cfg0a92bd":{".name":"cfg0a92bd",".type":"rule",".anonymous":true,"name":"$name","enabled":"1"}}}"""
        val shown = section("cfg0a92bd", "rule", "name" to "Guest DNS").copy(anonymous = true)
        router(answer("Guest DNS")).use { r ->
            r.client().uciEnable("firewall", shown, false)
            assertEquals("cfg0a92bd", r.callsTo("uci", "set").single().args.str("section"))
        }
        router(answer("Allow-Ping")).use { r ->
            try {
                r.client().uciEnable("firewall", shown, false); fail()
            } catch (e: RouterError.NotAsExpected) {
                assertEquals(Why.GONE, e.why)
            }
            assertEquals(0, written(r))
        }
    }

    @Test fun wifiNetworksAndPeersToo() {
        val wifi = WifiIface("cfg0533", "radio0", "phy0-ap0", "Guests", listOf("guest"), "psk2", "ap", disabled = false, up = true, band = "2g")
        val there = section("cfg0533", "wifi-iface", "ssid" to "Guests", "device" to "radio0")
        assertEquals(there, listOf(there).now(wifi))
        // Newer versions can put one network on several radios.
        val two = section("cfg0533", "wifi-iface", "ssid" to "Guests", "device" to listOf("radio0", "radio1"))
        assertEquals(two, listOf(two).now(wifi))
        refused(Why.GONE) { listOf(section("cfg0533", "wifi-iface", "ssid" to "Home", "device" to "radio0")).now(wifi) }
        val peer = WgPeerConfig("cfg0796fc", "wg0", "Phone", "KEY1=", false, emptyList())
        refused(Why.GONE) { listOf(section("cfg0796fc", "wireguard_wg0", "public_key" to "KEY2=")).now(peer) }
        assertEquals("cfg0796fc", listOf(section("cfg0796fc", "wireguard_wg0", "public_key" to "KEY1=")).now(peer).name)
    }

    // ---------- DHCP options ----------

    @Test fun optionsAddedMeanwhileStay() {
        val now = section("lan", "dhcp", "dhcp_option" to listOf("6,192.168.0.2", "42,192.168.0.3"))
        assertEquals(listOf(UciOp.Set("dhcp", "lan", mapOf("dhcp_option" to listOf("6,192.168.0.2", "42,192.168.0.3", "15,lan")))), DhcpOptions.addOps(now, "15,lan"))
        assertEquals(emptyList<UciOp>(), DhcpOptions.addOps(now, "6,192.168.0.2"))
        assertEquals(listOf(UciOp.Set("dhcp", "lan", mapOf("dhcp_option" to listOf("42,192.168.0.3")))), DhcpOptions.removeOps(now, "6,192.168.0.2"))
        assertEquals(listOf(UciOp.Delete("dhcp", "lan", listOf("dhcp_option"))), DhcpOptions.removeOps(section("lan", "dhcp", "dhcp_option" to "15,lan"), "15,lan"))
        refused(Why.GONE) { DhcpOptions.removeOps(now, "15,lan") }
    }

    // ---------- port forwards ----------

    @Test fun anEditedForwardKeepsItsZones() {
        val r = section("vpn", "redirect", "name" to "Game", "src" to "vpn", "dest" to "dmz", "target" to "SNAT", "proto" to listOf("udp"), "src_dport" to "27015", "dest_ip" to "192.168.0.20", "reflection" to "0")
        val f = PortForwards.of(r)
        assertEquals("udp", f.proto)
        assertEquals(emptyMap<String, Any>(), PortForwards.changes(f, r))
        assertEquals(mapOf("dest_ip" to "192.168.0.21"), PortForwards.changes(f.copy(internalIp = "192.168.0.21"), r))
        // Without an inside port the firewall uses the outside one: nothing to add.
        assertEquals(mapOf("src_dport" to "27016"), PortForwards.changes(f.copy(externalPort = "27016"), r))
        assertEquals(mapOf("proto" to "tcp udp", "dest_port" to "80"), PortForwards.changes(f.copy(proto = "tcp udp", internalPort = "80"), r))
        val web = section("web", "redirect", "name" to "Web", "src_dport" to "8080", "dest_port" to "80", "dest_ip" to "192.168.0.20")
        assertEquals(mapOf("dest_port" to "8080"), PortForwards.changes(PortForwards.of(web).copy(internalPort = ""), web))
        assertEquals("wan" to "lan", PortForwards.values(f).let { it["src"] to it["dest"] })
    }

    // ---------- firewall rules ----------

    @Test fun anEditedRuleSendsOnlyWhatChanged() {
        val r = section("r1", "rule", "name" to "Ping", "src" to "wan", "proto" to listOf("icmp"), "icmp_type" to listOf("echo-request"), "target" to "MARK", "src_ip" to listOf("10.0.0.1", "10.0.0.2"), "limit" to "10/second")
        val t = TrafficRules.of(r)
        assertEquals(emptyList<UciOp>(), TrafficRules.editOps(t, r, r))
        assertEquals(listOf(UciOp.Set("firewall", "r1", mapOf("name" to "Ping 2"))), TrafficRules.editOps(t.copy(name = "Ping 2"), r, r))
        assertEquals(listOf(UciOp.Delete("firewall", "r1", listOf("src_ip"))), TrafficRules.editOps(t.copy(srcIp = ""), r, r))
        assertEquals(
            listOf(UciOp.Set("firewall", "r1", mapOf("proto" to "tcp", "dest_port" to "22")), UciOp.Delete("firewall", "r1", listOf("icmp_type"))),
            TrafficRules.editOps(t.copy(proto = "tcp", destPort = "22"), r, r),
        )
    }

    // ---------- blocked devices ----------

    @Test fun unblockingOneDeviceKeepsTheOthers() {
        val two = section("b1", "rule", "name" to "WrtCtrl block kids", "src_mac" to listOf(a, b), "src" to "guest", "target" to "DROP")
        assertEquals(listOf(UciOp.Set("firewall", "b1", mapOf("src_mac" to listOf(b)))), BlockRules.unblockOps(two, a.lowercase()))
        assertEquals(listOf(UciOp.Delete("firewall", "b1")), BlockRules.unblockOps(two))
        assertEquals(listOf(UciOp.Add("firewall", "rule", two.options)), BlockRules.againOps(two))
    }

    // ---------- what the router answers ----------

    private fun router(get: String?) = FakeUbus { obj, method, _ ->
        when (method) {
            "get" -> get
            "add" -> """{"section":"cfg01"}"""
            else -> if (obj == "uci") "{}" else null
        }
    }

    private val hosts = """{"values":{"laptop":{".name":"laptop",".type":"host",".index":3,"mac":["$a","$b"],"ip":"192.168.0.10","name":"laptop"}}}"""

    private fun written(r: FakeUbus) = r.calls.count { it.method in setOf("set", "add", "delete") }

    @Test fun nothingIsWrittenOverAnAnswerThatCantBeRead() = runBlocking {
        for (odd in listOf("{}", """{"values":[]}""", """{"values":{"laptop":"x"}}""", """{"values":{"laptop":{".type":"host","mac":{"a":1}}}}""", """{"values":{"laptop":{".type":"host","mac":null}}}""", """{"values":{"laptop":{"mac":"$a"}}}""")) {
            router(odd).use { r ->
                val client = r.client()
                for (change in listOf<suspend () -> Unit>(
                    { client.stageStaticLease(c, "192.168.0.12", "tv") },
                    { client.stageEditStaticLease(laptop, a, a, "192.168.0.12", "laptop") },
                    { client.stageRemoveStaticLease(laptop) },
                )) {
                    try {
                        change(); fail(odd)
                    } catch (e: RouterError.NotAsExpected) {
                        assertEquals(Why.UNREADABLE, e.why)
                    }
                }
                assertEquals(odd, 0, written(r))
            }
        }
        // Refused or no such configuration: also nothing.
        router(null).use { r ->
            try {
                r.client().stageStaticLease(c, "192.168.0.12", "tv"); fail()
            } catch (_: RouterError) {
            }
            assertEquals(0, written(r))
        }
    }

    @Test fun aDeviceWithALeaseGetsNoSecondOne() = runBlocking {
        router(hosts).use { r ->
            try {
                r.client().stageStaticLease(b, "192.168.0.12", "dock"); fail()
            } catch (e: RouterError.NotAsExpected) {
                assertEquals(Why.HAS_LEASE, e.why)
            }
            assertEquals(0, written(r))
            r.client().stageStaticLease(c, "192.168.0.12", "tv")
            assertEquals(1, r.callsTo("uci", "add").size)
        }
        // No leases at all is a real answer.
        router("""{"values":{}}""").use { r ->
            r.client().stageStaticLease(c, "192.168.0.12", "tv")
            assertEquals(1, r.callsTo("uci", "add").size)
        }
    }

    @Test fun aBlockedDeviceGetsNoSecondRule() = runBlocking {
        router("""{"values":{"b1":{".name":"b1",".type":"rule","name":"WrtCtrl block TV","src_mac":"${a.lowercase()} $b"}}}""").use { r ->
            try {
                r.client().stageBlock(b, "TV"); fail()
            } catch (e: RouterError.NotAsExpected) {
                assertEquals(Why.IS_BLOCKED, e.why)
            }
            assertEquals(0, written(r))
        }
    }

    @Test fun aPageDoesntShowAnOddAnswerAsNone() = runBlocking {
        router("{}").use { r ->
            try {
                r.client().uciGet("dhcp", "host"); fail()
            } catch (e: RouterError.NotAsExpected) {
                assertEquals(Why.UNREADABLE, e.why)
            }
        }
        router("""{"values":{}}""").use { r -> assertTrue(r.client().uciGet("dhcp", "host").isEmpty()) }
        router(hosts).use { r -> assertEquals("192.168.0.10", r.client().uciFresh("dhcp", laptop).opt("ip")) }
    }
}
