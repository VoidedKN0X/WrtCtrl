package com.vknxworks.wrtctrl.data.router

import com.vknxworks.wrtctrl.data.api.UciSection
import com.vknxworks.wrtctrl.data.api.isIpv6

/**
 * A firewall traffic rule as WrtCtrl's editor sees it. Blank [src] is "from this router", blank [dest] is "to this
 * router", "*" is any zone. [srcIp], [destIp] and [destPort] may hold several entries separated by spaces.
 */
data class TrafficRule(
    val name: String,
    val src: String,
    val dest: String,
    val proto: String,
    val srcIp: String,
    val destIp: String,
    val destPort: String,
    val target: String,
)

/** Reading, checking and writing traffic rules. Options the editor doesn't know (ICMP types, limits, times…) are left alone. */
object TrafficRules {
    val TARGETS = listOf("ACCEPT", "REJECT", "DROP")
    val PROTOS = listOf("tcp udp", "tcp", "udp", "icmp", "all")

    enum class Problem { NAME, ZONES, SRC_IP, DEST_IP, PORT }

    /** A new rule's starting point: nothing from the LAN to the internet is refused until the rest is filled in. */
    fun blank(src: String, dest: String) = TrafficRule("", src, dest, "tcp udp", "", "", "", "REJECT")

    /** fw4 knows "tcp udp", "tcpudp", a list, and nothing at all (which means TCP + UDP). */
    internal fun normalProto(raw: List<String>): String {
        val p = raw.flatMap { it.split(' ', ',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
        return when {
            p.isEmpty() || p == listOf("tcpudp") || p.toSet() == setOf("tcp", "udp") -> "tcp udp"
            p.any { it == "all" || it == "any" } -> "all"
            else -> p.joinToString(" ")
        }
    }

    fun of(s: UciSection): TrafficRule = TrafficRule(
        name = s.opt("name"),
        src = s.opt("src"),
        dest = s.opt("dest"),
        proto = normalProto(s.list("proto")),
        srcIp = s.list("src_ip").joinToString(" "),
        destIp = s.list("dest_ip").joinToString(" "),
        destPort = s.list("dest_port").joinToString(" "),
        target = s.opt("target", "DROP").uppercase(),
    )

    /** Ports only mean something for TCP and UDP; the firewall refuses a rule that names one for anything else. */
    fun hasPorts(proto: String): Boolean = proto.split(' ').any { it == "tcp" || it == "udp" }

    private fun words(s: String): List<String> = s.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }

    private fun isIpv4(s: String): Boolean {
        val p = s.split('.')
        return p.size == 4 && p.all { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) && it.toInt() in 0..255 }
    }

    /** An address or a network: 192.168.0.50, 192.168.0.0/24, fd00::1, fd00::/64; "!" in front means "everything but". */
    internal fun isAddress(spec: String): Boolean {
        val s = spec.removePrefix("!")
        val address = s.substringBefore('/')
        val bits = if ('/' in s) s.substringAfter('/').takeIf { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) }?.toInt() ?: return false else null
        return when {
            isIpv4(address) -> bits == null || bits in 0..32
            isIpv6(address) -> bits == null || bits in 0..128
            else -> false
        }
    }

    /** A port (443) or a range (8000-8010). */
    internal fun isPort(spec: String): Boolean {
        val nums = spec.split('-').map { it.toIntOrNull() ?: return false }
        return nums.size in 1..2 && nums.all { it in 1..65535 } && (nums.size == 1 || nums[0] <= nums[1])
    }

    /** What still has to be put right before [r] can be saved; empty when it can. */
    fun problems(r: TrafficRule): Set<Problem> = buildSet {
        val name = r.name.trim()
        if (name.isEmpty() || name.length > 64 || name.any { it.isISOControl() } || name.startsWith(BLOCK_RULE_PREFIX)) add(Problem.NAME)
        // From the router to the router isn't a rule.
        if (r.src.isBlank() && r.dest.isBlank()) add(Problem.ZONES)
        if (!words(r.srcIp).all(::isAddress)) add(Problem.SRC_IP)
        if (!words(r.destIp).all(::isAddress)) add(Problem.DEST_IP)
        if (hasPorts(r.proto) && !words(r.destPort).all(::isPort)) add(Problem.PORT)
    }

    /**
     * True when [r] lets traffic in from a zone that faces the internet ([outside]: the zones that masquerade, or
     * any zone): worth a warning before saving.
     */
    fun letsTheInternetIn(r: TrafficRule, outside: Set<String>): Boolean =
        r.target == "ACCEPT" && (r.src == "*" || r.src in outside)

    private fun oneOrList(s: String): Any = words(s).let { if (it.size == 1) it[0] else it }

    /** The options to set for [r]. Blank ones aren't in here: see [cleared]. */
    fun values(r: TrafficRule): Map<String, Any> = buildMap {
        put("name", r.name.trim())
        if (r.src.isNotBlank()) put("src", r.src)
        if (r.dest.isNotBlank()) put("dest", r.dest)
        put("proto", r.proto)
        if (words(r.srcIp).isNotEmpty()) put("src_ip", oneOrList(r.srcIp))
        if (words(r.destIp).isNotEmpty()) put("dest_ip", oneOrList(r.destIp))
        if (hasPorts(r.proto) && words(r.destPort).isNotEmpty()) put("dest_port", oneOrList(r.destPort))
        put("target", r.target)
    }

    /** What an edit sends: only what [r] has other than [shown], the rule the form was opened with. [now] is the rule on the router. */
    fun editOps(r: TrafficRule, shown: UciSection, now: UciSection): List<UciOp> {
        val was = of(shown)
        fun ports(x: TrafficRule) = if (hasPorts(x.proto)) words(x.destPort) else emptyList()
        val changed = buildSet {
            if (r.name.trim() != was.name) add("name")
            if (r.src != was.src) add("src")
            if (r.dest != was.dest) add("dest")
            if (r.proto != was.proto) { add("proto"); add("icmp_type") }
            if (words(r.srcIp) != words(was.srcIp)) add("src_ip")
            if (words(r.destIp) != words(was.destIp)) add("dest_ip")
            if (ports(r) != ports(was)) add("dest_port")
            if (r.target != was.target) add("target")
        }
        val set = values(r).filterKeys { it in changed }
        val gone = cleared(r, now).filter { it in changed }
        return buildList {
            if (set.isNotEmpty()) add(UciOp.Set("firewall", now.name, set))
            if (gone.isNotEmpty()) add(UciOp.Delete("firewall", now.name, gone))
        }
    }

    /** The options an edited rule must lose because [r] leaves them empty. */
    fun cleared(r: TrafficRule, old: UciSection): List<String> {
        val kept = values(r).keys
        val emptied = listOf("src", "dest", "src_ip", "dest_ip", "dest_port").filter { it !in kept && old.options.containsKey(it) }
        // ICMP types only go with ICMP: a rule moved to another protocol must not keep them.
        val icmp = r.proto.split(' ').any { it.contains("icmp") }
        return if (!icmp && old.options.containsKey("icmp_type")) emptied + "icmp_type" else emptied
    }
}
