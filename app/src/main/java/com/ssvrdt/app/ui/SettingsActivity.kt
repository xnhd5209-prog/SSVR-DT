package com.ssvrdt.app.ui

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.ssvrdt.app.R
import com.ssvrdt.app.databinding.ActivitySettingsBinding
import com.ssvrdt.app.settings.AppLanguage
import com.ssvrdt.app.settings.GraphicsQuality
import com.ssvrdt.app.settings.SettingsManager
import com.ssvrdt.app.settings.ShadowQuality
import com.ssvrdt.app.util.LocaleHelper

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var settings: SettingsManager

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsManager(this)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnBackSettings.setOnClickListener { finish() }

        loadCurrentValues()
        wireListeners()
    }

    private fun loadCurrentValues() {
        val qualBtn = when (settings.graphicsQuality) {
            GraphicsQuality.LOW -> R.id.btnQualLow
            GraphicsQuality.MEDIUM -> R.id.btnQualMed
            GraphicsQuality.HIGH -> R.id.btnQualHigh
            GraphicsQuality.ULTRA -> R.id.btnQualUltra
        }
        binding.toggleQuality.check(qualBtn)

        binding.toggleFps.check(if (settings.targetFps <= 30) R.id.btnFps30 else R.id.btnFps60)

        val shadowBtn = when (settings.shadowQuality) {
            ShadowQuality.OFF -> R.id.btnShadowOff
            ShadowQuality.LOW -> R.id.btnShadowLow
            ShadowQuality.HIGH -> R.id.btnShadowHigh
        }
        binding.toggleShadows.check(shadowBtn)

        binding.sliderSensitivity.value = settings.controlSensitivity
        binding.tvSensitivityValue.text =
            "${getString(R.string.control_sensitivity)}: ${String.format("%.1fx", settings.controlSensitivity)}"

        binding.switchHandTracking.isChecked = settings.handTrackingEnabled
        binding.switchAutoFocus.isChecked = settings.autoFocus
        binding.switchDepth.isChecked = settings.depthEnabled
        binding.switchBatterySaver.isChecked = settings.batterySaver

        binding.toggleLanguage.check(
            if (settings.language == AppLanguage.AR) R.id.btnLangAr else R.id.btnLangEn
        )
    }

    private fun wireListeners() {
        binding.toggleQuality.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            settings.graphicsQuality = when (checkedId) {
                R.id.btnQualLow -> GraphicsQuality.LOW
                R.id.btnQualMed -> GraphicsQuality.MEDIUM
                R.id.btnQualUltra -> GraphicsQuality.ULTRA
                else -> GraphicsQuality.HIGH
            }
        }

        binding.toggleFps.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            settings.targetFps = if (checkedId == R.id.btnFps30) 30 else 60
        }

        binding.toggleShadows.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            settings.shadowQuality = when (checkedId) {
                R.id.btnShadowOff -> ShadowQuality.OFF
                R.id.btnShadowLow -> ShadowQuality.LOW
                else -> ShadowQuality.HIGH
            }
        }

        binding.sliderSensitivity.addOnChangeListener { _, value, _ ->
            settings.controlSensitivity = value
            binding.tvSensitivityValue.text =
                "${getString(R.string.control_sensitivity)}: ${String.format("%.1fx", value)}"
        }

        binding.switchHandTracking.setOnCheckedChangeListener { _, isChecked ->
            settings.handTrackingEnabled = isChecked
        }

        binding.switchAutoFocus.setOnCheckedChangeListener { _, isChecked ->
            settings.autoFocus = isChecked
        }

        binding.switchDepth.setOnCheckedChangeListener { _, isChecked ->
            settings.depthEnabled = isChecked
        }

        binding.switchBatterySaver.setOnCheckedChangeListener { _, isChecked ->
            settings.batterySaver = isChecked
        }

        binding.toggleLanguage.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val target = if (checkedId == R.id.btnLangAr) AppLanguage.AR else AppLanguage.EN
            if (settings.language != target) {
                settings.language = target
                LocaleHelper.applyLocale(target.code)
            }
        }
    }
}
