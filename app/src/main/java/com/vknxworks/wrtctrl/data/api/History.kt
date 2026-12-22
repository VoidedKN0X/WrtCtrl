package com.vknxworks.wrtctrl.data.api

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/*
 * History from collectd (luci-app-statistics): collectd writes round-robin files under /tmp/rrd/<host>/<plugin>/,
 * and `rrdtool fetch` prints their averages as text. WrtCtrl reads the common ones and draws them itself.
 */

const val RRDTOOL = "/usr/bin/rrdtool"

/** What a history graph shows; decides its title and unit. */
enum class HistoryKind { CPU, LOAD, MEMORY, TRAFFIC, TEMPERATURE, CONNECTIONS, PING }

/** One line of a graph: the round-robin file, which of its values, and what the line is called ([label] is a key the screen turns into words). */
data class HistoryLine(val path: String, val ds: String, val label: String, val invertPercent: Boolean = false)

/** One graph: [instance] tells graphs of the same kind apart (the interface, the core, the pinged host). */
data class HistoryGraph(val kind: HistoryKind, val instance: String, val lines: List<HistoryLine>) {
    val id: String get() = "${kind.name}:$instance"
}

/** The time a graph covers. [seconds] back from now, in about [ROWS] steps. */
enum class HistorySpan(val seconds: Long) {
    HOUR(3_600), DAY(86_400), WEEK(604_800), MONTH(2_678_400), YEAR(31_622_400);

    /** The step to ask for: the span in [ROWS] rows, at least 10 s (collectd's shortest interval in practice). */
    val resolution: Long get() = (seconds / ROWS).coerceAtLeast(10)

    companion object {
        const val ROWS = 144
    }
}

/** What `rrdtool fetch` printed: a column per value name, a row per time (seconds). Missing values are null. */
data class RrdData(val names: List<String>, val times: List<Long>, val columns: List<List<Double?>>) {
    fun column(name: String): List<Double?>? = names.indexOf(name).takeIf { it >= 0 }?.let { columns[it] }
}

/**
 * Parses `rrdtool fetch` output: a line with the value names, then `time: value value …` lines. "nan" and
 * "-nan" (nothing recorded) become null. Returns null when the text isn't a fetch result.
 */
internal fun parseRrdFetch(text: String): RrdData? {
    val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
    val header = lines.firstOrNull()?.takeIf { ':' !in it }?.split(Regex("\\s+")) ?: return null
    if (header.isEmpty()) return null
    val times = ArrayList<Long>()
    val columns = List(header.size) { ArrayList<Double?>() }
    for (line in lines.drop(1)) {
        val t = line.substringBefore(':').trim().toLongOrNull() ?: continue
        val values = line.substringAfter(':').trim().split(Regex("\\s+"))
        if (values.size != header.size) continue
        times += t
        values.forEachIndexed { i, v ->
            // Some builds print a decimal comma.
            columns[i] += v.replace(',', '.').toDoubleOrNull()?.takeIf { it.isFinite() }
        }
    }
    return RrdData(header, times, columns)
}

private val SAFE_NAME = Regex("^[A-Za-z0-9][A-Za-z0-9._@:+-]*$")

/** A directory or file name WrtCtrl is willing to put on rrdtool's command line. */
internal fun isSafeRrdName(name: String): Boolean = SAFE_NAME.matches(name) && ".." !in name

/**
 * The graphs WrtCtrl can draw from collectd's folders: [plugins] maps each folder under the host's directory
 * (e.g. "interface-eth0") to the files in it. Unknown folders are left out; the order is the order on the page.
 */
internal fun historyGraphs(base: String, plugins: Map<String, List<String>>): List<HistoryGraph> {
    val out = ArrayList<HistoryGraph>()
    fun has(dir: String, file: String) = plugins[dir]?.contains(file) == true
    val dirs = plugins.keys.filter(::isSafeRrdName).sorted()
    fun instanceOf(dir: String, plugin: String) = dir.removePrefix(plugin).removePrefix("-")

    // Processor: collectd writes percentages when asked to; the raw tick counters aren't drawn.
    dirs.filter { it == "cpu" || it.startsWith("cpu-") }.forEach { d ->
        val line = when {
            has(d, "percent-active.rrd") -> HistoryLine("$base/$d/percent-active.rrd", "value", "busy")
            has(d, "percent-idle.rrd") -> HistoryLine("$base/$d/percent-idle.rrd", "value", "busy", invertPercent = true)
            else -> null
        }
        if (line != null) out += HistoryGraph(HistoryKind.CPU, instanceOf(d, "cpu"), listOf(line))
    }
    if (has("load", "load.rrd")) {
        out += HistoryGraph(HistoryKind.LOAD, "", listOf(
            HistoryLine("$base/load/load.rrd", "shortterm", "load1"),
            HistoryLine("$base/load/load.rrd", "longterm", "load15"),
        ))
    }
    if (has("memory", "memory-used.rrd")) {
        out += HistoryGraph(HistoryKind.MEMORY, "", listOfNotNull(
            HistoryLine("$base/memory/memory-used.rrd", "value", "used"),
            if (has("memory", "memory-cached.rrd")) HistoryLine("$base/memory/memory-cached.rrd", "value", "cached") else null,
        ))
    }
    dirs.filter { it.startsWith("interface-") && has(it, "if_octets.rrd") }.forEach { d ->
        out += HistoryGraph(HistoryKind.TRAFFIC, instanceOf(d, "interface"), listOf(
            HistoryLine("$base/$d/if_octets.rrd", "rx", "rx"),
            HistoryLine("$base/$d/if_octets.rrd", "tx", "tx"),
        ))
    }
    dirs.filter { it.startsWith("thermal-") }.forEach { d ->
        val file = plugins[d].orEmpty().filter { it.startsWith("temperature") && it.endsWith(".rrd") && isSafeRrdName(it) }.minOrNull() ?: return@forEach
        out += HistoryGraph(HistoryKind.TEMPERATURE, instanceOf(d, "thermal"), listOf(HistoryLine("$base/$d/$file", "value", "temperature")))
    }
    if (has("conntrack", "conntrack.rrd")) {
        out += HistoryGraph(HistoryKind.CONNECTIONS, "", listOf(HistoryLine("$base/conntrack/conntrack.rrd", "value", "connections")))
    }
    plugins["ping"].orEmpty().filter { it.startsWith("ping-") && it.endsWith(".rrd") && isSafeRrdName(it) }.sorted().forEach { f ->
        out += HistoryGraph(HistoryKind.PING, f.removePrefix("ping-").removeSuffix(".rrd"), listOf(HistoryLine("$base/ping/$f", "value", "ping")))
    }
    return out
}

