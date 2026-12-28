package com.melaik.wifiguard

import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melaik.wifiguard.ui.WifiGuardScreen
import com.melaik.wifiguard.ui.WifiGuardTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val state by viewModel.state.collectAsStateWithLifecycle()
            WifiGuardTheme {
                WifiGuardScreen(
                    state = state,
                    onScanAgain = viewModel::scanAgain,
                    onOpenWifiSettings = { startActivity(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                    onOpenRouter = ::openRouter,
                )
            }
        }
    }

    // The browser is used on purpose: the router password never passes through this app.
    private fun openRouter(ip: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("http://$ip/")))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, getString(R.string.no_browser, "http://$ip"), Toast.LENGTH_LONG).show()
        }
    }
}
