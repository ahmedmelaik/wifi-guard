package com.melaik.wifiguard.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.melaik.wifiguard.R
import com.melaik.wifiguard.router.BlockedDevice
import com.melaik.wifiguard.router.RouterProblem
import com.melaik.wifiguard.router.RouterState

@Composable
fun RouterScreen(
    connected: Boolean,
    router: RouterState,
    onSignIn: (String, String) -> Unit,
    onSignOut: () -> Unit,
    onUnblock: (BlockedDevice) -> Unit,
    onOpenRouter: (String) -> Unit,
    onWifiSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val address = router.address
    if (address == null) {
        if (!connected) Box(modifier) { NoWifi(onWifiSettings) }
        return
    }
    Column(
        modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(top = 16.dp, bottom = 24.dp),
    ) {
        if (!router.signedIn) {
            Card { SignInForm(router, onSignIn, onOpenRouter) }
            return@Column
        }
        Card {
            Text(stringResource(R.string.router_ready, router.brand.orEmpty()), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(8.dp))
            Text(stringResource(R.string.router_ready_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(16.dp))
            OutlinedButton({ onOpenRouter(address) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_router)) }
            TextButton(onSignOut, Modifier.fillMaxWidth()) { Text(stringResource(R.string.sign_out)) }
        }
        SectionTitle(stringResource(R.string.blocked_devices))
        if (router.blocked.isEmpty()) {
            Text(stringResource(R.string.no_blocked), Modifier.padding(horizontal = 4.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        router.blocked.forEach { BlockedRow(it, it.mac in router.busy, onUnblock) }
    }
}

@Composable
fun SignInForm(
    router: RouterState,
    onSignIn: (String, String) -> Unit,
    onOpenRouter: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Not saved with the screen's state, so the password is never written there.
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val ready = password.isNotEmpty() && !router.signingIn
    Column(modifier) {
        Text(stringResource(R.string.router_sign_in), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.router_sign_in_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            password,
            { password = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.password)) },
            singleLine = true,
            isError = router.problem?.kind == RouterProblem.WRONG_PASSWORD,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { if (ready) onSignIn(user.trim(), password) }),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            user,
            { user = it },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.user_name)) },
            singleLine = true,
        )
        router.problem?.let {
            Spacer(Modifier.height(12.dp))
            Text(
                stringResource(it.kind.text),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
            )
        }
        Spacer(Modifier.height(16.dp))
        Button({ onSignIn(user.trim(), password) }, Modifier.fillMaxWidth(), enabled = ready) {
            if (router.signingIn) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp) else Text(stringResource(R.string.sign_in))
        }
        router.address?.let { address ->
            TextButton({ onOpenRouter(address) }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.open_router)) }
        }
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.password_kept) + "\n\n" + stringResource(R.string.router_supported),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

internal val RouterProblem.text: Int
    @StringRes get() = when (this) {
        RouterProblem.WRONG_PASSWORD -> R.string.problem_password
        RouterProblem.LOCKED -> R.string.problem_locked
        RouterProblem.ALLOW_LIST_ON -> R.string.problem_allow_list
        RouterProblem.LIST_FULL -> R.string.problem_full
        RouterProblem.NOT_CONFIRMED -> R.string.problem_not_confirmed
        RouterProblem.NOT_SUPPORTED -> R.string.problem_not_supported
        RouterProblem.NO_ANSWER -> R.string.problem_no_answer
    }
