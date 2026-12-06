package de.dermogga.hubridge.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BluetoothConnected
import androidx.compose.material.icons.rounded.BluetoothSearching
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.dermogga.hubridge.R
import androidx.compose.ui.unit.sp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(s: AppState, log: List<String>, a: Actions) {
    Scaffold(topBar = { TopAppBar(title = { Text(stringResource(R.string.app_name)) }) }) { inner ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(top = inner.calculateTopPadding())) {
            val pad = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = inner.calculateBottomPadding() + 24.dp)
            val gap = Arrangement.spacedBy(16.dp)
            if (maxWidth >= 600.dp) {
                // Landscape / tablet: status and music left, settings right; each side scrolls.
                Row(Modifier.fillMaxSize().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(0.dp)) {
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = pad, verticalArrangement = gap) {
                        item { StatusCard(s, a) }
                        item { NowPlayingCard(s) }
                    }
                    LazyColumn(Modifier.weight(1f).fillMaxHeight(), contentPadding = pad, verticalArrangement = gap) {
                        item { SetupCard(s, a) }
                        item { SettingsCard(s, a) }
                        item { AdvancedCard(s, log, a) }
                        item { VersionLine(s, a) }
                    }
                }
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = pad, verticalArrangement = gap) {
                    item { StatusCard(s, a) }
                    item { NowPlayingCard(s) }
                    item { SetupCard(s, a) }
                    item { SettingsCard(s, a) }
                    item { AdvancedCard(s, log, a) }
                    item { VersionLine(s, a) }
                }
            }
        }
    }
}

@Composable
private fun VersionLine(s: AppState, a: Actions) = Column(Modifier.fillMaxWidth().padding(top = 8.dp, start = 4.dp)) {
    Text(
        stringResource(R.string.version, s.version) + "\n" + s.deviceInfo,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Text(
        stringResource(R.string.made_by),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.clickable { a.openWebsite() }.padding(vertical = 8.dp),
    )
}

@Composable
private fun NowPlayingCard(s: AppState) {
    val np = s.nowPlaying
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(stringResource(R.string.np_title), style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier.size(96.dp).clip(MaterialTheme.shapes.medium)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh),
                    contentAlignment = Alignment.Center,
                ) {
                    val art = np?.art
                    if (art != null && !art.isRecycled) {
                        Image(art.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                    } else {
                        Icon(Icons.Rounded.MusicNote, null, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Column(Modifier.weight(1f).padding(start = 16.dp)) {
                    when {
                        !s.running -> Hint(stringResource(R.string.np_bridge_off))
                        np == null || np.title.isEmpty() -> Hint(stringResource(R.string.np_nothing))
                        else -> {
                            Text(
                                if (np.playing) stringResource(R.string.np_playing) else stringResource(R.string.np_paused),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(np.title, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(np.artist, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun StatusCard(s: AppState, a: Actions) {
    val (icon, title, text) = when {
        !s.enabled -> Triple(Icons.Rounded.PowerSettingsNew, stringResource(R.string.st_off),
            stringResource(R.string.st_off_text))
        !s.running -> Triple(Icons.Rounded.PowerSettingsNew, stringResource(R.string.st_starting), stringResource(R.string.st_starting_text))
        s.headUnit != null -> Triple(Icons.Rounded.BluetoothConnected, stringResource(R.string.st_connected),
            stringResource(R.string.st_connected_text, s.headUnit))
        else -> Triple(Icons.Rounded.BluetoothSearching, stringResource(R.string.st_ready),
            stringResource(R.string.st_ready_text))
    }
    val active = s.enabled && s.running
    val container by animateColorAsState(
        if (active) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
        label = "status",
    )
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = container)) {
        Row(Modifier.padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(56.dp).background(
                    if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                    CircleShape,
                ),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    icon, null, Modifier.size(30.dp),
                    tint = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
            Switch(checked = s.enabled, onCheckedChange = a::setBridgeEnabled)
        }
    }
}

@Composable
private fun SetupCard(s: AppState, a: Actions) {
    val items = setupItems(s, a)
    val open = items.filter { !it.done }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(vertical = 12.dp)) {
            Text(
                stringResource(R.string.setup), style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
            if (open.isEmpty()) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.CheckCircle, null, tint = Ok)
                    Text(stringResource(R.string.all_done), Modifier.padding(start = 12.dp), style = MaterialTheme.typography.bodyLarge)
                }
            } else {
                open.forEach { ChecklistRow(it, it.action) }
            }
            TextButton(onClick = a::restartSetup, modifier = Modifier.padding(horizontal = 8.dp)) {
                Text(stringResource(R.string.reopen_setup))
            }
        }
    }
}

@Composable
private fun AdvancedCard(s: AppState, log: List<String>, a: Actions) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column {
            Row(
                Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.advanced), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Icon(if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null)
            }
            AnimatedVisibility(expanded) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.fake), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(R.string.fake_sub),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = s.fakeData, onCheckedChange = a::setFakeData)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 12.dp)) {
                            Text(stringResource(R.string.log_files), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                s.logPath ?: stringResource(R.string.log_files_sub),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = s.logToFile, onCheckedChange = a::setLogToFile)
                    }
                    Row {
                        TextButton(onClick = a::shareLog) { Text(stringResource(R.string.share_log)) }
                        TextButton(onClick = a::deleteLogs) { Text(stringResource(R.string.delete_logs)) }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp))
                    Text(stringResource(R.string.log), style = MaterialTheme.typography.bodyLarge)
                    Spacer(Modifier.height(8.dp))
                    LogView(log)
                }
            }
        }
    }
}

@Composable
private fun LogView(log: List<String>) {
    val state = rememberLazyListState()
    LaunchedEffect(log.size) { if (log.isNotEmpty()) state.scrollToItem(log.size - 1) }
    SelectionContainer {
        LazyColumn(
            state = state,
            modifier = Modifier.fillMaxWidth().height(320.dp)
                .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.small)
                .padding(8.dp),
        ) {
            items(log.size) { i ->
                Text(log[i], fontFamily = FontFamily.Monospace, fontSize = 10.sp)
            }
        }
    }
}
