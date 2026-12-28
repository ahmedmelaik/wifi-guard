package com.melaik.wifiguard.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melaik.wifiguard.MainViewModel
import com.melaik.wifiguard.R
import com.melaik.wifiguard.UiState
import com.melaik.wifiguard.info.LiveLink
import com.melaik.wifiguard.scan.Device

private enum class Tab(@StringRes val title: Int, @DrawableRes val icon: Int) {
    HOME(R.string.tab_home, R.drawable.ic_home),
    DEVICES(R.string.tab_devices, R.drawable.ic_devices),
    ROUTER(R.string.tab_router, R.drawable.ic_router),
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WifiGuardApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(Tab.HOME) }
    var tool by rememberSaveable { mutableStateOf<Tool?>(null) }
    // Kept here, so closing a page returns to the same place on Home.
    val homeScroll = rememberScrollState()
    var privacy by rememberSaveable { mutableStateOf(false) }
    var waiting by remember { mutableStateOf<Device?>(null) }
    // Counts returns to the app, because permissions change in Android's settings.
    var visit by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        visit++
        onPauseOrDispose { }
    }

    val state by viewModel.state.collectAsStateWithLifecycle()
    val wifi by viewModel.wifi.collectAsStateWithLifecycle()
    val router by viewModel.routerState.collectAsStateWithLifecycle()
    val live by remember(visit) { viewModel.phone.live() }.collectAsStateWithLifecycle(LiveLink())
    val canReadNames = remember(visit) { viewModel.phone.canReadNames() }
    val messages = remember { SnackbarHostState() }

    val askLocation = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { answers ->
        visit++
        // Android stops showing the question after two refusals; its settings page still works.
        if (answers.values.none { it }) context.open(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")))
    }
    val permissions = PermissionActions(
        allowLocation = {
            askLocation.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        },
        openLocationSettings = { context.open(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) },
        openUsageSettings = { context.open(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
    )

    val problem = router.problem
    val problemText = problem?.let { stringResource(it.kind.text) }
    LaunchedEffect(problem) {
        // A failed sign-in is explained next to the password field instead.
        if (problem != null && !problem.duringSignIn && problemText != null) {
            messages.showSnackbar(problemText, duration = SnackbarDuration.Long)
            viewModel.dismissProblem()
        }
    }
    LaunchedEffect(router.signedIn) { if (router.signedIn) waiting = null }
    val back = {
        tool = null
        privacy = false
    }
    BackHandler(tool != null || privacy, back)

    val openTool = tool
    val pageTitle = openTool?.title ?: R.string.privacy.takeIf { privacy }
    Scaffold(
        topBar = {
            if (pageTitle != null) {
                TopAppBar(
                    title = { Text(stringResource(pageTitle)) },
                    navigationIcon = {
                        IconButton(back) { Icon(painterResource(R.drawable.ic_back), stringResource(R.string.back)) }
                    },
                )
            }
        },
        bottomBar = {
            if (pageTitle == null) {
                NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainerLowest) {
                    Tab.entries.forEach {
                        NavigationBarItem(
                            selected = tab == it,
                            onClick = { tab = it },
                            icon = { Icon(painterResource(it.icon), null) },
                            label = { Text(stringResource(it.title)) },
                        )
                    }
                }
            }
        },
        snackbarHost = { SnackbarHost(messages) },
    ) { insets ->
        val modifier = Modifier.padding(insets)
        if (openTool != null) {
            ToolPage(openTool, viewModel, live, wifi, canReadNames, visit, permissions, modifier)
        } else if (privacy) {
            PrivacyPage(modifier)
        } else {
            when (tab) {
                Tab.HOME -> HomeScreen(
                    connected = wifi != null,
                    live = live,
                    phone = remember(visit) { viewModel.phone.phone() },
                    devices = (state as? UiState.Devices)?.count,
                    canReadNames = canReadNames,
                    onAllowNames = { if (viewModel.phone.isLocationOn()) permissions.allowLocation() else permissions.openLocationSettings() },
                    onDevices = { tab = Tab.DEVICES },
                    onWifiSettings = { context.open(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                    onTool = { tool = it },
                    onPrivacy = { privacy = true },
                    onWebsite = context::openWebsite,
                    modifier = modifier,
                    scroll = homeScroll,
                )
                Tab.DEVICES -> DevicesScreen(
                    state,
                    router,
                    DeviceActions(
                        scanAgain = viewModel::scanAgain,
                        openWifiSettings = { context.open(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                        openRouter = context::openRouter,
                        signIn = { tab = Tab.ROUTER },
                        block = { if (router.signedIn) viewModel.block(it) else waiting = it },
                        unblock = viewModel::unblock,
                    ),
                    modifier,
                )
                Tab.ROUTER -> RouterScreen(
                    connected = wifi != null,
                    router = router,
                    onSignIn = { user, password -> viewModel.signIn(user, password, null) },
                    onSignOut = viewModel::signOut,
                    onUnblock = viewModel::unblock,
                    onOpenRouter = context::openRouter,
                    onWifiSettings = { context.open(Intent(Settings.ACTION_WIFI_SETTINGS)) },
                    modifier = modifier,
                )
            }
        }
    }

    waiting?.let { device ->
        ModalBottomSheet(
            {
                waiting = null
                viewModel.dismissProblem()
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        ) {
            SignInForm(
                router,
                { user, password -> viewModel.signIn(user, password, device) },
                context::openRouter,
                Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp).padding(bottom = 32.dp),
            )
        }
    }
}

class PermissionActions(
    val allowLocation: () -> Unit = {},
    val openLocationSettings: () -> Unit = {},
    val openUsageSettings: () -> Unit = {},
)

private fun Context.open(intent: Intent) {
    try {
        startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // This phone does not have that settings page.
        startActivity(Intent(Settings.ACTION_SETTINGS))
    }
}

private fun Context.openRouter(ip: String) = openPage("http://$ip")

private fun Context.openWebsite() = openPage("https://mktaps.com")

private fun Context.openPage(address: String) {
    try {
        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("$address/")))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, getString(R.string.no_browser, address), Toast.LENGTH_LONG).show()
    }
}
