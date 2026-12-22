package com.vknxworks.wrtctrl.ui.system

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Extension
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.vknxworks.wrtctrl.R
import com.vknxworks.wrtctrl.container
import com.vknxworks.wrtctrl.data.api.HistoryData
import com.vknxworks.wrtctrl.data.api.HistoryGraph
import com.vknxworks.wrtctrl.data.api.HistoryKind
import com.vknxworks.wrtctrl.data.api.HistorySpan
import com.vknxworks.wrtctrl.data.api.RRDTOOL
import com.vknxworks.wrtctrl.data.api.RRDTOOL_FETCH_EXAMPLE
import com.vknxworks.wrtctrl.data.api.exists
import com.vknxworks.wrtctrl.data.api.history
import com.vknxworks.wrtctrl.data.api.historyGraphs
import com.vknxworks.wrtctrl.ui.components.ChartSeries
import com.vknxworks.wrtctrl.ui.components.CtrlCard
import com.vknxworks.wrtctrl.ui.components.CtrlSectionLabel
import com.vknxworks.wrtctrl.ui.components.EmptyState
import com.vknxworks.wrtctrl.ui.components.ErrorCard
import com.vknxworks.wrtctrl.ui.components.LineChart
import com.vknxworks.wrtctrl.ui.components.ScreenTopBar
import com.vknxworks.wrtctrl.ui.components.activeRouter
import com.vknxworks.wrtctrl.ui.components.formatBytes
import com.vknxworks.wrtctrl.ui.components.formatRate
import com.vknxworks.wrtctrl.ui.components.rememberRouterData
import com.vknxworks.wrtctrl.ui.theme.CtrlColors
import com.vknxworks.wrtctrl.ui.theme.Gutter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

/** What the router keeps history for; [hasRrdtool] is false when the program that reads it is missing. */
private data class Catalogue(val hasRrdtool: Boolean, val graphs: List<HistoryGraph>)

private fun HistorySpan.label(): Int = when (this) {
    HistorySpan.HOUR -> R.string.history_span_hour
    HistorySpan.DAY -> R.string.history_span_day
    HistorySpan.WEEK -> R.string.history_span_week
    HistorySpan.MONTH -> R.string.history_span_month
    HistorySpan.YEAR -> R.string.history_span_year
}

@Composable
private fun graphTitle(g: HistoryGraph): String = when (g.kind) {
    HistoryKind.CPU -> if (g.instance.isBlank()) stringResource(R.string.history_cpu) else stringResource(R.string.history_cpu_core, g.instance)
    HistoryKind.LOAD -> stringResource(R.string.history_load)
    HistoryKind.MEMORY -> stringResource(R.string.history_memory)
    HistoryKind.TRAFFIC -> stringResource(R.string.history_traffic, g.instance)
    HistoryKind.TEMPERATURE -> stringResource(R.string.history_temperature, g.instance.removePrefix("thermal_"))
    HistoryKind.CONNECTIONS -> stringResource(R.string.history_connections)
    HistoryKind.PING -> stringResource(R.string.history_ping, g.instance)
}

private fun lineLabel(key: String): Int = when (key) {
    "busy" -> R.string.history_busy
    "load1" -> R.string.history_load1
    "load15" -> R.string.history_load15
    "used" -> R.string.history_used
    "cached" -> R.string.history_cached
    "rx" -> R.string.history_rx
    "tx" -> R.string.history_tx
    "temperature" -> R.string.history_temperature_line
    "connections" -> R.string.history_connections_line
    else -> R.string.history_ping_line
}

private fun formatter(kind: HistoryKind): (Double) -> String = when (kind) {
    HistoryKind.CPU -> { v -> String.format(Locale.getDefault(), "%.0f %%", v) }
    HistoryKind.LOAD -> { v -> String.format(Locale.getDefault(), "%.2f", v) }
    HistoryKind.MEMORY -> { v -> formatBytes(v.toLong()) }
    // collectd stores bytes per second; rates are shown in bits like everywhere else in the app.
    HistoryKind.TRAFFIC -> { v -> formatRate(v * 8) }
    HistoryKind.TEMPERATURE -> { v -> String.format(Locale.getDefault(), "%.1f °C", v) }
    HistoryKind.CONNECTIONS -> { v -> String.format(Locale.getDefault(), "%.0f", v) }
    HistoryKind.PING -> { v -> String.format(Locale.getDefault(), "%.1f ms", v) }
}

/**
 * History graphs from collectd (luci-app-statistics): processor, load, memory, traffic per interface, temperature,
 * connections and ping, over an hour up to a year. Nothing is polled: a graph is read when it comes into view,
 * once per period, and again only on Refresh.
 */
