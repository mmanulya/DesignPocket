package com.designpocket.app

import android.app.Application
import androidx.appcompat.app.AppCompatDelegate
import com.designpocket.app.work.Notifications

class PocketApp : Application() {

    override fun onCreate() {
        super.onCreate()

        val prefs = getSharedPreferences("pocket", MODE_PRIVATE)

        AppCompatDelegate.setDefaultNightMode(
            prefs.getInt("theme", AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM)
        )

        Notifications.channels(this)
    }
}