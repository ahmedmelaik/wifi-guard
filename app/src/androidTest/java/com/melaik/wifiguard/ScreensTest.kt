package com.melaik.wifiguard

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.melaik.wifiguard.info.AppUsage
import com.melaik.wifiguard.info.Channels
import com.melaik.wifiguard.info.LiveLink
import com.melaik.wifiguard.info.NearbyNetwork
import com.melaik.wifiguard.info.NetworkDetails
import com.melaik.wifiguard.info.PhoneStatus
import com.melaik.wifiguard.info.Provider
import com.melaik.wifiguard.info.Security
import com.melaik.wifiguard.info.SpeedResult
import com.melaik.wifiguard.router.BlockedDevice
import com.melaik.wifiguard.router.RouterProblem
import com.melaik.wifiguard.router.RouterState
import com.melaik.wifiguard.scan.Device
import com.melaik.wifiguard.scan.DeviceKind
import com.melaik.wifiguard.scan.Evidence
import com.melaik.wifiguard.scan.Presence
import com.melaik.wifiguard.scan.ScanReport
import com.melaik.wifiguard.ui.ChannelList
import com.melaik.wifiguard.ui.Details
import com.melaik.wifiguard.ui.DeviceActions
import com.melaik.wifiguard.ui.DevicesScreen
import com.melaik.wifiguard.ui.HomeScreen
import com.melaik.wifiguard.ui.Lookup
import com.melaik.wifiguard.ui.Page
import com.melaik.wifiguard.ui.PrivacyPage
import com.melaik.wifiguard.ui.RouterScreen
import com.melaik.wifiguard.ui.SecurityCheck
import com.melaik.wifiguard.ui.Signal
import com.melaik.wifiguard.ui.Speed
import com.melaik.wifiguard.ui.Tool
import com.melaik.wifiguard.ui.Traffic
import com.melaik.wifiguard.ui.WifiGuardTheme
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Walks through the screens with sample devices and saves a picture of each one. */
@RunWith(AndroidJUnit4::class)
class ScreensTest {
    @get:Rule
    val compose = createAndroidComposeRule<ComponentActivity>()

    private val sample = UiState.Devices(
        devices = listOf(
            Device("192.168.1.1", kind = DeviceKind.ROUTER, isRouter = true),
            Device("192.168.1.12", "Pixel 8", DeviceKind.PHONE, isThisPhone = true),
            Device("192.168.1.15", "Mona-iPhone", DeviceKind.PHONE),
            Device("192.168.1.20", "OFFICE-PC", DeviceKind.COMPUTER, mac = "A1:B2:C3:D4:E5:F6"),
            Device("192.168.1.31", "Salon TV", DeviceKind.TV, "LG", "C3", hostName = "lgwebostv", features = listOf("Google Cast", "AirPlay"), evidence = setOf(Evidence.PING, Evidence.ANNOUNCED)),
            Device("192.168.1.40", "Sara-iPad", DeviceKind.PHONE, presence = Presence.MISSED),
            Device("192.168.1.57", presence = Presence.UNSURE),
        ),
        progress = 1f,
        scanning = false,
        routerIp = "192.168.1.1",
        report = ScanReport("192.168.1.12/24", answered = 4, silent = 1, absent = 248, failed = 0, pinged = 4),
    )

    private val signedOut = RouterState(address = "192.168.1.1")
    private val signedIn = signedOut.copy(
        brand = "ZTE",
        signedIn = true,
        blocked = listOf(BlockedDevice("A1:B2:C3:00:11:22", "Old tablet"), BlockedDevice("0A:1B:2C:3D:4E:5F", null)),
    )
    private val live = LiveLink("Home", -52, 5180, 866, Security.WPA2, 3_400_000, 420_000)

