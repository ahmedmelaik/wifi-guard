package com.melaik.wifiguard.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.melaik.wifiguard.R
import com.melaik.wifiguard.UiState
import com.melaik.wifiguard.router.BlockedDevice
import com.melaik.wifiguard.router.RouterState
import com.melaik.wifiguard.scan.Device
import com.melaik.wifiguard.scan.DeviceKind
import com.melaik.wifiguard.scan.Evidence
import com.melaik.wifiguard.scan.Presence

/** What the device list can ask for. Kept together, so previews and tests can leave it out. */
class DeviceActions(
    val scanAgain: () -> Unit = {},
    val openWifiSettings: () -> Unit = {},
    val openRouter: (String) -> Unit = {},
    val signIn: () -> Unit = {},
    val block: (Device) -> Unit = {},
    val unblock: (BlockedDevice) -> Unit = {},
)

@Composable
fun DevicesScreen(state: UiState, router: RouterState, actions: DeviceActions, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        when (state) {
            UiState.NoWifi -> NoWifi(actions.openWifiSettings)
            is UiState.Devices -> DeviceList(state, router, actions)
        }
    }
}

@Composable
internal fun NoWifi(onOpenWifiSettings: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        SignalMap(deviceCount = 0, scanning = false, modifier = Modifier.fillMaxWidth().height(140.dp))
        Spacer(Modifier.height(24.dp))
        Text(stringResource(R.string.no_wifi_title), style = MaterialTheme.typography.headlineSmall, textAlign = TextAlign.Center)
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.no_wifi_body),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(24.dp))
        Button(onOpenWifiSettings) { Text(stringResource(R.string.open_wifi_settings)) }
    }
}

