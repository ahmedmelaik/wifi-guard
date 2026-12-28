package com.melaik.wifiguard

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.melaik.wifiguard.ui.WifiGuardApp
import com.melaik.wifiguard.ui.WifiGuardTheme

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { WifiGuardTheme { WifiGuardApp(viewModel) } }
    }
}
