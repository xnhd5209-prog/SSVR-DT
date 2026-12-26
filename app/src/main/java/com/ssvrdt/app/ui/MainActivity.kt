package com.ssvrdt.app.ui

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.ar.core.ArCoreApk
import com.ssvrdt.app.R
import com.ssvrdt.app.databinding.ActivityMainBinding
import com.ssvrdt.app.settings.AppLanguage
import com.ssvrdt.app.settings.SettingsManager
import com.ssvrdt.app.util.LocaleHelper

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var settings: SettingsManager
    private var arSupported = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = SettingsManager(this)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        binding.btnLangQuick.setOnClickListener {
            val next = if (settings.language == AppLanguage.AR) AppLanguage.EN else AppLanguage.AR
            settings.language = next
            LocaleHelper.applyLocale(next.code)
        }

        binding.btnStartAr.setOnClickListener {
            if (!arSupported) {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.app_name)
                    .setMessage(R.string.arcore_unsupported)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
                return@setOnClickListener
            }
            startActivity(Intent(this, ArWorkspaceActivity::class.java))
        }

        binding.btnProjects.setOnClickListener {
            startActivity(Intent(this, ProjectsActivity::class.java))
        }

        binding.btnSettings.setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }

        checkArCoreAvailability()
    }

    private fun checkArCoreAvailability() {
        val availability = ArCoreApk.getInstance().checkAvailability(this)
        if (availability.isTransient) {
            Handler(Looper.getMainLooper()).postDelayed({ checkArCoreAvailability() }, 250L)
            return
        }

        when {
            availability.isSupported -> {
                arSupported = true
                if (availability == ArCoreApk.Availability.SUPPORTED_INSTALLED) {
                    binding.tvArStatus.setText(R.string.arcore_supported)
                    binding.viewArDot.backgroundTintList =
                        ContextCompat.getColorStateList(this, R.color.accent_emerald)
                } else {
                    binding.tvArStatus.setText(R.string.arcore_needs_install)
                    binding.viewArDot.backgroundTintList =
                        ContextCompat.getColorStateList(this, R.color.accent_amber)
                }
            }
            else -> {
                arSupported = false
                binding.tvArStatus.setText(R.string.arcore_unsupported)
                binding.viewArDot.backgroundTintList =
                    ContextCompat.getColorStateList(this, R.color.accent_rose)
            }
        }
    }
}