@Composable
fun HistoryScreen() {
    val c = LocalContext.current.container
    val scope = rememberCoroutineScope()
    val active = activeRouter()
    val router = active?.router
    val access by c.sessions.access.collectAsStateWithLifecycle()
    // rpcd lets a login run a command when its permission file names the program or the whole line.
    val allowed = access.acl.canExec(RRDTOOL) || access.acl.canExec(RRDTOOL_FETCH_EXAMPLE)
    val hostname = access.board?.hostname.orEmpty()
    var span by rememberSaveable { mutableStateOf(HistorySpan.DAY) }
    var round by rememberSaveable { mutableIntStateOf(0) }
    val cache = remember(router?.id, round) { mutableStateMapOf<Pair<String, HistorySpan>, HistoryData>() }
    val list = rememberLazyListState()

    val catalogue = rememberRouterData(0, round) { client ->
        if (!client.exists(RRDTOOL)) Catalogue(false, emptyList()) else Catalogue(true, client.historyGraphs(hostname))
    }
    val found = catalogue.value

    Column(Modifier.fillMaxSize()) {
        ScreenTopBar(stringResource(R.string.sys_history)) {
            IconButton(onClick = { round++ }) { Icon(Icons.Outlined.Refresh, stringResource(R.string.history_refresh)) }
        }
        when {
            !allowed -> EmptyState(Icons.Outlined.Timeline, stringResource(R.string.sys_history), stringResource(R.string.not_allowed_here))
            found == null -> {
                catalogue.error?.let { ErrorCard(it, router?.host.orEmpty(), onRetry = { catalogue.refresh() }) }
                    ?: Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = CtrlColors.Accent) }
            }
            !found.hasRrdtool -> EmptyState(Icons.Outlined.Extension, stringResource(R.string.history_no_rrdtool_title), stringResource(R.string.history_no_rrdtool_body))
            found.graphs.isEmpty() -> EmptyState(Icons.Outlined.Timeline, stringResource(R.string.history_empty_title), stringResource(R.string.history_empty_body))
            else -> {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = Gutter, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    HistorySpan.entries.forEach { s ->
                        FilterChip(selected = span == s, onClick = { span = s }, label = { Text(stringResource(s.label())) })
                    }
                }
                LazyColumn(Modifier.fillMaxSize().navigationBarsPadding(), state = list, contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(found.graphs, key = { it.id }) { g ->
                        GraphCard(g, span, cache[g.id to span]) { client -> cache[g.id to span] = client.history(g, span) }
                    }
                    item("footer") {
                        Text(
                            stringResource(R.string.history_footer),
                            style = MaterialTheme.typography.bodySmall,
                            color = CtrlColors.Muted,
                            modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GraphCard(g: HistoryGraph, span: HistorySpan, data: HistoryData?, load: suspend (com.vknxworks.wrtctrl.data.api.UbusClient) -> Unit) {
    val client = activeRouter()?.client
    val scope = rememberCoroutineScope()
    var failed by remember(g.id, span) { mutableStateOf(false) }
    suspend fun fetch() {
        val cl = client ?: return
        failed = false
        try {
            load(cl)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
        }
    }
    LaunchedEffect(g.id, span, client) { if (data == null) fetch() }

    Column(Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp)) {
        CtrlSectionLabel(graphTitle(g), Modifier.padding(start = 16.dp, bottom = 8.dp))
        CtrlCard {
            // The same height whatever is inside, so the page doesn't jump while graphs arrive.
            Box(Modifier.fillMaxWidth().heightIn(min = 196.dp), contentAlignment = Alignment.Center) {
                when {
                    data != null && !data.isEmpty -> LineChart(
                        times = data.times,
                        series = g.lines.mapIndexed { i, line -> ChartSeries(stringResource(lineLabel(line.label)), data.values[i]) },
                        format = formatter(g.kind),
                        yMax = if (g.kind == HistoryKind.CPU) 100.0 else null,
                    )
                    data != null -> Text(stringResource(R.string.history_no_data), style = MaterialTheme.typography.bodyMedium, color = CtrlColors.Muted)
                    failed -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.history_failed), style = MaterialTheme.typography.bodyMedium, color = CtrlColors.Muted)
                        TextButton(onClick = { scope.launch { fetch() } }) { Text(stringResource(R.string.retry)) }
                    }
                    else -> CircularProgressIndicator(color = CtrlColors.Accent)
                }
            }
        }
    }
}
