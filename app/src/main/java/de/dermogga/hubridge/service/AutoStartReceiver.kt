package de.dermogga.hubridge.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Brings the bridge back after reboot, app update, or when any Bluetooth device connects
 * (in case Android killed the service). Only if the user had it enabled.
 */
class AutoStartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (!BridgeService.isEnabled(context) || BridgeService.running) return
        AppLog.init(context)
        AppLog.log("Autostart (${intent.action?.substringAfterLast('.')})")
        BridgeService.start(context, userAction = false)
    }
}
