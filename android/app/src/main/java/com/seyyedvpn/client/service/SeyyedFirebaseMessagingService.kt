package com.seyyedvpn.client.service

import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import com.seyyedvpn.client.core.StorageManager

class SeyyedFirebaseMessagingService : FirebaseMessagingService() {

    override fun onNewToken(token: String) {
        super.onNewToken(token)
        SeyyedPushManager.saveFcmTokenLocally(applicationContext, token)
        try {
            val vault = StorageManager(applicationContext).loadVault()
            if (vault.sessionToken.isNotBlank()) {
                SeyyedPushManager.uploadFcmTokenSync(vault.sessionToken, token)
            }
        } catch (_: Exception) {
        }
    }

    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        val title = message.notification?.title
            ?: message.data["title"]
            ?: "Seyyed"
        val body = message.notification?.body
            ?: message.data["body"]
            ?: return
        val kind = message.data["kind"] ?: "promo"
        SeyyedPushManager.showNotification(
            ctx = applicationContext,
            title = title,
            body = body,
            isAlert = kind.equals("alert", ignoreCase = true)
        )
    }
}
