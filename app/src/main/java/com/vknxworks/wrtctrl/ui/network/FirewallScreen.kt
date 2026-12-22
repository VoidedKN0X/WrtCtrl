package com.vknxworks.wrtctrl.ui.network

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.TextButton
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import com.vknxworks.wrtctrl.data.api.uciAdd
import com.vknxworks.wrtctrl.data.api.uciDelete
import com.vknxworks.wrtctrl.data.router.BlockRules
import com.vknxworks.wrtctrl.data.router.TrafficRule
import com.vknxworks.wrtctrl.data.router.TrafficRules
import com.vknxworks.wrtctrl.ui.components.ChoiceSheet
import com.vknxworks.wrtctrl.ui.components.ConfirmDialog
import com.vknxworks.wrtctrl.ui.components.CtrlDialog
import com.vknxworks.wrtctrl.ui.components.CtrlTextField
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.vknxworks.wrtctrl.R
import com.vknxworks.wrtctrl.ui.components.ErrorCard
import com.vknxworks.wrtctrl.ui.components.Group
import com.vknxworks.wrtctrl.ui.components.GroupRow
import com.vknxworks.wrtctrl.ui.components.ScreenTopBar
import com.vknxworks.wrtctrl.ui.components.activeRouter
import com.vknxworks.wrtctrl.ui.components.rememberRouterData
import com.vknxworks.wrtctrl.ui.theme.CtrlColors
import androidx.compose.material.icons.outlined.Security
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.wrtctrl.container
import com.vknxworks.wrtctrl.data.api.UciSection
import com.vknxworks.wrtctrl.data.api.uciGet
import com.vknxworks.wrtctrl.data.api.uciSet
import com.vknxworks.wrtctrl.ui.components.GroupSwitch
import kotlinx.coroutines.launch

/** "tcp udp" → "TCP + UDP"; nothing set → null (any protocol, or fw4's default for a rule with ports). */
internal fun ruleProto(raw: List<String>): String? {
    val parts = raw.flatMap { it.split(' ', ',') }.map { it.trim().lowercase() }.filter { it.isNotEmpty() }
    if (parts.isEmpty() || parts == listOf("all") || parts == listOf("any")) return null
    if (parts == listOf("tcpudp")) return "TCP + UDP"
    return parts.joinToString(" + ") { it.uppercase() }
}

/** One line for a firewall rule: where from, where to, protocol, ports and what happens. */
@Composable
private fun ruleSummary(r: UciSection): String {
    val src = r.opt("src")
    val dest = r.opt("dest")
    val from = when {
        src.isBlank() -> stringResource(R.string.fw_this_router)
        src == "*" -> stringResource(R.string.fw_any_zone)
        else -> src
    }
    val to = when {
        dest.isBlank() -> stringResource(R.string.fw_this_router)
        dest == "*" -> stringResource(R.string.fw_any_zone)
        else -> dest
    }
    val ports = r.list("dest_port").joinToString(", ")
    return listOfNotNull(
        stringResource(R.string.fw_from_to, from, to),
        ruleProto(r.list("proto")),
        if (ports.isNotBlank()) stringResource(R.string.fw_port, ports) else null,
        r.opt("target", "DROP").uppercase(),
    ).joinToString(" · ")
}

