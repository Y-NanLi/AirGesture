package com.anc.airgesture

import android.app.Application
import android.content.Context
import com.anc.airgesture.inject.InjectRouter

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        InjectRouter.init(this)
    }
}