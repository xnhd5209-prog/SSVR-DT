package com.ssvrdt.app.settings

import android.content.Context
import android.content.SharedPreferences

enum class GraphicsQuality(val renderScale: Float, val planeDetail: Int) {
    LOW(0.65f, 1),
    MEDIUM(0.85f, 2),
    HIGH(1.0f, 3),
    ULTRA(1.0f, 4)
}

enum class ShadowQuality {
    OFF,
    LOW,
    HIGH
}

enum class AppLanguage(val code: String) {
    AR("ar"),
    EN("en")
}

class SettingsManager(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("ssvr_dt_settings", Context.MODE_PRIVATE)

    var graphicsQuality: GraphicsQuality
        get() = GraphicsQuality.entries.getOrElse(
            prefs.getInt(KEY_GRAPHICS_QUALITY, GraphicsQuality.HIGH.ordinal)
        ) { GraphicsQuality.HIGH }
        set(value) = prefs.edit().putInt(KEY_GRAPHICS_QUALITY, value.ordinal).apply()

    var targetFps: Int
        get() = prefs.getInt(KEY_TARGET_FPS, 60)
        set(value) = prefs.edit().putInt(KEY_TARGET_FPS, value.coerceIn(30, 60)).apply()

    var controlSensitivity: Float
        get() = prefs.getFloat(KEY_CONTROL_SENSITIVITY, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_CONTROL_SENSITIVITY, value.coerceIn(0.4f, 2.5f)).apply()

    var autoFocus: Boolean
        get() = prefs.getBoolean(KEY_AUTO_FOCUS, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_FOCUS, value).apply()

    var depthEnabled: Boolean
        get() = prefs.getBoolean(KEY_DEPTH_ENABLED, true)
        set(value) = prefs.edit().putBoolean(KEY_DEPTH_ENABLED, value).apply()

    var handTrackingEnabled: Boolean
        get() = prefs.getBoolean(KEY_HAND_TRACKING, true)
        set(value) = prefs.edit().putBoolean(KEY_HAND_TRACKING, value).apply()

    var shadowQuality: ShadowQuality
        get() = ShadowQuality.entries.getOrElse(
            prefs.getInt(KEY_SHADOW_QUALITY, ShadowQuality.HIGH.ordinal)
        ) { ShadowQuality.HIGH }
        set(value) = prefs.edit().putInt(KEY_SHADOW_QUALITY, value.ordinal).apply()

    var batterySaver: Boolean
        get() = prefs.getBoolean(KEY_BATTERY_SAVER, false)
        set(value) = prefs.edit().putBoolean(KEY_BATTERY_SAVER, value).apply()

    var language: AppLanguage
        get() {
            val code = prefs.getString(KEY_LANGUAGE, AppLanguage.AR.code)
            return if (code == AppLanguage.EN.code) AppLanguage.EN else AppLanguage.AR
        }
        set(value) = prefs.edit().putString(KEY_LANGUAGE, value.code).apply()

    fun effectiveFps(): Int = if (batterySaver) 30 else targetFps

    fun effectiveHandTrackingIntervalFrames(): Int = when {
        batterySaver -> 5
        graphicsQuality == GraphicsQuality.LOW -> 4
        graphicsQuality == GraphicsQuality.MEDIUM -> 3
        else -> 2
    }

    companion object {
        private const val KEY_GRAPHICS_QUALITY = "graphics_quality"
        private const val KEY_TARGET_FPS = "target_fps"
        private const val KEY_CONTROL_SENSITIVITY = "control_sensitivity"
        private const val KEY_AUTO_FOCUS = "auto_focus"
        private const val KEY_DEPTH_ENABLED = "depth_enabled"
        private const val KEY_HAND_TRACKING = "hand_tracking"
        private const val KEY_SHADOW_QUALITY = "shadow_quality"
        private const val KEY_BATTERY_SAVER = "battery_saver"
        private const val KEY_LANGUAGE = "language"
    }
}