/** Firewall: the default policies, the zones with what they forward to, and the traffic rules with a switch each. */
@Composable
fun FirewallScreen() {
    val context = LocalContext.current
    val c = context.container
    val scope = rememberCoroutineScope()
    val active = activeRouter()
    val router = active?.router
    val access by c.sessions.access.collectAsStateWithLifecycle()
    val canEdit = router?.readOnly == false && access.acl.canApply && access.acl.canWriteUci("firewall")

    val data = rememberRouterData { client -> client.uciGet("firewall") }
    val all = data.value
    // The rule being added (section null) or changed; picking which one to change; the one about to be deleted.
    var editing by remember { mutableStateOf<Pair<UciSection?, TrafficRule>?>(null) }
    var choosing by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<UciSection?>(null) }
    val zoneNames = all.orEmpty().filter { it.type == "zone" }.map { z -> z.opt("name").ifBlank { z.name } }
    val outside = all.orEmpty().filter { it.type == "zone" && it.flag("masq") }.map { z -> z.opt("name").ifBlank { z.name } }.toSet()
    // Rules that block a device belong to Blocked devices and are changed there.
    val editable = all.orEmpty().filter { it.type == "rule" && !BlockRules.isOurs(it) }

    fun applyChange(what: String, stage: suspend com.vknxworks.wrtctrl.data.api.UbusClient.() -> Unit) {
        val client = active?.client ?: return
        scope.launch {
            c.changes.apply(client, what, stage = stage)
            data.refresh()
        }
    }

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(R.string.net_firewall)) {
            if (canEdit && all != null) {
                IconButton(onClick = { editing = null to TrafficRules.blank(if ("lan" in zoneNames) "lan" else zoneNames.firstOrNull().orEmpty(), if ("wan" in zoneNames) "wan" else "*") }) {
                    Icon(Icons.Outlined.Add, stringResource(R.string.fw_rule_add))
                }
            }
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 24.dp)) {
            data.error?.let { ErrorCard(it, router?.host.orEmpty(), onRetry = { data.refresh() }) }
            if (all == null) return@Column
            val defaults = all.firstOrNull { it.type == "defaults" }
            val zones = all.filter { it.type == "zone" }
            val forwardings = all.filter { it.type == "forwarding" }
            val rules = all.filter { it.type == "rule" }

            if (defaults != null) {
                Group(stringResource(R.string.fw_defaults)) {
                    GroupRow(
                        stringResource(R.string.fw_policies),
                        stringResource(R.string.fw_policy_line, defaults.opt("input", "REJECT").uppercase(), defaults.opt("output", "REJECT").uppercase(), defaults.opt("forward", "REJECT").uppercase()),
                        icon = Icons.Outlined.Security,
                    )
                }
            }

            Group(stringResource(R.string.fw_zones, zones.size)) {
                if (zones.isEmpty()) GroupRow(stringResource(R.string.fw_zones_none))
                zones.forEach { z ->
                    val name = z.opt("name").ifBlank { z.name }
                    val to = forwardings.filter { it.opt("src") == name }.map { it.opt("dest") }.filter { it.isNotBlank() }
                    val networks = z.list("network").flatMap { it.split(' ') }.filter { it.isNotBlank() }
                    val lines = buildList {
                        add(stringResource(R.string.fw_policy_line, z.opt("input", "DROP").uppercase(), z.opt("output", "DROP").uppercase(), z.opt("forward", "DROP").uppercase()))
                        if (networks.isNotEmpty()) add(stringResource(R.string.fw_zone_networks, networks.joinToString(", ")))
                        add(if (to.isEmpty()) stringResource(R.string.fw_zone_forwards_none) else stringResource(R.string.fw_zone_forwards, to.joinToString(", ")))
                        if (z.flag("masq")) add(stringResource(R.string.fw_zone_masq))
                    }
                    GroupRow(name, lines.joinToString("\n"), icon = Icons.Outlined.Shield)
                }
            }

            Group(stringResource(R.string.fw_rules, rules.size)) {
                if (rules.isEmpty()) GroupRow(stringResource(R.string.fw_rules_none))
                rules.forEach { r ->
                    val name = r.opt("name").ifBlank { r.name }
                    GroupSwitch(name, ruleSummary(r), checked = r.flag("enabled", true)) { on ->
                        val client = active?.client ?: return@GroupSwitch
                        if (!canEdit) return@GroupSwitch
                        scope.launch {
                            c.changes.apply(client, context.getString(if (on) R.string.change_rule_on else R.string.change_rule_off, name)) {
                                uciSet("firewall", r.name, mapOf("enabled" to if (on) "1" else "0"))
                            }
                            data.refresh()
                        }
                    }
                }
                if (canEdit && editable.isNotEmpty()) {
                    GroupRow(stringResource(R.string.fw_rule_edit), icon = Icons.Outlined.Edit, showChevron = true, onClick = { choosing = true })
                }
            }
            Text(
                stringResource(if (canEdit) R.string.fw_footer else R.string.not_allowed_here),
                style = MaterialTheme.typography.bodySmall,
                color = CtrlColors.Muted,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
            )
        }
    }

    RuleEditing(editable, zoneNames, outside, choosing, editing, deleting, { choosing = it }, { editing = it }, { deleting = it }, ::applyChange)
}

/** The sheet, dialogs and confirmation behind adding, changing and deleting a traffic rule. */
@Composable
private fun RuleEditing(
    editable: List<UciSection>,
    zones: List<String>,
    outside: Set<String>,
    choosing: Boolean,
    editing: Pair<UciSection?, TrafficRule>?,
    deleting: UciSection?,
    onChoosing: (Boolean) -> Unit,
    onEditing: (Pair<UciSection?, TrafficRule>?) -> Unit,
    onDeleting: (UciSection?) -> Unit,
    applyChange: (String, suspend com.vknxworks.wrtctrl.data.api.UbusClient.() -> Unit) -> Unit,
) {
    val context = LocalContext.current
    if (choosing) {
        ChoiceSheet(
            stringResource(R.string.fw_rule_edit),
            editable.map { r -> r to r.opt("name").ifBlank { r.name } },
            selected = null,
            onDismiss = { onChoosing(false) },
        ) { r -> onChoosing(false); onEditing(r to TrafficRules.of(r)) }
    }
    editing?.let { (section, rule) ->
        RuleDialog(
            rule, isNew = section == null, zones = zones, outside = outside,
            onDismiss = { onEditing(null) },
            onDelete = if (section != null) ({ onEditing(null); onDeleting(section) }) else null,
        ) { out ->
            onEditing(null)
            val values = TrafficRules.values(out)
            if (section == null) {
                applyChange(context.getString(R.string.change_rule_added, out.name.trim())) { uciAdd("firewall", "rule", values + ("enabled" to "1")) }
            } else {
                val gone = TrafficRules.cleared(out, section)
                applyChange(context.getString(R.string.change_rule_changed, out.name.trim())) {
                    uciSet("firewall", section.name, values)
                    if (gone.isNotEmpty()) uciDelete("firewall", section.name, gone)
                }
            }
        }
    }
    deleting?.let { r ->
        val name = r.opt("name").ifBlank { r.name }
        ConfirmDialog(
            title = stringResource(R.string.fw_rule_delete),
            body = stringResource(R.string.fw_rule_delete_body, name),
            confirmLabel = stringResource(R.string.remove),
            onDismiss = { onDeleting(null) },
            onConfirm = {
                onDeleting(null)
                applyChange(context.getString(R.string.change_rule_removed, name)) { uciDelete("firewall", r.name) }
            },
        )
    }
}

