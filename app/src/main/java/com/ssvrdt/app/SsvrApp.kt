package com.ssvrdt.app

import android.app.Application
import com.ssvrdt.app.settings.SettingsManager
import com.ssvrdt.app.util.LocaleHelper

class SsvrApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val settings = SettingsManager(this)
        LocaleHelper.applyLocale(settings.language.code)
    }
}
