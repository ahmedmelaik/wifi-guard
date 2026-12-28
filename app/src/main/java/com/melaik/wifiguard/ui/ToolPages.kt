package com.melaik.wifiguard.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.melaik.wifiguard.MainViewModel
import com.melaik.wifiguard.R
import com.melaik.wifiguard.WifiConnection
import com.melaik.wifiguard.info.AppUsage
import com.melaik.wifiguard.info.BandReport
import com.melaik.wifiguard.info.Channels
import com.melaik.wifiguard.info.LiveLink
import com.melaik.wifiguard.info.NetworkDetails
import com.melaik.wifiguard.info.Provider
import com.melaik.wifiguard.info.Security
import com.melaik.wifiguard.info.SpeedResult
import com.melaik.wifiguard.info.flag
import java.util.Locale
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun ToolPage(
    tool: Tool,
    viewModel: MainViewModel,
    live: LiveLink,
    wifi: WifiConnection?,
    canReadNames: Boolean,
    visit: Int,
    permissions: PermissionActions,
    modifier: Modifier = Modifier,
) = Page(modifier) {
    when (tool) {
        Tool.TRAFFIC -> {
            var days by rememberSaveable { mutableIntStateOf(1) }
            var usage by remember { mutableStateOf<List<AppUsage>?>(null) }
            val allowed = remember(visit) { viewModel.traffic.isAllowed() }
            LaunchedEffect(days, allowed) {
                usage = null
                if (allowed) usage = viewModel.appUsage(days)
            }
            if (allowed) Traffic(usage, days) { days = it } else Ask(R.string.usage_body, R.string.open_settings, permissions.openUsageSettings)
        }
        Tool.SIGNAL -> {
            val history = remember { mutableStateListOf<Int>() }
            LaunchedEffect(live) {
                live.dbm?.let {
                    history += it
                    if (history.size > 60) history.removeAt(0)
                }
            }
            Signal(live, history)
        }
        Tool.SPEED -> {
            val result by viewModel.speed.collectAsStateWithLifecycle()
            DisposableEffect(Unit) { onDispose { viewModel.stopSpeedTest() } }
            Speed(result, viewModel::startSpeedTest)
        }
        Tool.SECURITY -> SecurityCheck(live.security, wifi?.details?.privateDns, remember(visit, wifi) { viewModel.isVpnOn() })
        Tool.CHANNELS -> if (canReadNames) {
            var reports by remember { mutableStateOf<List<BandReport>>(emptyList()) }
            LaunchedEffect(visit) {
                viewModel.phone.requestNearbyScan()
                while (true) {
                    reports = Channels.analyse(viewModel.phone.nearby())
                    delay(3_000)
                }
            }
            ChannelList(reports)
        } else if (viewModel.phone.isLocationOn()) {
            Ask(R.string.need_location, R.string.allow, permissions.allowLocation)
        } else {
            Ask(R.string.location_off, R.string.open_settings, permissions.openLocationSettings)
        }
        Tool.DETAILS -> if (wifi == null) Text(stringResource(R.string.no_wifi_body)) else DetailsPage(viewModel, wifi, live)
    }
}

@Composable
internal fun Page(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 8.dp, bottom = 24.dp),
    content = content,
)

@Composable
private fun Ask(@StringRes body: Int, @StringRes action: Int, onClick: () -> Unit) = Card {
    Text(stringResource(body))
    Spacer(Modifier.height(16.dp))
    Button(onClick, Modifier.fillMaxWidth()) { Text(stringResource(action)) }
}

