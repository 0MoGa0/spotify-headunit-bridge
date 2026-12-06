package de.dermogga.hubridge.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import de.dermogga.hubridge.R

/** One thing the user has to allow; shared by the wizard and the home checklist. */
data class SetupItem(
    val icon: ImageVector,
    val title: String,
    val why: String,
    val hint: String?,
    val done: Boolean,
    val required: Boolean,
    val actionLabel: String,
    val action: () -> Unit,
    val secondaryLabel: String? = null,
    val secondaryAction: (() -> Unit)? = null,
)

@Composable
fun setupItems(s: AppState, a: Actions) = listOf(
    SetupItem(
        Icons.Rounded.Bluetooth, stringResource(R.string.perm_title), stringResource(R.string.perm_why),
        null, s.runtimePermissions, true, stringResource(R.string.allow), a::requestRuntimePermissions,
    ),
    SetupItem(
        Icons.Rounded.NotificationsActive, stringResource(R.string.listener_title), stringResource(R.string.listener_why),
        stringResource(R.string.listener_hint), s.notificationAccess, true, stringResource(R.string.open_settings),
        a::openNotificationAccess,
    ),
    SetupItem(
        Icons.Rounded.LibraryMusic, stringResource(R.string.auth_title), stringResource(R.string.auth_why),
        null, s.spotifyAuthorized, false, stringResource(R.string.connect), a::authorizeSpotify,
        stringResource(R.string.own_app_button), a::openSpotifyApp,
    ),
    SetupItem(
        Icons.Rounded.OpenInNew, stringResource(R.string.overlay_title), stringResource(R.string.overlay_why),
        stringResource(R.string.overlay_hint), s.overlay, false, stringResource(R.string.allow), a::openOverlaySettings,
    ),
    SetupItem(
        Icons.Rounded.BatteryChargingFull, stringResource(R.string.battery_title), stringResource(R.string.battery_why),
        null, s.battery, false, stringResource(R.string.battery_action), a::requestBatteryExemption,
    ),
)
