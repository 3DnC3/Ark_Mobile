package com.example.arkmobile.comms


import com.example.arkmobile.TopToast
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import kotlinx.coroutines.launch

class CommsNodeActivity : AppCompatActivity() {

    private var redFilterActive = false
    private var filled = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_comms_node)
        redFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_save_name).setOnClickListener { save() }
        applyWindow()
        lifecycleScope.launch {
            MeshRadio.ui.collect { state ->
                if (!filled && (state.selfLongName.isNotBlank() || state.selfShortName.isNotBlank())) {
                    findViewById<EditText>(R.id.et_long_name).setText(state.selfLongName)
                    findViewById<EditText>(R.id.et_short_name).setText(state.selfShortName)
                    filled = true
                }
                findViewById<View>(R.id.btn_save_name).isEnabled = state.canSend
                findViewById<TextView>(R.id.tv_name_status).text = if (state.canSend) {
                    getString(R.string.comms_name_ready)
                } else {
                    state.detail
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        applyWindow()
    }

    private fun save() {
        val longName = findViewById<EditText>(R.id.et_long_name).text.toString()
        val shortName = findViewById<EditText>(R.id.et_short_name).text.toString()
        lifecycleScope.launch {
            val error = MeshRadio.setOwnNames(longName, shortName)
            if (error == null) {
                TopToast.makeText(this@CommsNodeActivity, R.string.comms_name_saved, Toast.LENGTH_LONG).show()
                finish()
            } else {
                TopToast.makeText(this@CommsNodeActivity, error, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun applyWindow() {
        val root = findViewById<View>(R.id.root_comms_node)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ScreenDisplay.apply(
            window,
            SettingsManager(this),
            redFilterActive,
            ContextCompat.getColor(this, R.color.bg_dark),
        )
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, redFilterActive: Boolean): Intent {
            return Intent(context, CommsNodeActivity::class.java)
                .putExtra(EXTRA_RED_FILTER_ACTIVE, redFilterActive)
        }
    }
}
