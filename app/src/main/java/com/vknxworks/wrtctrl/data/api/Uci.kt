package com.vknxworks.wrtctrl.data.api

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One uci section with its options (lists as JSON arrays). */
data class UciSection(val name: String, val type: String, val anonymous: Boolean, val index: Int, val options: JsonObject) {
    fun opt(key: String, default: String = ""): String = options.str(key, default)
    fun list(key: String): List<String> = options.strings(key)
    /** A list that may also be written as one option with spaces, such as the MAC addresses of a host. */
    fun words(key: String): List<String> = list(key).flatMap { it.split(' ', '\t') }.filter { it.isNotEmpty() }
    fun flag(key: String, default: Boolean = false): Boolean = options.bool(key, default)
}

/**
 * Reads [config] (optionally only sections of [type]), with this session's unapplied changes, sorted as
 * in the file. Option names starting with "." (uci's own bookkeeping) are left out of [UciSection.options].
 */
suspend fun UbusClient.uciGet(config: String, type: String? = null): List<UciSection> {
    val args = buildJsonObject {
        put("config", config)
        if (type != null) put("type", type)
    }
    val answer = try {
        call("uci", "get", args)
    } catch (e: RouterError.Ubus) {
        // An empty or missing config (no wireless on an x86 router) isn't an error for the caller.
        if (e.code == UbusStatus.NOT_FOUND) return emptyList() else throw e
    }
    // An answer without the settings doesn't mean that there are none.
    val values = answer.obj("values") ?: throw RouterError.NotAsExpected(RouterError.NotAsExpected.Why.UNREADABLE)
    return values.mapNotNull { (name, v) ->
        val o = v as? JsonObject ?: return@mapNotNull null
        UciSection(
            name = o.str(".name", name),
            type = o.str(".type"),
            anonymous = o.bool(".anonymous"),
            index = o.int(".index"),
            options = JsonObject(o.filterKeys { !it.startsWith(".") }),
        )
    }.sortedBy { it.index }
}

/**
 * The sections of [type] as the router has them now, for the moment just before a change: a page may have been open
 * for a while. Anything that doesn't look like uci's own answer is an error here, never "no sections".
 */
suspend fun UbusClient.uciFresh(config: String, type: String): List<UciSection> {
    beforeChange()
    val answer = call("uci", "get", buildJsonObject { put("config", config); put("type", type) })
    val values = answer.obj("values")
    val readable = values != null && values.values.all { v ->
        v is JsonObject && v.str(".type") == type && v.all { (k, o) -> k.startsWith(".") || o.isUciValue() }
    }
    if (values == null || !readable) throw RouterError.NotAsExpected(RouterError.NotAsExpected.Why.UNREADABLE)
    return values.map { (name, v) ->
        val o = v as JsonObject
        UciSection(o.str(".name", name), type, o.bool(".anonymous"), o.int(".index"), JsonObject(o.filterKeys { !it.startsWith(".") }))
    }.sortedBy { it.index }
}

private fun JsonElement.isUciValue(): Boolean = when (this) {
    is JsonArray -> all { it is JsonPrimitive && it !is JsonNull }
    is JsonPrimitive -> this !is JsonNull
    else -> false
}

/**
 * [shown], a section on the page, as it is on the router now. One without a name of its own (cfg0a92bd) is named by the
 * router after its type and its place: when an entry above it is deleted, the same name belongs to another one. So its
 * content has to be the same still, apart from [option], the one that is about to be set.
 */
fun List<UciSection>.now(shown: UciSection, option: String? = null): UciSection =
    firstOrNull { it.name == shown.name && it.type == shown.type && (!shown.anonymous || it.options - option.orEmpty() == shown.options - option.orEmpty()) }
        ?: throw RouterError.NotAsExpected(RouterError.NotAsExpected.Why.GONE)

suspend fun UbusClient.uciFresh(config: String, shown: UciSection, option: String? = null): UciSection = uciFresh(config, shown.type).now(shown, option)

/** Stages switching [shown] on or off with its "enabled" option. */
suspend fun UbusClient.uciEnable(config: String, shown: UciSection, on: Boolean) =
    uciSet(config, uciFresh(config, shown, "enabled").name, mapOf("enabled" to if (on) "1" else "0"))

/** The section of a Wi-Fi network shown on a page, when it still is that network. */
suspend fun UbusClient.uciFresh(shown: WifiIface): UciSection = uciFresh("wireless", "wifi-iface").now(shown)

@JvmName("wifiNow")
internal fun List<UciSection>.now(shown: WifiIface): UciSection =
    firstOrNull { it.name == shown.section && it.opt("ssid") == shown.ssid && shown.radio in it.words("device") }
        ?: throw RouterError.NotAsExpected(RouterError.NotAsExpected.Why.GONE)

private fun valuesObject(values: Map<String, Any>): JsonObject = buildJsonObject {
    values.forEach { (k, v) ->
        when (v) {
            // First: a list the router gave is a List as well, and its texts must not get quotation marks.
            is JsonElement -> put(k, v)
            is String -> put(k, v)
            is Boolean -> put(k, if (v) "1" else "0")
            is Number -> put(k, v.toString())
            is List<*> -> put(k, JsonArray(v.map { JsonPrimitive(it.toString()) }))
            else -> put(k, v.toString())
        }
    }
}

/** Stages option changes on a section (applied later with [UbusClient.uciApply]). */
suspend fun UbusClient.uciSet(config: String, section: String, values: Map<String, Any>) {
    call("uci", "set", buildJsonObject {
        put("config", config)
        put("section", section)
        put("values", valuesObject(values))
    }, write = true)
}

/** Stages a new section and returns its name. */
suspend fun UbusClient.uciAdd(config: String, type: String, values: Map<String, Any>): String =
    call("uci", "add", buildJsonObject {
        put("config", config)
        put("type", type)
        put("values", valuesObject(values))
    }, write = true).str("section")

/** Stages removing a section, or only [options] of it. */
suspend fun UbusClient.uciDelete(config: String, section: String, options: List<String> = emptyList()) {
    call("uci", "delete", buildJsonObject {
        put("config", config)
        put("section", section)
        if (options.isNotEmpty()) put("options", JsonArray(options.map { JsonPrimitive(it) }))
    }, write = true)
}

/** Drops this session's unapplied changes to [config]. */
suspend fun UbusClient.uciRevert(config: String) {
    call("uci", "revert", buildJsonObject { put("config", config) })
}

/** How many unapplied changes this session has, per config. */
suspend fun UbusClient.uciChanges(): Map<String, Int> =
    call("uci", "changes").obj("changes")?.mapNotNull { (k, v) -> (v as? JsonArray)?.let { k to it.size } }?.toMap().orEmpty()

/**
 * Applies the staged changes with OpenWrt's rollback: if [uciConfirm] doesn't arrive within
 * [timeoutSeconds], the router puts the old configuration back by itself.
 */
suspend fun UbusClient.uciApply(timeoutSeconds: Int) {
    call("uci", "apply", buildJsonObject { put("rollback", true); put("timeout", timeoutSeconds) }, write = true)
}

/** Keeps the applied changes (cancels the pending rollback). */
suspend fun UbusClient.uciConfirm() {
    call("uci", "confirm")
}

/** Undoes the applied changes now instead of waiting for the rollback. */
suspend fun UbusClient.uciRollback() {
    call("uci", "rollback")
}