@Composable
private fun zoneLabel(zone: String, blank: Int): String = when (zone) {
    "" -> stringResource(blank)
    "*" -> stringResource(R.string.fw_any_zone)
    else -> zone
}

@Composable
private fun targetLabel(target: String): String = when (target) {
    "ACCEPT" -> stringResource(R.string.fw_target_accept)
    "REJECT" -> stringResource(R.string.fw_target_reject)
    "DROP" -> stringResource(R.string.fw_target_drop)
    else -> target
}

@Composable
private fun protoChipLabel(p: String): String = when (p) {
    "tcp udp" -> stringResource(R.string.proto_tcp_udp)
    "all" -> stringResource(R.string.fw_proto_all)
    else -> p.uppercase()
}

@Composable
private fun <T> ChipChoice(title: String, options: List<T>, selected: T, label: @Composable (T) -> String, onPick: (T) -> Unit) {
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge, color = CtrlColors.Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { o -> FilterChip(selected = o == selected, onClick = { onPick(o) }, label = { Text(label(o)) }) }
        }
    }
}

/** One traffic rule: what it's called, what happens, between which zones, and optionally which addresses and ports. */
@Composable
private fun RuleDialog(
    initial: TrafficRule,
    isNew: Boolean,
    zones: List<String>,
    outside: Set<String>,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    onSave: (TrafficRule) -> Unit,
) {
    var r by remember { mutableStateOf(initial) }
    val problems = TrafficRules.problems(r)
    // A zone or protocol the rule already has stays on offer, also when it isn't one of the usual ones.
    val from = (listOf("") + zones + "*" + r.src).distinct()
    val to = (listOf("") + zones + "*" + r.dest).distinct()
    val protos = (TrafficRules.PROTOS + r.proto).distinct()
    CtrlDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Security, null) },
        title = { Text(stringResource(if (isNew) R.string.fw_rule_add else R.string.fw_rule_edit_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                CtrlTextField(value = r.name, onValueChange = { r = r.copy(name = it) }, label = { Text(stringResource(R.string.field_name_plain)) }, isError = r.name.isNotEmpty() && TrafficRules.Problem.NAME in problems, singleLine = true, modifier = Modifier.fillMaxWidth())
                ChipChoice(stringResource(R.string.fw_rule_action), TrafficRules.TARGETS, r.target, { targetLabel(it) }) { r = r.copy(target = it) }
                ChipChoice(stringResource(R.string.fw_rule_from), from, r.src, { zoneLabel(it, R.string.fw_this_router) }) { r = r.copy(src = it) }
                ChipChoice(stringResource(R.string.fw_rule_to), to, r.dest, { zoneLabel(it, R.string.fw_this_router) }) { r = r.copy(dest = it) }
                if (TrafficRules.Problem.ZONES in problems) {
                    Text(stringResource(R.string.fw_rule_zones_invalid), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Error)
                }
                ChipChoice(stringResource(R.string.fw_rule_proto), protos, r.proto, { protoChipLabel(it) }) { r = r.copy(proto = it) }
                CtrlTextField(value = r.srcIp, onValueChange = { r = r.copy(srcIp = it) }, label = { Text(stringResource(R.string.field_src_ip)) }, isError = TrafficRules.Problem.SRC_IP in problems, supportingText = { Text(stringResource(R.string.fw_addr_hint)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                CtrlTextField(value = r.destIp, onValueChange = { r = r.copy(destIp = it) }, label = { Text(stringResource(R.string.field_dest_ip)) }, isError = TrafficRules.Problem.DEST_IP in problems, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                if (TrafficRules.hasPorts(r.proto)) {
                    CtrlTextField(value = r.destPort, onValueChange = { r = r.copy(destPort = it) }, label = { Text(stringResource(R.string.field_dest_port)) }, isError = TrafficRules.Problem.PORT in problems, supportingText = { Text(stringResource(R.string.port_hint)) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false), modifier = Modifier.fillMaxWidth())
                }
                if (TrafficRules.letsTheInternetIn(r, outside)) {
                    Text(stringResource(R.string.fw_rule_internet_warning), style = MaterialTheme.typography.bodySmall, color = CtrlColors.Warn)
                }
                if (onDelete != null) {
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.fw_rule_delete), color = CtrlColors.Error) }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSave(r) }, enabled = problems.isEmpty() && (isNew || r != initial)) { Text(stringResource(R.string.save_changes)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
