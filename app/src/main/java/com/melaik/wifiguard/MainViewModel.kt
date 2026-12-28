package com.melaik.wifiguard

import android.app.Application
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.melaik.wifiguard.scan.Device
import com.melaik.wifiguard.scan.NetworkScanner
import com.melaik.wifiguard.scan.ScanReport
import kotlinx.coroutines.ExperimentalCoroutinesApi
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

sealed interface UiState {
    data object NoWifi : UiState

    data class Devices(
        val devices: List<Device>,
        val progress: Float,
        val scanning: Boolean,
        val routerIp: String?,
        val report: ScanReport,
        val vpnOn: Boolean = false,
    ) : UiState
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val scanNumber = MutableStateFlow(0)

    val state: StateFlow<UiState> = combine(wifiConnections(application), scanNumber) { wifi, _ -> wifi }
        .flatMapLatest { wifi -> if (wifi == null) flowOf(UiState.NoWifi) else scan(wifi) }
        // Kept while the app is in the background, so coming back does not lose the list.
        .stateIn(viewModelScope, SharingStarted.Lazily, UiState.NoWifi)

    fun scanAgain() = scanNumber.update { it + 1 }

    private fun scan(wifi: WifiConnection): Flow<UiState> {
        val vpnOn = isVpnOn(getApplication())
        return NetworkScanner(wifi.sockets).scan(wifi.target).map {
            // Counts only, so a log shows why a scan came back empty without naming devices.
            if (it.finished) {
                val r = it.report
                Log.i("WifiGuard", "devices=${it.devices.size} answered=${r.answered} silent=${r.silent} absent=${r.absent} failed=${r.failed} ping=${r.pinged}")
            }
            UiState.Devices(
                devices = it.devices,
                progress = if (it.total == 0) 1f else it.checked.toFloat() / it.total,
                scanning = !it.finished,
                routerIp = wifi.target.gatewayIp,
                report = it.report,
                vpnOn = vpnOn,
            )
        }
    }
}
