package de.dermogga.hubridge.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.ui.graphics.vector.ImageVector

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
)

fun setupItems(s: AppState, a: Actions) = listOf(
    SetupItem(
        Icons.Rounded.Bluetooth, "Bluetooth & Benachrichtigungen",
        "Damit sich die App beim Radio als „Spotify“ melden kann und in der Benachrichtigungsleiste " +
            "anzeigt, ob sie läuft.",
        null, s.runtimePermissions, true, "Erlauben", a::requestRuntimePermissions,
    ),
    SetupItem(
        Icons.Rounded.NotificationsActive, "Zugriff auf Spotify",
        "So sieht die App, was Spotify gerade spielt, und gibt Play, Pause, Vor und Zurück vom Radio " +
            "weiter. Android nennt das „Benachrichtigungszugriff“. Andere Benachrichtigungen werden " +
            "weder gelesen noch gespeichert.",
        "In der Liste „HU Bridge“ einschalten.", s.notificationAccess, true, "Einstellungen öffnen",
        a::openNotificationAccess,
    ),
    SetupItem(
        Icons.Rounded.LibraryMusic, "Mit Spotify verbinden",
        "Für Bibliothek, Playlists, Cover und das Herz am Radio. Die Anmeldung läuft über die " +
            "Spotify-App, dein Passwort sieht die Bridge nie.",
        null, s.spotifyAuthorized, false, "Verbinden", a::authorizeSpotify,
    ),
    SetupItem(
        Icons.Rounded.OpenInNew, "Spotify automatisch öffnen",
        "Nach einem Neustart des Handys muss Spotify einmal geöffnet werden, bevor es abspielen kann. " +
            "Mit dieser Erlaubnis übernimmt die Bridge das, sobald du im Auto auf Play drückst.",
        "„HU Bridge“ wählen und „Über anderen Apps einblenden“ aktivieren.", s.overlay, false,
        "Erlauben", a::openOverlaySettings,
    ),
    SetupItem(
        Icons.Rounded.BatteryChargingFull, "Im Hintergrund weiterlaufen",
        "Sonst beendet Android die Bridge nach einer Weile, und das Radio findet Spotify nicht mehr. " +
            "Der Mehrverbrauch ist gering: Die Bridge wartet nur auf das Radio.",
        null, s.battery, false, "Ausnahme erlauben", a::requestBatteryExemption,
    ),
)
