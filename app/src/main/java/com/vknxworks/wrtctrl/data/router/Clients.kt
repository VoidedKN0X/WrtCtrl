package com.vknxworks.wrtctrl.data.router

import android.content.Context
import com.vknxworks.wrtctrl.data.api.RouterError
import com.vknxworks.wrtctrl.data.api.UbusClient
import com.vknxworks.wrtctrl.data.api.UciSection
import com.vknxworks.wrtctrl.data.api.Usage
import com.vknxworks.wrtctrl.data.api.dhcpLeases
import com.vknxworks.wrtctrl.data.api.hostHints
import com.vknxworks.wrtctrl.data.api.neighbours
import com.vknxworks.wrtctrl.data.api.normMac
import com.vknxworks.wrtctrl.data.api.stations
import com.vknxworks.wrtctrl.data.api.uciFresh
import com.vknxworks.wrtctrl.data.api.uciGet
import com.vknxworks.wrtctrl.data.api.wireless
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/** How a device is connected right now. */
sealed interface Link {
    data object Wired : Link

    /** On Wi-Fi: [band] like "2g", "5g", "6g"; signal in dBm; rates in kbit/s. */
    data class Wifi(val band: String, val ssid: String, val ifname: String, val signal: Int, val rxRate: Long, val txRate: Long) : Link

    /** Not seen on the network right now. */
    data object Offline : Link
}

/** One device on the network, merged from everything the router knows about it. */
data class NetClient(
    val mac: String,
    /** Hostname from DHCP or the router's host hints; empty when it never sent one. */
    val hostname: String,
    val ipv4: List<String>,
    val ipv6: List<String>,
    val vendor: String?,
    val randomisedMac: Boolean,
    val link: Link,
    /** Seconds until the DHCP lease runs out; null without a lease, <= 0 for one that doesn't expire. */
    val leaseExpires: Long?,
    /** The static lease (uci dhcp host section) for this MAC, if any. */
    val staticLease: UciSection?,
    /** The firewall rule WrtCtrl added to block this device, if any. */
    val blockRule: UciSection?,
    val nickname: String,
    val note: String,
    val usage: Usage?,
    /** The LAN bridge or device it was seen on (for Wake-on-LAN). */
    val dev: String,
) {
    val online: Boolean get() = link !is Link.Offline
    val name: String get() = nickname.ifBlank { staticLease?.opt("name")?.ifBlank { null } ?: hostname }
    val ip: String get() = ipv4.firstOrNull() ?: ipv6.firstOrNull().orEmpty()
    val isStatic: Boolean get() = staticLease != null
    val blocked: Boolean get() = blockRule != null && blockRule.flag("enabled", true)
    val signal: Int? get() = (link as? Link.Wifi)?.signal
    val band: String? get() = (link as? Link.Wifi)?.band
}

/**
 * This device with the newest Wi-Fi signal and rates from [station] (the device page asks only for those every
 * 3 s, and for everything else every 15 s). Unchanged when it isn't on Wi-Fi or [station] is another device.
 */
fun NetClient.withStation(station: com.vknxworks.wrtctrl.data.api.Station?): NetClient {
    val w = link as? Link.Wifi ?: return this
    if (station == null || station.mac != mac) return this
    return copy(link = w.copy(signal = station.signal, rxRate = station.rxRate, txRate = station.txRate))
}

/** Name prefix of the firewall rules WrtCtrl adds to block a device from the internet. */
const val BLOCK_RULE_PREFIX = "WrtCtrl block "

/**
 * Builds the client list from DHCP leases, host hints, the neighbour table and every Wi-Fi network's
 * association list, plus static leases and WrtCtrl's block rules. Each source is optional: whatever the
 * login may read is used, the rest is skipped. Throws when there is nothing and a source failed.
 */
