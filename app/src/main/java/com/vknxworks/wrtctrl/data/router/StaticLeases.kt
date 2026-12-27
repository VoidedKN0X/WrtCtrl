package com.vknxworks.wrtctrl.data.router

import com.vknxworks.wrtctrl.data.api.RouterError
import com.vknxworks.wrtctrl.data.api.RouterError.NotAsExpected.Why
import com.vknxworks.wrtctrl.data.api.UciSection
import com.vknxworks.wrtctrl.data.api.normMac
import com.vknxworks.wrtctrl.data.api.now

/**
 * What a change to a static lease (a uci dhcp host section) sends, from the sections the router has at that moment.
 * One section can hold several MAC addresses (a laptop's Wi-Fi and its dock): only the one it's about changes.
 */
object StaticLeases {
    fun macs(host: UciSection): List<String> = host.words("mac")

    private fun same(a: String, b: String): Boolean = a.equals(b, ignoreCase = true) || normMac(a).let { it.isNotEmpty() && it == normMac(b) }

    fun has(host: UciSection, mac: String): Boolean = macs(host).any { same(it, mac) }

    /** A name as the form offers it: only what a host name may have. */
    fun formName(raw: String): String = raw.replace(Regex("[^A-Za-z0-9-]"), "-").trim('-')

    fun addOps(hosts: List<UciSection>, mac: String, ip: String, name: String): List<UciOp> {
        if (hosts.any { has(it, mac) }) throw RouterError.NotAsExpected(Why.HAS_LEASE)
        return listOf(UciOp.Add("dhcp", "host", mapOf("name" to name, "mac" to mac, "ip" to ip, "dns" to "1")))
    }

    /** [shown] is the lease as the form got it, with [oldMac] in it; only what the form changed is written. */
    fun editOps(hosts: List<UciSection>, shown: UciSection, oldMac: String, mac: String, ip: String, name: String): List<UciOp> {
        val host = hosts.now(shown)
        val macs = macs(host)
        val values = buildMap<String, Any> {
            if (name != formName(shown.opt("name"))) put("name", name)
            if (ip != shown.opt("ip")) put("ip", ip)
            if (!same(mac, oldMac)) {
                if (hosts.any { has(it, mac) }) throw RouterError.NotAsExpected(Why.HAS_LEASE)
                put("mac", if (oldMac.isBlank()) asWritten(host, macs + mac) else asWritten(host, macs.map { if (same(it, oldMac)) mac else it }))
            }
        }
        if (oldMac.isNotBlank() && macs.none { same(it, oldMac) }) throw RouterError.NotAsExpected(Why.GONE)
        return if (values.isEmpty()) emptyList() else listOf(UciOp.Set("dhcp", host.name, values))
    }

    /** Removes the lease of [mac]; the other addresses of its section keep theirs. Without a [mac], the whole section. */
    fun removeOps(hosts: List<UciSection>, shown: UciSection, mac: String?): List<UciOp> {
        val host = hosts.now(shown)
        if (mac == null) return listOf(UciOp.Delete("dhcp", host.name))
        val left = macs(host).filterNot { same(it, mac) }
        return when (left.size) {
            macs(host).size -> throw RouterError.NotAsExpected(Why.GONE)
            0 -> listOf(UciOp.Delete("dhcp", host.name))
            else -> listOf(UciOp.Set("dhcp", host.name, mapOf("mac" to asWritten(host, left))))
        }
    }

    /** One option with spaces stays one option, a list stays a list. */
    private fun asWritten(host: UciSection, macs: List<String>): Any =
        if (host.options["mac"] is kotlinx.serialization.json.JsonArray) macs else macs.joinToString(" ")
}

/** The DHCP options of a pool: one is added or taken away, the others stay as the router has them. */
object DhcpOptions {
    fun addOps(pool: UciSection, option: String): List<UciOp> {
        val now = pool.list("dhcp_option")
        return if (option in now) emptyList() else listOf(UciOp.Set("dhcp", pool.name, mapOf("dhcp_option" to now + option)))
    }

    fun removeOps(pool: UciSection, option: String): List<UciOp> {
        val now = pool.list("dhcp_option")
        if (option !in now) throw RouterError.NotAsExpected(Why.GONE)
        val left = now - option
        return listOf(if (left.isEmpty()) UciOp.Delete("dhcp", pool.name, listOf("dhcp_option")) else UciOp.Set("dhcp", pool.name, mapOf("dhcp_option" to left)))
    }
}
