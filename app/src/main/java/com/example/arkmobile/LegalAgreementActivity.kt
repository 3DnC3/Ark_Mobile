package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.content.ContextCompat
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class LegalAgreementActivity : ArkActivity() {

    private lateinit var settingsManager: SettingsManager
    private var reviewOnly = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_legal_agreement)

        settingsManager = SettingsManager(this)
        reviewOnly = intent.getBooleanExtra(EXTRA_REVIEW_ONLY, false)

        setupUI()
        applyThemeColors()
    }

    private fun setupUI() {
        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        val actionBar = findViewById<View>(R.id.layout_action_bar)
        val cbAgree = findViewById<CheckBox>(R.id.cb_agree)
        val btnAgree = findViewById<MaterialButton>(R.id.btn_agree)
        val tvVersion = findViewById<TextView>(R.id.tv_version)

        tvVersion.text = getString(R.string.legal_version_label, SettingsManager.CURRENT_AGREEMENT_VERSION)

        if (reviewOnly) {
            // Read-only review mode from Settings
            actionBar.visibility = View.GONE
            btnBack.setOnClickListener { finish() }
        } else {
            // Mandatory first-launch agreement mode
            btnBack.visibility = View.GONE // Do not allow escaping via back arrow without agreeing

            cbAgree.setOnCheckedChangeListener { _, isChecked ->
                btnAgree.isEnabled = isChecked
            }

            btnAgree.setOnClickListener {
                if (cbAgree.isChecked) {
                    settingsManager.acceptedAgreementVersion = SettingsManager.CURRENT_AGREEMENT_VERSION
                    settingsManager.agreementAcceptedTimestamp = System.currentTimeMillis()
                    setResult(RESULT_OK)
                    finish()
                }
            }

            onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    finishAffinity()
                }
            })
        }
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val cardStrokeColor = ContextCompat.getColor(this, R.color.card_stroke)

        findViewById<View>(android.R.id.content).setBackgroundColor(bgColor)
        findViewById<TextView>(R.id.tv_legal_header).setTextColor(accentColor)
        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)

        val cardNotice = findViewById<MaterialCardView>(R.id.card_notice)
        cardNotice.setCardBackgroundColor(cardBgColor)
        cardNotice.strokeColor = cardStrokeColor

        findViewById<TextView>(R.id.tv_notice).setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        findViewById<TextView>(R.id.tv_version).setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
        findViewById<TextView>(R.id.tv_legal_body).setTextColor(ContextCompat.getColor(this, R.color.text_primary))

        val actionBar = findViewById<View>(R.id.layout_action_bar)
        actionBar.setBackgroundColor(cardBgColor)

        findViewById<CheckBox>(R.id.cb_agree).setTextColor(ContextCompat.getColor(this, R.color.text_primary))
        val btnAgree = findViewById<MaterialButton>(R.id.btn_agree)
        btnAgree.backgroundTintList = ColorStateList.valueOf(cardBgColor)
        btnAgree.setTextColor(accentColor)
        btnAgree.strokeColor = ColorStateList.valueOf(accentColor)

        ScreenDisplay.apply(window, settingsManager, settingsManager.isRedFilterActive, bgColor)
    }

    companion object {
        const val EXTRA_REVIEW_ONLY = "extra_review_only"

        fun createIntent(context: Context, reviewOnly: Boolean = false): Intent {
            return Intent(context, LegalAgreementActivity::class.java).apply {
                putExtra(EXTRA_REVIEW_ONLY, reviewOnly)
            }
        }
    }
}
