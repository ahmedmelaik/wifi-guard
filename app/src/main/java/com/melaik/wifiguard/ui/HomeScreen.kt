package com.melaik.wifiguard.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.melaik.wifiguard.BuildConfig
import com.melaik.wifiguard.R
import com.melaik.wifiguard.info.Channels
import com.melaik.wifiguard.info.LiveLink
import com.melaik.wifiguard.info.PhoneStatus
import com.melaik.wifiguard.info.Security

enum class Tool(@StringRes val title: Int, @StringRes val body: Int, @DrawableRes val icon: Int) {
    TRAFFIC(R.string.tool_traffic, R.string.tool_traffic_body, R.drawable.ic_traffic),
    SIGNAL(R.string.tool_signal, R.string.tool_signal_body, R.drawable.ic_signal),
    SPEED(R.string.tool_speed, R.string.tool_speed_body, R.drawable.ic_speed),
    SECURITY(R.string.tool_security, R.string.tool_security_body, R.drawable.ic_shield),
    CHANNELS(R.string.tool_channels, R.string.tool_channels_body, R.drawable.ic_channels),
    DETAILS(R.string.tool_details, R.string.tool_details_body, R.drawable.ic_info),
}

@Composable
fun HomeScreen(
    connected: Boolean,
    live: LiveLink,
    phone: PhoneStatus,
    devices: Int?,
    canReadNames: Boolean,
    onAllowNames: () -> Unit,
    onDevices: () -> Unit,
    onWifiSettings: () -> Unit,
    onTool: (Tool) -> Unit,
    onPrivacy: () -> Unit,
    onWebsite: () -> Unit,
    modifier: Modifier = Modifier,
    scroll: ScrollState = rememberScrollState(),
) {
    Column(
        modifier.fillMaxSize().verticalScroll(scroll).padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 24.dp),
    ) {
        Card {
            if (connected) {
                Network(live, devices, canReadNames, onAllowNames, onDevices)
            } else {
                Text(stringResource(R.string.no_wifi_title), style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(8.dp))
                Text(stringResource(R.string.no_wifi_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(20.dp))
                Button(onWifiSettings, Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_wifi_settings)) }
            }
        }

        SectionTitle(stringResource(R.string.phone_status))
        Card {
            Row {
                Fact(stringResource(R.string.cpu), stringResource(R.string.cores, phone.cores))
                Fact(stringResource(R.string.battery), "${phone.batteryPercent}%")
                Fact(stringResource(R.string.memory), "\u2066${gigabytes(phone.usedMemory)} / ${gigabytes(phone.totalMemory)} GB\u2069")
            }
        }

        SectionTitle(stringResource(R.string.tools))
        Tool.entries.chunked(2).forEach { pair ->
            Row(Modifier.height(IntrinsicSize.Min).padding(bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { ToolCard(it, Modifier.weight(1f)) { onTool(it) } }
            }
        }

        SectionTitle(stringResource(R.string.about))
        Card {
            Text(stringResource(R.string.made_by), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.version, BuildConfig.VERSION_NAME),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            OutlinedButton(onWebsite, Modifier.fillMaxWidth()) { Text(stringResource(R.string.website)) }
            TextButton(onPrivacy, Modifier.fillMaxWidth()) { Text(stringResource(R.string.privacy)) }
        }
    }
}

@Composable
private fun Network(live: LiveLink, devices: Int?, canReadNames: Boolean, onAllowNames: () -> Unit, onDevices: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                live.name ?: stringResource(R.string.wifi_name_hidden),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(stringResource(R.string.wifi_connected), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("↓ ${rate(live.downPerSecond)}", fontWeight = FontWeight.SemiBold)
            Text("↑ ${rate(live.upPerSecond)}", color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (live.name == null && !canReadNames) {
        TextButton(onAllowNames) { Text(stringResource(R.string.show_name)) }
    }
    Spacer(Modifier.height(18.dp))
    Row {
        Fact(stringResource(R.string.security_label), securityText(live.security))
        Fact(
            stringResource(R.string.band_label),
            live.frequency?.let(Channels::band)?.let { "\u2066${it.label}\u2069" } ?: stringResource(R.string.unknown_value),
        )
        Fact(stringResource(R.string.signal_label), live.dbm?.let { "\u2066$it dBm\u2069" } ?: stringResource(R.string.unknown_value))
    }
    Spacer(Modifier.height(20.dp))
    Button(onDevices, Modifier.fillMaxWidth().height(52.dp)) {
        Text(
            if (devices == null || devices == 0) {
                stringResource(R.string.find_devices)
            } else {
                "$devices ${pluralStringResource(R.plurals.devices_connected, devices)}"
            },
            style = MaterialTheme.typography.titleMedium,
        )
    }
}

@Composable
internal fun securityText(security: Security?): String = when (security) {
    null -> stringResource(R.string.unknown_value)
    Security.OPEN -> stringResource(R.string.security_open)
    else -> security.label.orEmpty()
}

@Composable
internal fun Card(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) = Column(
    modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(20.dp),
    content = content,
)

@Composable
internal fun SectionTitle(text: String) = Text(
    text,
    Modifier.padding(start = 4.dp, top = 24.dp, bottom = 10.dp).semantics { heading() },
    style = MaterialTheme.typography.titleMedium,
    fontWeight = FontWeight.SemiBold,
)

@Composable
internal fun RowScope.Fact(label: String, value: String) = Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
    Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
}

@Composable
private fun ToolCard(tool: Tool, modifier: Modifier, onClick: () -> Unit) = Column(
    modifier.fillMaxHeight().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerLowest)
        .clickable(onClick = onClick).padding(16.dp),
) {
    RoundIcon(tool.icon)
    Spacer(Modifier.height(12.dp))
    Text(stringResource(tool.title), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Text(stringResource(tool.body), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun gigabytes(bytes: Long) = "%.1f".format(java.util.Locale.ENGLISH, bytes / 1e9)

@Composable
internal fun size(bytes: Long): String = "\u2068${android.text.format.Formatter.formatShortFileSize(LocalContext.current, bytes)}\u2069"

@Composable
private fun rate(bytes: Long): String = stringResource(R.string.per_second, size(bytes))
