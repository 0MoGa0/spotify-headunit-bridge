package de.dermogga.hubridge.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import de.dermogga.hubridge.R
import de.dermogga.hubridge.backend.SpotifyRemote

/** Guide + input for using one's own Spotify developer app (client id). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SpotifyAppScreen(s: AppState, authMessage: String?, a: Actions) {
    BackHandler { a.closeSpotifyApp() }
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.own_app_title)) },
            navigationIcon = {
                IconButton(onClick = a::closeSpotifyApp) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, null) }
            },
        )
    }) { inner ->
        Box(Modifier.fillMaxSize().padding(inner), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 720.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(stringResource(R.string.own_app_intro), style = MaterialTheme.typography.bodyLarge)
                Status(s)

                StepCard(1, stringResource(R.string.own_step1)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = a::openDashboard) { Text(stringResource(R.string.own_open_dashboard)) }
                    }
                }
                StepCard(2, stringResource(R.string.own_step2)) {
                    Value(stringResource(R.string.own_redirect), SpotifyRemote.REDIRECT_URI, a)
                }
                StepCard(3, stringResource(R.string.own_step3)) {
                    Value(stringResource(R.string.own_package), s.packageName, a)
                    Value(stringResource(R.string.own_sha1), s.sha1, a)
                }
                OutlinedButton(onClick = a::shareSpotifyValues, modifier = Modifier.fillMaxWidth()) {
                    Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(8.dp))
                    Text(stringResource(R.string.own_share))
                }
                StepCard(4, stringResource(R.string.own_step4)) { ClientIdInput(s, a) }
                StepCard(5, stringResource(R.string.own_step5)) {
                    Button(onClick = a::authorizeSpotify) { Text(stringResource(R.string.auth_title)) }
                    authMessage?.let { Notice(Icons.Rounded.CheckCircle, it) }
                }
                Text(
                    stringResource(R.string.own_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun Status(s: AppState) {
    val text = when {
        s.customClientId == null -> stringResource(R.string.own_using_builtin)
        else -> stringResource(R.string.own_using_own, s.customClientId.take(8) + "…")
    }
    Notice(Icons.Rounded.CheckCircle, text + "\n" + stringResource(
        if (s.spotifyAuthorized) R.string.own_authorized else R.string.own_not_authorized
    ))
}

@Composable
private fun ClientIdInput(s: AppState, a: Actions) {
    var input by rememberSaveable { mutableStateOf(s.customClientId ?: "") }
    var error by rememberSaveable { mutableStateOf(false) }
    var saved by rememberSaveable { mutableStateOf(false) }
    OutlinedTextField(
        value = input,
        onValueChange = { input = it.trim(); error = false; saved = false },
        label = { Text("Client ID") },
        singleLine = true,
        isError = error,
        supportingText = {
            when {
                error -> Text(stringResource(R.string.own_invalid))
                saved -> Text(stringResource(R.string.own_saved))
            }
        },
        textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = {
            error = !a.setCustomClientId(input)
            saved = !error
        }) { Text(stringResource(R.string.save)) }
        if (s.customClientId != null) TextButton(onClick = {
            a.setCustomClientId(null); input = ""; saved = false
        }) { Text(stringResource(R.string.own_use_builtin)) }
    }
}

@Composable
private fun StepCard(n: Int, text: String, content: @Composable () -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box(
                Modifier.size(32.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("$n", color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, style = MaterialTheme.typography.bodyLarge)
                content()
            }
        }
    }
}

@Composable
private fun Value(label: String, value: String, a: Actions) {
    Column {
        Text(label, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(
            Modifier.fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
                .padding(start = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(value, Modifier.weight(1f).padding(vertical = 8.dp), fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall)
            IconButton(onClick = { a.copy(label, value) }) { Icon(Icons.Rounded.ContentCopy, null, Modifier.size(18.dp)) }
        }
        Spacer(Modifier.height(4.dp))
    }
}
