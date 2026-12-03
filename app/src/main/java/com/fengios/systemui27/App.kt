package com.fengios.systemui27

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Guard.ok(this, true)
    }
}
