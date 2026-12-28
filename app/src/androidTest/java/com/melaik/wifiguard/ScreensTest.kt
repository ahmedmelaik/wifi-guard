package com.melaik.wifiguard

import android.graphics.Bitmap
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.melaik.wifiguard.scan.Device
import com.melaik.wifiguard.scan.DeviceKind
import com.melaik.wifiguard.scan.ScanReport
import com.melaik.wifiguard.ui.WifiGuardScreen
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
            Device("192.168.1.31", "Salon TV", DeviceKind.TV, "LG", "C3"),
            Device("192.168.1.57"),
        ),
        progress = 1f,
        scanning = false,
        routerIp = "192.168.1.1",
        report = ScanReport("192.168.1.12/24", answered = 4, silent = 1, absent = 248, failed = 0, pinged = 4),
    )

    @Test
    fun deviceListDetailsAndBlock() {
        var opened: String? = null
        compose.setContent {
            WifiGuardTheme { WifiGuardScreen(sample, {}, {}, { opened = it }) }
        }
        picture("list")
        compose.onNodeWithText("OFFICE-PC").performClick()
        picture("details")
        compose.onNodeWithText(text(R.string.block)).performClick()
        picture("block")
        compose.onNodeWithText(text(R.string.open_router)).performClick()
        compose.runOnIdle { assertEquals("192.168.1.1", opened) }
    }

    @Test
    fun nobodyFoundExplainsTheScan() {
        val alone = sample.copy(devices = sample.devices.take(2), vpnOn = true)
        compose.setContent { WifiGuardTheme { WifiGuardScreen(alone, {}, {}, {}) } }
        compose.onNodeWithText(text(R.string.vpn_hint)).assertExists()
        picture("nobody")
    }

    @Test
    fun noWifi() {
        compose.setContent { WifiGuardTheme { WifiGuardScreen(UiState.NoWifi, {}, {}, {}) } }
        compose.onNodeWithText(text(R.string.no_wifi_title)).assertExists()
        picture("no-wifi")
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
