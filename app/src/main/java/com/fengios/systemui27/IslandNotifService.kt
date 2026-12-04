package com.fengios.systemui27

import android.content.ComponentName
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Membaca notifikasi + sesi media untuk Dynamic Island. Aktif setelah user memberi "Akses notifikasi". */
class IslandNotifService : NotificationListenerService() {

    override fun onListenerConnected() {
        IslandSources.listener = this
        IslandSources.attachMedia(this, ComponentName(this, IslandNotifService::class.java))
        IslandSources.resync(this)
    }

    override fun onListenerDisconnected() {
        IslandSources.detachMedia(this)
        if (IslandSources.listener === this) IslandSources.listener = null
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        IslandSources.onPosted(this, sbn, false)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        IslandSources.onRemoved(this, sbn)
    }
}
