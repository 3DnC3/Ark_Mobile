package com.example.arkmobile.cards

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import com.example.arkmobile.diagnose.SurvivalDiagnosticsStore
import com.example.arkmobile.synthesize.LlamaEngine

/**
 * Shows one card from the asset file. It does not load a chat model or open
 * the library database.
 */
class EmergencyCardActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        try {
            showCard()
        } finally {
            val started = intent.getLongExtra(EXTRA_STARTED, 0L)
            if (started > 0L) {
                SurvivalDiagnosticsStore.record(
                    this,
                    "cards",
                    mapOf(
                        "openMs" to (SystemClock.elapsedRealtime() - started).toString(),
                        "modelLoaded" to LlamaEngine.isLoaded().toString(),
                    ),
                )
            }
        }
    }

    private fun showCard() {
        setContentView(R.layout.activity_emergency_card)
        val redFilter = intent.getBooleanExtra(EXTRA_RED_FILTER, false)
        val background = ContextCompat.getColor(this, R.color.bg_dark)
        ScreenDisplay.apply(window, SettingsManager(this), redFilter, background)

        findViewById<View>(R.id.card_back).setOnClickListener { finish() }
        val cardId = intent.getStringExtra(EXTRA_CARD_ID).orEmpty()
        val card = EmergencyCardRepository.load(this).cards.firstOrNull { it.id == cardId }
        if (card == null) {
            findViewById<TextView>(R.id.card_title).text = getString(R.string.emergency_card_missing)
            return
        }
        findViewById<TextView>(R.id.card_title).text = card.title
        findViewById<TextView>(R.id.card_urgency).text = getString(
            R.string.emergency_card_urgency,
            card.urgency,
        )
        findViewById<TextView>(R.id.card_review).text = getString(
            R.string.emergency_card_reviewed,
            card.reviewDate,
        )
        findViewById<TextView>(R.id.card_source).text = getString(
            R.string.emergency_card_source,
            card.sourceName,
            card.source,
        )
        val banner = findViewById<TextView>(R.id.card_placeholder_banner)
        banner.visibility = if (card.placeholder) View.VISIBLE else View.GONE
        bindLines(findViewById(R.id.card_steps), card.steps)
        bindLines(findViewById(R.id.card_warnings), card.warnings)
    }

    private fun bindLines(container: LinearLayout, lines: List<String>) {
        container.removeAllViews()
        for (line in lines) {
            val view = TextView(this)
            view.text = line
            view.setTextColor(ContextCompat.getColor(this, R.color.text_primary))
            view.textSize = 16f
            view.setPadding(0, 8, 0, 8)
            container.addView(view)
        }
    }

    companion object {
        private const val EXTRA_CARD_ID = "emergency_card_id"
        private const val EXTRA_RED_FILTER = "red_filter_active"

        fun createIntent(
            context: Context,
            cardId: String,
            redFilterActive: Boolean,
            startedElapsed: Long = 0L,
        ): Intent =
            Intent(context, EmergencyCardActivity::class.java)
                .putExtra(EXTRA_CARD_ID, cardId)
                .putExtra(EXTRA_RED_FILTER, redFilterActive)
                .putExtra(EXTRA_STARTED, startedElapsed)

        private const val EXTRA_STARTED = "started_elapsed"
    }
}
