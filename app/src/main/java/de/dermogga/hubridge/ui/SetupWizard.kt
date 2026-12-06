package de.dermogga.hubridge.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.dermogga.hubridge.R

/** Page 0 = welcome, 1..n = setup items, n+1 = summary. */
@Composable
fun SetupWizard(s: AppState, authMessage: String?, a: Actions) {
    val items = setupItems(s, a)
    val last = items.size + 1
    var page by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = page > 0) { page-- }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
      BoxWithConstraints {
        val wide = maxWidth >= 600.dp
        Column(Modifier.safeDrawingPadding().padding(horizontal = 24.dp, vertical = 16.dp)) {
            LinearProgressIndicator(
                progress = { page / last.toFloat() },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            )
            Text(
                if (page in 1..items.size) stringResource(R.string.step_of, page, items.size) else " ",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 8.dp),
            )
            AnimatedContent(
                targetState = page,
                transitionSpec = {
                    val dir = if (targetState > initialState) 1 else -1
                    (slideInHorizontally { it * dir / 4 } + fadeIn()) togetherWith
                        (slideOutHorizontally { -it * dir / 4 } + fadeOut())
                },
                modifier = Modifier.weight(1f),
                label = "page",
            ) { p ->
                Column(
                    Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = if (wide) 16.dp else 32.dp),
                ) {
                    when (p) {
                        0 -> Welcome(s, a, wide)
                        last -> Summary(items, wide)
                        else -> StepPage(items[p - 1], if (p == 3) authMessage else null, wide)
                    }
                }
            }
            // Navigation
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                if (page > 0) TextButton(onClick = { page-- }) { Text(stringResource(R.string.back)) }
                Spacer(Modifier.weight(1f))
                when (page) {
                    0 -> Button(onClick = { page++ }) { Text(stringResource(R.string.start_setup)) }
                    last -> Button(onClick = a::finishSetup) { Text(stringResource(R.string.start_bridge)) }
                    else -> {
                        val item = items[page - 1]
                        if (item.done) {
                            Button(onClick = { page++ }) { Text(stringResource(R.string.next)) }
                        } else {
                            TextButton(onClick = { page++ }) { Text(if (item.required) stringResource(R.string.skip) else stringResource(R.string.later)) }
                            Spacer(Modifier.width(8.dp))
                            Button(onClick = item.action) { Text(item.actionLabel) }
                        }
                    }
                }
            }
        }
      }
    }
}

/** Portrait: header above body. Landscape: header left, body right. */
@Composable
private fun Page(wide: Boolean, header: @Composable () -> Unit, body: @Composable () -> Unit) {
    if (wide) {
        Row(horizontalArrangement = Arrangement.spacedBy(32.dp)) {
            Column(Modifier.weight(0.4f)) { header() }
            Column(Modifier.weight(0.6f)) { body() }
        }
    } else {
        Column { header(); Spacer(Modifier.height(16.dp)); body() }
    }
}

@Composable
private fun BigIcon(icon: ImageVector) {
    Box(
        Modifier.size(88.dp).background(MaterialTheme.colorScheme.primaryContainer, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, Modifier.size(44.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer)
    }
}

@Composable
private fun Welcome(s: AppState, a: Actions, wide: Boolean) = Page(wide, {
    BigIcon(Icons.Rounded.DirectionsCar)
    Spacer(Modifier.height(24.dp))
    Text(stringResource(R.string.welcome_title), style = MaterialTheme.typography.headlineMedium)
}) {
    Text(
        stringResource(R.string.welcome_text),
        style = MaterialTheme.typography.bodyLarge,
    )
    if (!s.spotifyInstalled) {
        Spacer(Modifier.height(16.dp))
        Notice(Icons.Rounded.WarningAmber, stringResource(R.string.spotify_missing))
    }
    Spacer(Modifier.height(24.dp))
    Text(stringResource(R.string.language), style = MaterialTheme.typography.labelLarge)
    Spacer(Modifier.height(8.dp))
    LanguageSelector(s, a)
}

@Composable
private fun StepPage(item: SetupItem, message: String?, wide: Boolean) = Page(wide, {
    BigIcon(item.icon)
    Spacer(Modifier.height(24.dp))
    Text(item.title, style = MaterialTheme.typography.headlineMedium)
    Spacer(Modifier.height(4.dp))
    Text(
        if (item.required) stringResource(R.string.required) else stringResource(R.string.recommended),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}) {
    Text(item.why, style = MaterialTheme.typography.bodyLarge)
    if (item.done) {
        Spacer(Modifier.height(24.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CheckCircle, null, tint = Ok)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.done), color = Ok, fontWeight = FontWeight.SemiBold)
        }
    } else {
        item.hint?.let { Spacer(Modifier.height(16.dp)); Notice(Icons.Rounded.Info, it) }
        message?.let { Spacer(Modifier.height(16.dp)); Notice(Icons.Rounded.WarningAmber, it) }
    }
    if (item.secondaryLabel != null && item.secondaryAction != null) {
        Spacer(Modifier.height(8.dp))
        TextButton(onClick = item.secondaryAction) { Text(item.secondaryLabel) }
    }
}

@Composable
private fun Summary(items: List<SetupItem>, wide: Boolean) {
  val missingRequired = items.any { it.required && !it.done }
  Page(wide, {
    BigIcon(if (missingRequired) Icons.Rounded.WarningAmber else Icons.Rounded.CheckCircle)
    Spacer(Modifier.height(24.dp))
    Text(if (missingRequired) stringResource(R.string.almost_done) else stringResource(R.string.all_set), style = MaterialTheme.typography.headlineMedium)
  }) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(vertical = 8.dp)) {
            items.forEach { ChecklistRow(it) }
        }
    }
    Spacer(Modifier.height(16.dp))
    Text(
        (if (missingRequired) stringResource(R.string.summary_missing) else "") + stringResource(R.string.summary_text),
        style = MaterialTheme.typography.bodyLarge,
    )
  }
}

@Composable
fun ChecklistRow(item: SetupItem, onClick: (() -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (item.done) Icons.Rounded.CheckCircle else Icons.Rounded.WarningAmber, null,
            tint = if (item.done) Ok else Warn,
        )
        Column(Modifier.weight(1f)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge)
            if (!item.done) Text(
                if (item.required) stringResource(R.string.required) else stringResource(R.string.recommended),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (!item.done && onClick != null) OutlinedButton(onClick = onClick) { Text(item.actionLabel) }
    }
}

@Composable
fun Notice(icon: ImageVector, text: String) {
    Row(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.shapes.medium)
            .padding(12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
