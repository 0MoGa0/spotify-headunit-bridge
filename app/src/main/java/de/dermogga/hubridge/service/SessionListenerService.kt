package de.dermogga.hubridge.service

import android.service.notification.NotificationListenerService

/**
 * Exists only so the user can grant "notification access", which Android requires before
 * MediaSessionManager.getActiveSessions() lets us see Spotify's media session.
 */
class SessionListenerService : NotificationListenerService()
