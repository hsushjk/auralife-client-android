package dev.auralife.client

import android.app.Application

class AuraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Diagnostics.install(this)
    }
}
