package com.vknxworks.wrtctrl.data.router

import com.vknxworks.wrtctrl.data.api.UciSection

/** A port forward (firewall redirect) as the form edits it. */
data class Forward(
    /** null for a new one. */
    val section: UciSection?,
    val name: String,
    val proto: String,
    val externalPort: String,
    val internalIp: String,
    val internalPort: String,
)

/** Reading and writing port forwards. An edit writes only what the form changed: zones, target and the rest stay. */
object PortForwards {
    fun of(r: UciSection): Forward =
        Forward(r, r.opt("name"), TrafficRules.normalProto(r.list("proto")), r.opt("src_dport"), r.opt("dest_ip"), r.opt("dest_port"))

    /** A new forward, from the internet to the home network. */
    fun values(f: Forward): Map<String, Any> = mapOf(
        "name" to f.name,
        "src" to "wan",
        "src_dport" to f.externalPort,
        "dest" to "lan",
        "dest_ip" to f.internalIp,
        "dest_port" to f.internalPort.ifBlank { f.externalPort },
        "proto" to f.proto,
        "target" to "DNAT",
        "enabled" to "1",
    )

    /** The options that [f] has other than the forward the form was opened with. */
    fun changes(f: Forward, shown: UciSection): Map<String, Any> = buildMap {
        val was = of(shown)
        if (f.name != was.name) put("name", f.name)
        if (f.proto != was.proto) put("proto", f.proto)
        if (f.externalPort != was.externalPort) put("src_dport", f.externalPort)
        if (f.internalIp != was.internalIp) put("dest_ip", f.internalIp)
        if (f.internalPort != was.internalPort) put("dest_port", f.internalPort.ifBlank { f.externalPort })
    }
}