@Composable
internal fun Traffic(usage: List<AppUsage>?, days: Int, onDays: (Int) -> Unit) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(days == 1, { onDays(1) }, { Text(stringResource(R.string.today)) })
        FilterChip(days == 30, { onDays(30) }, { Text(stringResource(R.string.days_30)) })
    }
    Spacer(Modifier.height(8.dp))
    if (usage == null) {
        CircularProgressIndicator(Modifier.padding(24.dp))
        return
    }
    if (usage.isEmpty()) Text(stringResource(R.string.usage_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
    val most = usage.maxOfOrNull { it.total } ?: 1
    usage.take(50).forEach { app ->
        Column(Modifier.padding(vertical = 10.dp)) {
            Row {
                Text(app.name, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(size(app.total), fontWeight = FontWeight.SemiBold)
            }
            Spacer(Modifier.height(6.dp))
            Bar(app.total.toFloat() / most)
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.usage_row, size(app.wifiBytes), size(app.mobileBytes)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Bar(share: Float, strong: Boolean = true) = Box(
    Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
) {
    val color = if (strong) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.fillMaxWidth(share.coerceIn(0f, 1f)).height(8.dp).clip(RoundedCornerShape(4.dp)).background(color))
}

@Composable
internal fun Signal(live: LiveLink, history: List<Int>) = Card {
    val dbm = live.dbm
    val quality = when {
        dbm == null -> R.string.unknown_value
        dbm >= -55 -> R.string.signal_great
        dbm >= -67 -> R.string.signal_good
        dbm >= -78 -> R.string.signal_fair
        else -> R.string.signal_poor
    }
    Text(dbm?.let { "\u2066$it dBm\u2069" } ?: "–", fontSize = 48.sp, lineHeight = 56.sp, fontWeight = FontWeight.Bold)
    Text(stringResource(quality), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    Spacer(Modifier.height(20.dp))
    val line = MaterialTheme.colorScheme.primary
    val grid = MaterialTheme.colorScheme.outlineVariant
    Canvas(Modifier.fillMaxWidth().height(160.dp)) {
        // From -95 dBm at the bottom to -30 dBm at the top.
        fun y(value: Int) = size.height * (1 - ((value + 95) / 65f).coerceIn(0f, 1f))
        listOf(-90, -70, -50, -30).forEach { drawLine(grid, Offset(0f, y(it)), Offset(size.width, y(it)), 1.dp.toPx()) }
        val step = size.width / 59
        val start = size.width - step * (history.size - 1).coerceAtLeast(0)
        val path = Path()
        history.forEachIndexed { i, value -> if (i == 0) path.moveTo(start, y(value)) else path.lineTo(start + i * step, y(value)) }
        drawPath(path, line, style = Stroke(3.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        history.lastOrNull()?.let { drawCircle(line, 5.dp.toPx(), Offset(size.width, y(it))) }
    }
    Spacer(Modifier.height(16.dp))
    Text(stringResource(R.string.signal_tip), color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
internal fun Speed(result: SpeedResult?, onStart: () -> Unit) = Card {
    val stage = result?.stage
    val running = stage == SpeedResult.Stage.LATENCY || stage == SpeedResult.Stage.DOWNLOAD || stage == SpeedResult.Stage.UPLOAD
    SpeedRow(R.string.download, result?.downMbps?.let { mbps(it) })
    SpeedRow(R.string.upload, result?.upMbps?.let { mbps(it) })
    SpeedRow(R.string.delay_label, result?.latencyMs?.let { "\u2066$it ms\u2069" })
    Spacer(Modifier.height(16.dp))
    if (stage == SpeedResult.Stage.FAILED) {
        Text(stringResource(R.string.speed_failed), color = MaterialTheme.colorScheme.error)
        Spacer(Modifier.height(16.dp))
    }
    if (running) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
    } else {
        Button(onStart, Modifier.fillMaxWidth()) {
            Text(stringResource(if (result == null) R.string.speed_start else R.string.speed_again))
        }
    }
    Spacer(Modifier.height(16.dp))
    Text(
        stringResource(R.string.speed_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private fun mbps(value: Double) = "\u2066${"%.1f".format(Locale.ENGLISH, value)} Mbps\u2069"

@Composable
private fun SpeedRow(@StringRes label: Int, value: String?) = Row(
    Modifier.fillMaxWidth().padding(vertical = 8.dp),
    verticalAlignment = Alignment.CenterVertically,
) {
    Text(stringResource(label), Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value ?: "–", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
}

@Composable
internal fun SecurityCheck(security: Security?, privateDns: Boolean?, vpnOn: Boolean) {
    val name = security?.label.orEmpty()
    when (security) {
        null -> Finding(null, R.string.check_encryption, stringResource(R.string.sec_unknown))
        Security.OPEN -> Finding(false, R.string.check_encryption, stringResource(R.string.sec_open))
        Security.WEP, Security.WPA -> Finding(false, R.string.check_encryption, stringResource(R.string.sec_old, name))
        else -> Finding(true, R.string.check_encryption, stringResource(R.string.sec_good, name))
    }
    if (privateDns != null) {
        Finding(if (privateDns) true else null, R.string.detail_dns, stringResource(if (privateDns) R.string.dns_private else R.string.dns_plain))
    }
    Finding(null, R.string.vpn, stringResource(if (vpnOn) R.string.vpn_on else R.string.vpn_off))
}

/** Good is true, bad is false, and null is for something worth knowing. */
@Composable
private fun Finding(good: Boolean?, @StringRes title: Int, body: String) = Card(Modifier.padding(bottom = 10.dp)) {
    @DrawableRes val icon = when (good) {
        true -> R.drawable.ic_check
        false -> R.drawable.ic_warning
        null -> R.drawable.ic_info
    }
    val color = when (good) {
        true -> MaterialTheme.colorScheme.primary
        false -> MaterialTheme.colorScheme.error
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row {
        Icon(painterResource(icon), null, tint = color)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(stringResource(title), fontWeight = FontWeight.SemiBold)
            Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
internal fun ChannelList(reports: List<BandReport>) {
    if (reports.isEmpty()) Text(stringResource(R.string.channel_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
    reports.forEach { report ->
        Card(Modifier.padding(bottom = 10.dp)) {
            Text("\u2066${report.band.label}\u2069", color = MaterialTheme.colorScheme.onSurfaceVariant)
            val stay = report.mine == report.best
            Text(
                stringResource(if (stay) R.string.channel_stay else R.string.channel_best, report.best),
                style = MaterialTheme.typography.titleLarge,
            )
            if (report.mine != null && !stay) {
                Text(stringResource(R.string.channel_mine, report.mine), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Spacer(Modifier.height(12.dp))
            val most = report.channels.maxOf { it.load }.coerceAtLeast(100)
            report.channels.forEach {
                Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.channel_row, it.channel),
                        Modifier.width(110.dp),
                        fontWeight = if (it.channel == report.mine) FontWeight.Bold else null,
                    )
                    Box(Modifier.weight(1f)) { Bar(it.load.toFloat() / most, strong = it.channel != report.best) }
                    Text("${it.networks}", Modifier.padding(start = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

/** What the details page looks up while it is open. */
internal data class Lookup(
    val provider: Provider? = null,
    val loading: Boolean = true,
    val internetMs: Int? = null,
    val routerMs: Int? = null,
    val pinged: Boolean = false,
)

private const val PING_TARGET = "8.8.8.8"

@Composable
private fun DetailsPage(viewModel: MainViewModel, wifi: WifiConnection, live: LiveLink) {
    var lookup by remember(wifi.network) { mutableStateOf(Lookup()) }
    var attempt by remember { mutableIntStateOf(0) }
    LaunchedEffect(wifi.network, attempt) {
        lookup = lookup.copy(loading = true)
        val provider = viewModel.provider(wifi)
        lookup = lookup.copy(provider = provider, loading = false)
    }
    LifecycleResumeEffect(wifi.network) {
        val job = lifecycleScope.launch {
            while (true) {
                val internet = async { viewModel.ping(wifi, PING_TARGET) }
                val router = async { wifi.target.gatewayIp?.let { viewModel.ping(wifi, it) } }
                val internetMs = internet.await()
                val routerMs = router.await()
                lookup = lookup.copy(internetMs = internetMs, routerMs = routerMs, pinged = true)
                delay(3_000)
            }
        }
        onPauseOrDispose { job.cancel() }
    }
    Details(wifi.details, live, lookup) { attempt++ }
}

@Composable
internal fun Details(details: NetworkDetails, live: LiveLink, lookup: Lookup, onRetry: () -> Unit) {
    SectionTitle(stringResource(R.string.provider_title))
    Card {
        val provider = lookup.provider
        when {
            provider != null -> ProviderRows(provider)
            lookup.loading -> Text(stringResource(R.string.provider_loading), color = MaterialTheme.colorScheme.onSurfaceVariant)
            else -> {
                Text(stringResource(R.string.provider_failed), color = MaterialTheme.colorScheme.onSurfaceVariant)
                TextButton(onRetry) { Text(stringResource(R.string.try_again)) }
            }
        }
    }

    SectionTitle(stringResource(R.string.ping_title))
    Card {
        Detail(R.string.ping_internet, pingText(lookup.internetMs, lookup.pinged))
        if (details.gateway != null) Detail(R.string.detail_router, pingText(lookup.routerMs, lookup.pinged))
    }

    SectionTitle(stringResource(R.string.config_title))
    Card {
        details.interfaceName?.let { Detail(R.string.detail_interface, it, latin = true) }
        details.ip?.let { Detail(R.string.detail_internal_ip, it, latin = true) }
        details.prefixLength?.let { Detail(R.string.detail_prefix, "/$it", latin = true) }
        details.gateway?.let { Detail(R.string.detail_router, it, latin = true) }
        if (details.dns.isNotEmpty()) Detail(R.string.detail_dns, details.dns.joinToString("\n"), latin = true)
        live.linkMbps?.let { Detail(R.string.detail_link, "$it Mbps", latin = true) }
        live.frequency?.let { frequency ->
            Detail(R.string.detail_frequency, "$frequency MHz", latin = true)
            Channels.channel(frequency)?.let { Detail(R.string.detail_channel, "$it") }
        }
        details.mtu?.let { Detail(R.string.detail_mtu, "$it") }
    }
}

@Composable
private fun ProviderRows(provider: Provider) {
    provider.name?.let { Detail(R.string.provider_name, it, latin = true) }
    provider.asn?.let { Detail(R.string.provider_asn, "AS$it", latin = true) }
    provider.countryCode?.let {
        val language = LocalConfiguration.current.locales[0]
        Detail(R.string.provider_country, "${flag(it)} ${Locale("", it).getDisplayCountry(language)}")
    }
    provider.region?.let { Detail(R.string.provider_region, it, latin = true) }
    provider.city?.let { Detail(R.string.provider_city, it, latin = true) }
    Detail(R.string.external_ip, provider.ip, latin = true)
    provider.ipv6?.let { Detail(R.string.external_ipv6, it, latin = true) }
}

@Composable
private fun pingText(ms: Int?, done: Boolean): String = when {
    ms != null -> "\u2066$ms ms\u2069"
    done -> stringResource(R.string.ping_none)
    else -> "…"
}
