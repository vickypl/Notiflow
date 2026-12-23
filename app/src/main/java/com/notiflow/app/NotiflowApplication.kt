package com.notiflow.app

import android.app.Application
import com.notiflow.app.data.NotiflowRepository

class NotiflowApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        NotiflowRepository.ensureInitialized(this)
    }
}
