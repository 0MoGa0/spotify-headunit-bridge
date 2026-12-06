package de.dermogga.hubridge.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.dermogga.hubridge.R
import de.dermogga.hubridge.service.Lang

@Composable
fun SettingsCard(s: AppState, a: Actions) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            Text(stringResource(R.string.language), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(8.dp))
            LanguageSelector(s, a)
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(R.string.own_app_title), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        if (s.customClientId == null) stringResource(R.string.own_builtin_short)
                        else stringResource(R.string.own_own_short, s.customClientId.take(8) + "…"),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                OutlinedButton(onClick = a::openSpotifyApp) { Text(stringResource(R.string.change)) }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(stringResource(R.string.bg_title), style = MaterialTheme.typography.bodyLarge)
                    Text(
                        stringResource(R.string.bg_sub),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = s.spotifyToBackground, onCheckedChange = a::setSpotifyToBackground)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LanguageSelector(s: AppState, a: Actions, modifier: Modifier = Modifier.fillMaxWidth()) {
    val options = listOf(Lang.EN to "English", Lang.DE to "Deutsch", Lang.SYSTEM to stringResource(R.string.lang_system))
    SingleChoiceSegmentedButtonRow(modifier) {
        options.forEachIndexed { i, (tag, label) ->
            SegmentedButton(
                selected = s.language == tag,
                onClick = { if (s.language != tag) a.setLanguage(tag) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
            ) { Text(label) }
        }
    }
}