suspend fun loadClients(context: Context, client: UbusClient, routerId: String, usage: Map<String, Usage> = emptyMap()): List<NetClient> = coroutineScope {
    val acl = client.acl
    fun can(obj: String, method: String) = acl?.canCall(obj, method) != false
    val failed = AtomicReference<Throwable>()
    suspend fun <T> read(source: suspend () -> List<T>): List<T> = runCatching { source() }.getOrElse { failed.compareAndSet(null, it); emptyList() }

    val leasesD = async { if (can("luci-rpc", "getDHCPLeases")) read { client.dhcpLeases() } else emptyList() }
    val hintsD = async { if (can("luci-rpc", "getHostHints")) read { client.hostHints() } else emptyList() }
    val neighD = async { if (acl?.canExec("/sbin/ip -4 -j neigh show") != false) read { client.neighbours() } else emptyList() }
    val wifiD = async {
        if (!can("luci-rpc", "getWirelessDevices")) return@async emptyList<Pair<com.vknxworks.wrtctrl.data.api.WifiIface, List<com.vknxworks.wrtctrl.data.api.Station>>>()
        val radios = read { client.wireless() }
        radios.flatMap { it.ifaces }.filter { it.ifname.isNotBlank() && !it.disabled }.map { iface ->
            iface to (if (can("iwinfo", "assoclist")) read { client.stations(iface.ifname) } else emptyList())
        }
    }
    val hostsD = async { if (acl?.canReadUci("dhcp") != false) read { client.uciGet("dhcp", "host") } else emptyList() }
    val rulesD = async { if (acl?.canReadUci("firewall") != false) runCatching { client.uciGet("firewall", "rule") }.getOrDefault(emptyList()) else emptyList() }

    val leases = leasesD.await()
    val hints = hintsD.await()
    val neigh = neighD.await()
    val wifi = wifiD.await()
    val hosts = hostsD.await()
    val rules = rulesD.await()
    // Off the main thread: the notes are encrypted at rest, and opening them can ask the secure hardware for the key.
    val notes = withContext(Dispatchers.IO) { ClientNotes.all(context, routerId) }

    val macs = linkedSetOf<String>()
    leases.forEach { macs += it.mac }
    hints.forEach { macs += it.mac }
    neigh.forEach { macs += it.mac }
    wifi.forEach { (_, st) -> st.forEach { macs += it.mac } }
    hosts.forEach { h -> StaticLeases.macs(h).forEach { m -> normMac(m).takeIf { it.isNotBlank() }?.let { macs += it } } }
    macs.remove("")
    // Nothing could be read at all: that is no answer, and not a network without devices.
    if (macs.isEmpty()) failed.get()?.let { throw it }

    val stationByMac = wifi.flatMap { (iface, st) -> st.map { it.mac to (iface to it) } }.toMap()

    withContext(Dispatchers.Default) {
        macs.map { mac ->
            val myLeases = leases.filter { it.mac == mac }
            val hint = hints.firstOrNull { it.mac == mac }
            val myNeigh = neigh.filter { it.mac == mac }
            val host = hosts.firstOrNull { h -> StaticLeases.has(h, mac) }
            val rule = rules.firstOrNull { r -> BlockRules.isOurs(r) && r.words("src_mac").any { normMac(it) == mac } }
            val station = stationByMac[mac]
            val v4 = (myLeases.map { it.ip }.filter { '.' in it } + hint?.ipv4.orEmpty() + myNeigh.map { it.ip }.filter { '.' in it } +
                listOfNotNull(host?.opt("ip")?.ifBlank { null })).distinct()
            val v6 = (myLeases.map { it.ip }.filter { ':' in it } + hint?.ipv6.orEmpty() + myNeigh.map { it.ip }.filter { ':' in it && !it.startsWith("fe80") }).distinct()
            val link = when {
                station != null -> Link.Wifi(station.first.band, station.first.ssid, station.first.ifname, station.second.signal, station.second.rxRate, station.second.txRate)
                myNeigh.any { it.online } -> Link.Wired
                else -> Link.Offline
            }
            val note = notes[mac]
            NetClient(
                mac = mac,
                hostname = myLeases.firstOrNull { it.hostname.isNotBlank() }?.hostname ?: hint?.name.orEmpty(),
                ipv4 = v4,
                ipv6 = v6,
                vendor = Oui.vendor(context, mac),
                randomisedMac = Oui.isRandomised(mac),
                link = link,
                leaseExpires = myLeases.firstOrNull { '.' in it.ip }?.expires ?: myLeases.firstOrNull()?.expires,
                staticLease = host,
                blockRule = rule,
                nickname = note?.nickname.orEmpty(),
                note = note?.note.orEmpty(),
                usage = usage[mac],
                dev = myNeigh.firstOrNull()?.dev.orEmpty(),
            )
        }
    }
}

// ---------- Changes to a client (staged; apply with Changes) ----------

// The sections are read again just before each change: a page may be old, or a part of it couldn't be read.

/** Makes the lease of [mac] static with [ip] and [name] (a uci dhcp host section). */
suspend fun UbusClient.stageStaticLease(mac: String, ip: String, name: String) =
    stage(StaticLeases.addOps(uciFresh("dhcp", "host"), mac, ip, name))

/** Changes [shown], the static lease with [oldMac] in it. */
suspend fun UbusClient.stageEditStaticLease(shown: UciSection, oldMac: String, mac: String, ip: String, name: String) =
    stage(StaticLeases.editOps(uciFresh("dhcp", "host"), shown, oldMac, mac, ip, name))

/** Removes the static lease of [mac] from [shown], or all of [shown] without a [mac]. */
suspend fun UbusClient.stageRemoveStaticLease(shown: UciSection, mac: String? = null) =
    stage(StaticLeases.removeOps(uciFresh("dhcp", "host"), shown, mac))

private suspend fun UbusClient.requireNotBlocked(macs: List<String>) {
    val rules = BlockRules.parseAll(uciFresh("firewall", "rule"))
    if (macs.any { BlockRules.forMac(rules, it) != null }) throw RouterError.NotAsExpected(RouterError.NotAsExpected.Why.IS_BLOCKED)
}

/**
 * Blocks [mac] from reaching the internet: a firewall rule from the LAN zone to the WAN zone that
 * refuses everything from that MAC ([target]), all the time or on a [schedule]. The device stays on the
 * local network. See [BlockRules].
 */
suspend fun UbusClient.stageBlock(mac: String, label: String, target: BlockTarget = BlockTarget.REJECT, schedule: BlockSchedule? = null) {
    requireNotBlocked(listOf(mac))
    stage(BlockRules.blockOps(mac, label, target, schedule))
}

/** Changes an existing block's target and schedule; only ever WrtCtrl's own rules. */
suspend fun UbusClient.stageUpdateBlock(rule: UciSection, target: BlockTarget, schedule: BlockSchedule?) {
    BlockRules.requireOurs(rule)
    stage(BlockRules.updateOps(uciFresh("firewall", rule), target, schedule))
}

/** Removes a block, of [mac] only when it's given; refuses any firewall rule whose name doesn't start with [BLOCK_RULE_PREFIX]. */
suspend fun UbusClient.stageUnblock(rule: UciSection, mac: String? = null) {
    BlockRules.requireOurs(rule)
    stage(BlockRules.unblockOps(uciFresh("firewall", rule), mac))
}

/** Undoes [stageUnblock] of a whole rule. */
suspend fun UbusClient.stageBlockAgain(rule: UciSection) {
    requireNotBlocked(rule.words("src_mac"))
    stage(BlockRules.againOps(rule))
}
