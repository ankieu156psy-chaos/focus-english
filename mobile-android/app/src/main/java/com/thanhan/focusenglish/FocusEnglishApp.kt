package com.thanhan.focusenglish

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import com.google.firebase.FirebaseApp
import com.thanhan.focusenglish.sync.FirebaseSyncWorker

class FocusEnglishApp : Application() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        if (FirebaseApp.getApps(this).isNotEmpty()) {
            FirebaseSyncWorker.schedulePeriodic(this)
        }
    }

    private fun createNotificationChannel() {
        val channelId = getString(R.string.fcm_channel_id)
        val channelName = getString(R.string.fcm_channel_name)
        val channel = NotificationChannel(
            channelId,
            channelName,
            NotificationManager.IMPORTANCE_DEFAULT
        )
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(channel)
    }
}
