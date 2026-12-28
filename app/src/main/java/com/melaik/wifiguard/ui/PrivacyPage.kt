package com.melaik.wifiguard.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.melaik.wifiguard.R

/** Says what the app really does. When that changes, change this text with it. */
@Composable
fun PrivacyPage(modifier: Modifier = Modifier) = Page(modifier) {
    Text(
        stringResource(R.string.privacy_updated),
        Modifier.padding(horizontal = 4.dp),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Part(R.string.privacy_short_title, R.string.privacy_short)
    Part(R.string.privacy_network_title, R.string.privacy_network)
    Part(R.string.privacy_router_title, R.string.privacy_router)
    Part(R.string.privacy_location_title, R.string.privacy_location)
    Part(R.string.privacy_usage_title, R.string.privacy_usage)
    Part(R.string.privacy_speed_title, R.string.privacy_speed)
    Part(R.string.privacy_details_title, R.string.privacy_details)
    Part(R.string.privacy_delete_title, R.string.privacy_delete)
    Part(R.string.privacy_children_title, R.string.privacy_children)
    Part(R.string.privacy_contact_title, R.string.privacy_contact)
    Spacer(Modifier.height(8.dp))
}

@Composable
private fun Part(@StringRes title: Int, @StringRes body: Int) {
    SectionTitle(stringResource(title))
    SelectionContainer { Text(stringResource(body), Modifier.padding(horizontal = 4.dp)) }
}