    @Test
    fun deviceListDetailsAndBlock() {
        var opened: String? = null
        var blocked: String? = null
        show { DevicesScreen(sample.copy(fromRouter = true), signedIn, DeviceActions(openRouter = { opened = it }, block = { blocked = it.ip })) }
        picture("list")
        // The router, this phone and devices that are not connected cannot be blocked.
        compose.onAllNodesWithText(text(R.string.block_short)).assertCountEquals(3)
        compose.onAllNodesWithText(text(R.string.block_short))[0].performClick()
        compose.runOnIdle { assertEquals("192.168.1.15", blocked) }
        // The address that never answered is listed apart, further down, and not counted, and neither is the one that sleeps.
        assertEquals(4, sample.count)
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("192.168.1.57", substring = true))
        compose.onNodeWithText(text(R.string.unsure_title)).assertExists()
        picture("unsure")
        compose.onNode(hasScrollToNodeAction()).performScrollToNode(hasText("Salon TV"))
        compose.onNodeWithText("Salon TV").performClick()
        picture("details")
        compose.onNodeWithText(text(R.string.manual_steps)).performClick()
        picture("manual")
        compose.onNodeWithText(text(R.string.open_router)).performClick()
        compose.runOnIdle { assertEquals("192.168.1.1", opened) }
    }

    @Test
    fun nobodyFoundExplainsTheScan() {
        val alone = sample.copy(devices = sample.devices.take(2), vpnOn = true)
        show { DevicesScreen(alone, signedOut, DeviceActions()) }
        compose.onNodeWithText(text(R.string.vpn_hint)).assertExists()
        picture("nobody")
    }

    @Test
    fun noWifi() {
        show { DevicesScreen(UiState.NoWifi, RouterState(), DeviceActions()) }
        compose.onNodeWithText(text(R.string.no_wifi_title)).assertExists()
        picture("no-wifi")
    }

    @Test
    fun home() {
        var tool: Tool? = null
        var privacy = false
        show {
            HomeScreen(true, live, PhoneStatus(8, 82, 5_100_000_000, 8_000_000_000), 5, true, {}, {}, {}, { tool = it }, { privacy = true }, {})
        }
        picture("home")
        compose.onNodeWithText(text(R.string.tool_channels)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals(Tool.CHANNELS, tool) }
        compose.onNodeWithText(text(R.string.privacy)).performScrollTo()
        picture("about")
        compose.onNodeWithText(text(R.string.privacy)).performClick()
        compose.runOnIdle { assertEquals(true, privacy) }
    }

    @Test
    fun router() {
        var router by mutableStateOf(signedOut)
        var sent: Pair<String, String>? = null
        show { RouterScreen(true, router, { user, password -> sent = user to password }, {}, {}, {}, {}) }
        compose.onNodeWithText(text(R.string.sign_in)).assertIsNotEnabled()
        compose.onNodeWithText(text(R.string.password)).performTextInput("secret")
        compose.onNodeWithText(text(R.string.sign_in)).performScrollTo().performClick()
        compose.runOnIdle { assertEquals("" to "secret", sent) }
        router = signedOut.copy(problem = RouterState.Problem(RouterProblem.WRONG_PASSWORD, true))
        compose.onNodeWithText(text(R.string.problem_password)).assertExists()
        picture("sign-in")
        router = signedIn
        compose.onNodeWithText("Old tablet").assertExists()
        picture("router")
    }

    @Test
    fun tools() {
        val networks = listOf(
            NearbyNetwork("Home", 2437, -50, true), NearbyNetwork("A", 2437, -60), NearbyNetwork("B", 2412, -80),
            NearbyNetwork("Home 5G", 5180, -52), NearbyNetwork("C", 5180, -70),
        )
        val provider = Provider("Example Telecom Joint Stock Company", 64496, "SA", "Riyadh Region", "Riyadh", "203.0.113.24", "2001:db8:4060:12ab:9c1e:77ff:fe64:ced5")
        val pages = listOf<Pair<String, @Composable () -> Unit>>(
            "privacy" to { PrivacyPage() },
            "traffic" to { Traffic(listOf(AppUsage("YouTube", 900_000_000, 40_000_000), AppUsage("Chrome", 210_000_000, 90_000_000)), 1) {} },
            "signal" to { Signal(live, List(45) { -52 - (it * 7) % 11 }) },
            "speed" to { Speed(SpeedResult(SpeedResult.Stage.DONE, 24, 186.4, 41.2)) {} },
            "security" to { SecurityCheck(Security.WPA2, privateDns = false, vpnOn = true) },
            "channels" to { ChannelList(Channels.analyse(networks)) },
            "network-failed" to {
                Details(NetworkDetails("192.168.1.12", 24, "192.168.1.1", emptyList(), false, null, "wlan0", 1500), live, Lookup(loading = false, pinged = true)) {}
            },
            "network" to {
                Details(NetworkDetails("192.168.1.12", 24, "192.168.1.1", listOf("192.168.1.1", "8.8.8.8"), false, null, "wlan0", 1500), live, Lookup(provider, false, 24, 3, true)) {}
            },
        )
        var index by mutableIntStateOf(0)
        // The privacy page scrolls by itself.
        show { if (index == 0) pages[0].second() else Page { pages[index].second() } }
        for (i in pages.indices) {
            compose.runOnIdle { index = i }
            picture(pages[i].first)
        }
    }

    private fun show(content: @Composable () -> Unit) = compose.setContent {
        WifiGuardTheme { Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { Box(Modifier.safeDrawingPadding()) { content() } } }
    }

    private fun text(id: Int) = compose.activity.getString(id)

    private fun picture(name: String) {
        compose.waitForIdle()
        Thread.sleep(500)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val prefix = InstrumentationRegistry.getArguments().getString("prefix", "")
        val file = File(instrumentation.targetContext.getExternalFilesDir(null), "$prefix$name.png")
        file.outputStream().use { instrumentation.uiAutomation.takeScreenshot().compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
}
