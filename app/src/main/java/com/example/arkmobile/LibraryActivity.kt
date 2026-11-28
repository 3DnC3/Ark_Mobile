package com.example.arkmobile

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.importing.ImportActivity
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class LibraryActivity : AppCompatActivity() {

    private lateinit var storageManager: LibraryStorageManager
    private var isRedFilterActive = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_library)

        storageManager = LibraryStorageManager(this)
        isRedFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)

        applyThemeColors()

        val tvRepositoryPath = findViewById<TextView>(R.id.tv_repository_path)
        tvRepositoryPath.text = storageManager.documentsDir.absolutePath

        val btnBack = findViewById<ImageButton>(R.id.btn_back)
        btnBack.setOnClickListener { finish() }

        val btnDownloadCenter = findViewById<MaterialButton>(R.id.btn_open_download_center)
        btnDownloadCenter.setOnClickListener { openDownloadCenter() }

        val btnImportDoc = findViewById<MaterialButton>(R.id.btn_import_document)
        btnImportDoc.setOnClickListener {
            startActivity(ImportActivity.createIntent(this, isRedFilterActive))
        }

        loadRepositories()
    }

    private fun loadRepositories() {
        val allFiles = storageManager.getDownloadedFiles().filter { file ->
            !file.name.endsWith(".extracted.txt") && file.parentFile?.name != "extracted"
        }
        val emptyLayout = findViewById<LinearLayout>(R.id.layout_empty_state)
        val recyclerView = findViewById<RecyclerView>(R.id.rv_repository_list)

        if (allFiles.isEmpty()) {
            emptyLayout.visibility = View.VISIBLE
            recyclerView.visibility = View.GONE
        } else {
            emptyLayout.visibility = View.GONE
            recyclerView.visibility = View.VISIBLE
            recyclerView.layoutManager = LinearLayoutManager(this)
            recyclerView.adapter = RepositoryAdapter(allFiles) { file ->
                Toast.makeText(this, "Document: ${file.name} (${file.length() / 1024} KB)", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun openDownloadCenter() {
        val url = AppConstants.GITHUB_REPOSITORY_DATABASE_URL
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url))
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "Unable to open web browser: ${e.localizedMessage}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun applyThemeColors() {
        val accentColor = ContextCompat.getColor(this, R.color.amber_accent)
        val bgColor = ContextCompat.getColor(this, R.color.bg_dark)
        val cardBgColor = ContextCompat.getColor(this, R.color.card_bg)
        val cardStrokeColor = ContextCompat.getColor(this, R.color.card_stroke)

        findViewById<LinearLayout>(R.id.root_library_layout).setBackgroundColor(bgColor)

        findViewById<ImageButton>(R.id.btn_back).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_library_header).setTextColor(accentColor)
        findViewById<TextView>(R.id.tv_repository_path).setTextColor(accentColor)

        val cardPath = findViewById<MaterialCardView>(R.id.card_path_info)
        cardPath.setCardBackgroundColor(cardBgColor)
        cardPath.strokeColor = cardStrokeColor

        findViewById<ImageView>(R.id.iv_empty_icon).imageTintList = ColorStateList.valueOf(accentColor)
        findViewById<TextView>(R.id.tv_empty_title).setTextColor(accentColor)

        val btnOpenDl = findViewById<MaterialButton>(R.id.btn_open_download_center)
        btnOpenDl.setBackgroundColor(cardBgColor)
        btnOpenDl.setTextColor(accentColor)
        btnOpenDl.iconTint = ColorStateList.valueOf(accentColor)
        btnOpenDl.strokeColor = ColorStateList.valueOf(accentColor)

        val btnImportDoc = findViewById<MaterialButton>(R.id.btn_import_document)
        btnImportDoc.setBackgroundColor(cardBgColor)
        btnImportDoc.setTextColor(accentColor)
        btnImportDoc.iconTint = ColorStateList.valueOf(accentColor)
        btnImportDoc.strokeColor = ColorStateList.valueOf(accentColor)

        ScreenDisplay.apply(window, SettingsManager(this), isRedFilterActive, bgColor)
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, isRedFilterActive: Boolean): Intent {
            return Intent(context, LibraryActivity::class.java).apply {
                putExtra(EXTRA_RED_FILTER_ACTIVE, isRedFilterActive)
            }
        }
    }
}