@Composable
private fun DeviceList(state: UiState.Devices, router: RouterState, actions: DeviceActions) {
    var openIp by rememberSaveable { mutableStateOf<String?>(null) }
    val (sure, others) = state.devices.partition { it.presence == Presence.ANSWERED }

    LazyColumn(Modifier.fillMaxSize().widthIn(max = 640.dp).padding(horizontal = 16.dp)) {
        item(key = "summary") { Summary(state, canAskRouter = router.address != null && !router.signedIn, actions) }
        items(sure, key = { it.ip }) { device ->
            DeviceRow(device, router, actions, Modifier.animateItem()) { openIp = device.ip }
        }
        if (!state.scanning && !state.fromRouter && sure.none { !it.isRouter && !it.isThisPhone }) {
            item(key = "hint") {
                NobodyFound(state)
            }
        }
        if (others.isNotEmpty()) {
            item(key = "others") {
                SectionTitle(stringResource(R.string.unsure_title))
                Text(
                    stringResource(R.string.unsure_body),
                    Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            items(others, key = { it.ip }) { device ->
                DeviceRow(device, router, actions, Modifier.animateItem()) { openIp = device.ip }
            }
        }
        if (router.blocked.isNotEmpty()) {
            item(key = "blocked") { SectionTitle(stringResource(R.string.blocked_devices)) }
            items(router.blocked, key = { "blocked ${it.mac}" }) { BlockedRow(it, it.mac in router.busy, actions.unblock) }
        }
        item(key = "end") { Spacer(Modifier.height(24.dp)) }
    }

    state.devices.firstOrNull { it.ip == openIp }?.let { device ->
        DeviceSheet(device, state.routerIp, actions.openRouter, { actions.block(device) }) { openIp = null }
    }
}

@Composable
private fun NobodyFound(state: UiState.Devices) {
    val report = state.report
    Column(Modifier.padding(horizontal = 8.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            stringResource(if (state.vpnOn) R.string.vpn_hint else R.string.only_router_hint),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SelectionContainer {
            Text(
                stringResource(
                    R.string.scan_report,
                    "\u2066${report.network}\u2069",
                    report.answered,
                    report.pinged,
                    report.silent,
                    report.absent,
                    report.failed,
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun Summary(state: UiState.Devices, canAskRouter: Boolean, actions: DeviceActions) {
    val count = state.count
    Column(Modifier.fillMaxWidth().padding(top = 24.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SignalMap(count, state.scanning, Modifier.fillMaxWidth().height(170.dp))
        Text(count.toString(), fontSize = 72.sp, lineHeight = 80.sp, fontWeight = FontWeight.Bold)
        Text(pluralStringResource(R.plurals.devices_connected, count), style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(16.dp))
        Box(Modifier.fillMaxWidth().heightIn(min = 56.dp), contentAlignment = Alignment.Center) {
            if (state.scanning) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    LinearProgressIndicator({ state.progress }, Modifier.width(200.dp), trackColor = MaterialTheme.colorScheme.surfaceVariant)
                    Spacer(Modifier.height(8.dp))
                    Text(stringResource(R.string.scanning), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                OutlinedButton(actions.scanAgain) {
                    Icon(painterResource(R.drawable.ic_refresh), null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.scan_again))
                }
            }
        }
        if (state.fromRouter && !state.scanning) {
            Text(stringResource(R.string.from_router), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
        } else if (canAskRouter) {
            TextButton(actions.signIn) { Text(stringResource(R.string.exact_count), textAlign = TextAlign.Center) }
        }
    }
}

@Composable
private fun DeviceRow(
    device: Device,
    router: RouterState,
    actions: DeviceActions,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Row(
        modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest)
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val blocked = router.blockedByIp[device.ip]
        KindIcon(device.kind)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title(device), fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                // An isolate keeps the address in one piece inside Arabic text.
                "${if (blocked == null) subtitle(device) else stringResource(R.string.blocked_now)} · \u2068${device.ip}\u2069",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (router.address != null && !device.isRouter && !device.isThisPhone) {
            if (blocked == null && device.presence == Presence.ANSWERED) {
                BusyButton(stringResource(R.string.block_short), device.ip in router.busy, MaterialTheme.colorScheme.error) { actions.block(device) }
            } else if (blocked != null) {
                BusyButton(stringResource(R.string.unblock), blocked.mac in router.busy, MaterialTheme.colorScheme.primary) { actions.unblock(blocked) }
            }
        }
    }
}

@Composable
internal fun BlockedRow(device: BlockedDevice, busy: Boolean, onUnblock: (BlockedDevice) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerLowest).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(device.name ?: device.mac, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (device.name != null) {
                Text(device.mac, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        BusyButton(stringResource(R.string.unblock), busy, MaterialTheme.colorScheme.primary) { onUnblock(device) }
    }
}

@Composable
private fun BusyButton(text: String, busy: Boolean, color: Color, onClick: () -> Unit) {
    val working = stringResource(R.string.blocking)
    TextButton(onClick, enabled = !busy, colors = ButtonDefaults.textButtonColors(contentColor = color)) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp).semantics { contentDescription = working }, strokeWidth = 2.dp)
        } else {
            Text(text, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun KindIcon(kind: DeviceKind) = RoundIcon(kind.icon)

@Composable
internal fun RoundIcon(@DrawableRes icon: Int) {
    Box(
        Modifier.size(44.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DeviceSheet(
    device: Device,
    routerIp: String?,
    onOpenRouter: (String) -> Unit,
    onBlock: () -> Unit,
    onClose: () -> Unit,
) {
    var manual by remember(device.ip) { mutableStateOf(false) }
    ModalBottomSheet(onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
        ) {
            if (manual && routerIp != null) {
                BlockSteps(device, { onOpenRouter(routerIp) }) { manual = false }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    KindIcon(device.kind)
                    Spacer(Modifier.width(14.dp))
                    Text(title(device), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                }
                Spacer(Modifier.height(16.dp))
                Detail(R.string.detail_type, stringResource(if (device.isThisPhone) R.string.device_this_phone else device.kind.label))
                Detail(R.string.detail_ip, device.ip, latin = true)
                device.mac?.let { Detail(R.string.detail_mac, it, latin = true) }
                device.manufacturer?.let { Detail(R.string.detail_maker, it) }
                device.model?.let { Detail(R.string.detail_model, it) }
                device.hostName?.takeIf { it != device.name }?.let { Detail(R.string.detail_host, it, latin = true) }
                if (device.features.isNotEmpty()) Detail(R.string.detail_features, device.features.joinToString("\n"), latin = true)
                if (device.evidence.isNotEmpty()) {
                    Detail(R.string.detail_evidence, device.evidence.sorted().map { stringResource(it.label) }.joinToString("\n"))
                }
                Spacer(Modifier.height(24.dp))
                when {
                    routerIp == null || device.isThisPhone || device.presence != Presence.ANSWERED -> Unit
                    device.isRouter -> OutlinedButton({ onOpenRouter(routerIp) }, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.open_router))
                    }
                    else -> {
                        Button(
                            {
                                onBlock()
                                onClose()
                            },
                            Modifier.fillMaxWidth(),
                            colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError),
                        ) { Text(stringResource(R.string.block)) }
                        TextButton({ manual = true }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.manual_steps)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun BlockSteps(device: Device, onOpenRouter: () -> Unit, onBack: () -> Unit) {
    val target = device.mac ?: device.ip
    Text(stringResource(R.string.block_title), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.block_intro), color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(16.dp))
    listOf(
        stringResource(R.string.block_step_1),
        // Isolates keep the address readable inside Arabic text.
        stringResource(R.string.block_step_2, listOfNotNull(device.name, target).joinToString(" · ") { "\u2068$it\u2069" }),
        stringResource(R.string.block_step_3),
    ).forEachIndexed { index, step ->
        Row(Modifier.padding(vertical = 6.dp)) {
            Text("${index + 1}", Modifier.width(28.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            SelectionContainer(Modifier.weight(1f)) { Text(step) }
        }
    }
    Spacer(Modifier.height(12.dp))
    Text(
        stringResource(R.string.block_password_tip),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(Modifier.height(20.dp))
    Button(onOpenRouter, Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_router)) }
    TextButton(onBack, Modifier.fillMaxWidth()) { Text(stringResource(R.string.back)) }
}

@Composable
internal fun Detail(@StringRes label: Int, value: String, latin: Boolean = false) {
    Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
        Text(stringResource(label), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.width(16.dp))
        SelectionContainer(Modifier.weight(1f)) {
            Text(
                value,
                Modifier.fillMaxWidth(),
                // Not TextAlign.End, which follows the direction of the value and not of the screen.
                textAlign = if (LocalLayoutDirection.current == LayoutDirection.Rtl) TextAlign.Left else TextAlign.Right,
                style = if (latin) MaterialTheme.typography.bodyLarge.copy(textDirection = TextDirection.Ltr) else MaterialTheme.typography.bodyLarge,
            )
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}

@Composable
private fun title(device: Device): String = device.name ?: stringResource(device.kind.label)

@Composable
private fun subtitle(device: Device): String = when {
    device.isThisPhone -> stringResource(R.string.device_this_phone)
    device.presence == Presence.MISSED -> stringResource(R.string.missed)
    device.presence == Presence.UNSURE -> stringResource(R.string.no_answer)
    device.presence == Presence.UNLISTED -> stringResource(R.string.unlisted)
    device.name != null && device.kind != DeviceKind.UNKNOWN -> stringResource(device.kind.label)
    else -> listOfNotNull(device.manufacturer, device.model).joinToString(" ").ifEmpty { stringResource(R.string.connected) }
}

private val Evidence.label: Int
    @StringRes get() = when (this) {
        Evidence.PING -> R.string.evidence_ping
        Evidence.REPLY -> R.string.evidence_reply
        Evidence.SERVICE -> R.string.evidence_service
        Evidence.ANNOUNCED -> R.string.evidence_announced
        Evidence.ROUTER -> R.string.evidence_router
    }

private val DeviceKind.label: Int
    @StringRes get() = when (this) {
        DeviceKind.ROUTER -> R.string.kind_router
        DeviceKind.PHONE -> R.string.kind_phone
        DeviceKind.COMPUTER -> R.string.kind_computer
        DeviceKind.TV -> R.string.kind_tv
        DeviceKind.SPEAKER -> R.string.kind_speaker
        DeviceKind.PRINTER -> R.string.kind_printer
        DeviceKind.CAMERA -> R.string.kind_camera
        DeviceKind.CONSOLE -> R.string.kind_console
        DeviceKind.SMART_HOME -> R.string.kind_smart_home
        DeviceKind.UNKNOWN -> R.string.kind_unknown
    }

private val DeviceKind.icon: Int
    @DrawableRes get() = when (this) {
        DeviceKind.ROUTER -> R.drawable.ic_router
        DeviceKind.PHONE -> R.drawable.ic_phone
        DeviceKind.COMPUTER -> R.drawable.ic_computer
        DeviceKind.TV -> R.drawable.ic_tv
        DeviceKind.SPEAKER -> R.drawable.ic_speaker
        DeviceKind.PRINTER -> R.drawable.ic_printer
        DeviceKind.CAMERA -> R.drawable.ic_camera
        DeviceKind.CONSOLE -> R.drawable.ic_console
        DeviceKind.SMART_HOME -> R.drawable.ic_smart_home
        DeviceKind.UNKNOWN -> R.drawable.ic_unknown
    }
