package com.melaik.wifiguard

import android.app.Application
import android.net.Network
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melaik.wifiguard.info.AppTraffic
import com.melaik.wifiguard.info.AppUsage
import com.melaik.wifiguard.info.PhoneInfo
import com.melaik.wifiguard.info.Provider
import com.melaik.wifiguard.info.SpeedResult
import com.melaik.wifiguard.info.SpeedTest
import com.melaik.wifiguard.router.BlockedDevice
import com.melaik.wifiguard.router.KeystoreRouterStore
import com.melaik.wifiguard.router.RouterControl
import com.melaik.wifiguard.router.RouterHttp
import com.melaik.wifiguard.scan.Clues
import com.melaik.wifiguard.scan.Device
import com.melaik.wifiguard.scan.NetworkScanner
import com.melaik.wifiguard.scan.Presence
import com.melaik.wifiguard.scan.Roster
import com.melaik.wifiguard.scan.ScanReport
import com.melaik.wifiguard.scan.ScanTarget
import java.io.IOException
import java.net.HttpURLConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface UiState {
    data object NoWifi : UiState

    data class Devices(
        val devices: List<Device>,
        val progress: Float,
        val scanning: Boolean,
        val routerIp: String?,
        val report: ScanReport,
        val vpnOn: Boolean = false,
        /** The devices were checked against the router's own list. */
        val fromRouter: Boolean = false,
    ) : UiState {
        /** How many devices are on the Wi-Fi, without the router and whatever is not certain. */
        val count: Int get() = devices.count { !it.isRouter && it.presence == Presence.ANSWERED }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val scanNumber = MutableStateFlow(0)
    private var roster = Roster()
    private var rosterFor: Pair<Network, ScanTarget>? = null
    val phone = PhoneInfo(application)
    val traffic = AppTraffic(application)

    val wifi: StateFlow<WifiConnection?> = wifiConnections(application).stateIn(viewModelScope, SharingStarted.Eagerly, null)

    val state: StateFlow<UiState> = combine(wifi, scanNumber) { wifi, _ -> wifi }
        .flatMapLatest { wifi -> if (wifi == null) flowOf(UiState.NoWifi) else scan(wifi) }
        // Kept while the app is in the background, so coming back does not lose the list.
        .stateIn(viewModelScope, SharingStarted.Lazily, UiState.NoWifi)

    // The connection is looked up for each request, because blocking can restart the Wi-Fi.
    private val router = RouterControl(KeystoreRouterStore(application)) { address ->
        RouterHttp(address) { url ->
            val current = wifi.value?.takeIf { it.target.gatewayIp == address } ?: throw IOException("Not on this network")
            current.network.openConnection(url) as HttpURLConnection
        }
    }
    val routerState = router.state

    private val mutableSpeed = MutableStateFlow<SpeedResult?>(null)
    val speed: StateFlow<SpeedResult?> = mutableSpeed
    private var speedJob: Job? = null

    init {
        viewModelScope.launch {
            wifi.collect { current ->
                // Keep the router while its Wi-Fi restarts, so a change in progress can finish.
                if (current != null) {
                    withContext(Dispatchers.IO) { router.useRouter(current.target.gatewayIp, phone.read().name) }
                }
            }
        }
    }

    fun scanAgain() {
        router.forgetAddresses()
        scanNumber.update { it + 1 }
    }

    fun signIn(user: String, password: String, thenBlock: Device?) {
        viewModelScope.launch {
            if (!router.signIn(user, password)) return@launch
            if (thenBlock != null) router.block(thenBlock.ip, thenBlock.name) else scanAgain()
        }
    }

    fun signOut() {
        viewModelScope.launch { router.signOut() }
    }

    fun block(device: Device) {
        viewModelScope.launch { router.block(device.ip, device.name) }
    }

    fun unblock(device: BlockedDevice) {
        viewModelScope.launch { router.unblock(device) }
    }

    fun dismissProblem() = router.dismissProblem()

    fun startSpeedTest() {
        speedJob?.cancel()
        speedJob = viewModelScope.launch { SpeedTest.run().collect { mutableSpeed.value = it } }
    }

    /** Leaving the page ends the test, so it does not go on using data unseen. */
    fun stopSpeedTest() {
        speedJob?.cancel()
        mutableSpeed.update { it?.takeIf { result -> result.stage == SpeedResult.Stage.DONE } }
    }

    suspend fun appUsage(days: Int): List<AppUsage> = withContext(Dispatchers.IO) { traffic.read(days) }

    /** Null when the provider could not be looked up. */
    suspend fun provider(wifi: WifiConnection): Provider? = withContext(Dispatchers.IO) {
        try {
            Provider.look(wifi.network)
        } catch (_: IOException) {
            null
        }
    }

    suspend fun ping(wifi: WifiConnection, ip: String): Int? = withContext(Dispatchers.IO) { Pinger.time(wifi.network, ip) }

    fun isVpnOn(): Boolean = isVpnOn(getApplication())

    private suspend fun routerList(ownIp: String): List<Device>? = router.connectedDevices(ownIp)?.mapNotNull { device ->
        device.ip?.let { Clues.fromRouter(it, device.name, device.mac) }
    }

    private fun scan(wifi: WifiConnection): Flow<UiState> {
        val vpnOn = isVpnOn()
        if (rosterFor != wifi.network to wifi.target) {
            rosterFor = wifi.network to wifi.target
            roster = Roster()
        }
        val devices = roster
        return NetworkScanner(wifi.sockets).scan(wifi.target, devices.known).map {
            // The router knows best who is connected, so ask it when the user has signed in.
            val listed = if (it.finished) routerList(wifi.target.ownIp) else null
            // Counts only, so a log shows why a scan came back empty without naming devices.
            if (it.finished) {
                val r = it.report
                Log.i(
                    "WifiGuard",
                    "devices=${it.devices.size} answered=${r.answered} silent=${r.silent} absent=${r.absent} failed=${r.failed} ping=${r.pinged} listed=${listed?.size} problem=${r.problem}",
                )
            }
            UiState.Devices(
                devices = devices.update(it, listed),
                fromRouter = listed != null,
                progress = if (it.total == 0) 1f else it.checked.toFloat() / it.total,
                scanning = !it.finished,
                routerIp = wifi.target.gatewayIp,
                report = it.report,
                vpnOn = vpnOn,
            )
        }
    }
}