/** A graph's data: the times and one list of values per line (same order as [HistoryGraph.lines]). */
data class HistoryData(val times: List<Long>, val values: List<List<Double?>>) {
    val isEmpty: Boolean get() = times.size < 2 || values.all { v -> v.all { it == null } }
}

/** Puts the fetched files of one graph together; lines of a file that couldn't be read are all gaps. */
internal fun historyData(graph: HistoryGraph, fetched: Map<String, RrdData?>): HistoryData {
    val times = graph.lines.firstNotNullOfOrNull { fetched[it.path]?.times?.takeIf { t -> t.isNotEmpty() } }.orEmpty()
    val values = graph.lines.map { line ->
        val rrd = fetched[line.path]
        val column = rrd?.column(line.ds)?.takeIf { rrd.times == times } ?: List(times.size) { null }
        if (line.invertPercent) column.map { v -> v?.let { (100.0 - it).coerceIn(0.0, 100.0) } } else column
    }
    // rrdtool ends with the row that is still being filled: drop trailing rows without any value.
    var end = times.size
    while (end > 0 && values.all { it[end - 1] == null }) end--
    return HistoryData(times.take(end), values.map { it.take(end) })
}

private const val DEFAULT_RRD_DIR = "/tmp/rrd"

/**
 * The names in a directory on the router: folders when [directories], else files. A directory that isn't there is
 * empty; with [strict] any other failure (no permission, router unreachable) is thrown instead of read as "empty".
 */
private suspend fun UbusClient.names(path: String, directories: Boolean, strict: Boolean = false): List<String> = try {
    call("file", "list", buildJsonObject { put("path", path) }).arr("entries").objects()
        .filter { (it.str("type") == "directory") == directories }
        .map { it.str("name") }
} catch (e: RouterError) {
    if (strict && !(e is RouterError.Ubus && e.code == UbusStatus.NOT_FOUND)) throw e
    emptyList()
}

/** A full `rrdtool fetch` line, to ask the login's permissions about before offering the page. */
const val RRDTOOL_FETCH_EXAMPLE = "$RRDTOOL fetch /tmp/rrd/host/load/load.rrd AVERAGE -r 600 -s -86400"

/** What the router has history for. [hostname] picks the right folder when collectd also stores other hosts' data. */
suspend fun UbusClient.historyGraphs(hostname: String): List<HistoryGraph> {
    val dataDir = runCatching { uciGet("luci_statistics").firstOrNull { it.name == "collectd_rrdtool" }?.opt("DataDir") }.getOrNull()
        ?.takeIf { it.startsWith("/") && it.split('/').drop(1).all(::isSafeRrdName) } ?: DEFAULT_RRD_DIR
    val hosts = names(dataDir, directories = true, strict = true).filter(::isSafeRrdName)
    val host = hosts.firstOrNull { it == hostname } ?: hosts.firstOrNull() ?: return emptyList()
    val base = "$dataDir/$host"
    val plugins = names(base, directories = true).filter(::isSafeRrdName).associateWith { names("$base/$it", directories = false) }
    return historyGraphs(base, plugins)
}

/** One graph's values over [span]. Throws when rrdtool can't be run at all; a single unreadable file is a gap. */
suspend fun UbusClient.history(graph: HistoryGraph, span: HistorySpan): HistoryData {
    val fetched = graph.lines.map { it.path }.distinct().associateWith { path ->
        val res = exec(RRDTOOL, listOf("fetch", path, "AVERAGE", "-r", span.resolution.toString(), "-s", "-${span.seconds}"))
        if (res.code == 0) parseRrdFetch(res.stdout) else null
    }
    return historyData(graph, fetched)
}
