package com.example.arkmobile.importing

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ProgressBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.R
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView

class ImportJobAdapter(
    private val jobs: List<ImportJob>,
    private var isRedFilterActive: Boolean,
    private val onOpen: (ImportJob) -> Unit,
) : RecyclerView.Adapter<ImportJobAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val card: MaterialCardView = view.findViewById(R.id.card_import_job)
        val name: TextView = view.findViewById(R.id.tv_job_name)
        val stage: TextView = view.findViewById(R.id.tv_job_stage)
        val progress: ProgressBar = view.findViewById(R.id.progress_job)
        val error: TextView = view.findViewById(R.id.tv_job_error)
        val open: MaterialButton = view.findViewById(R.id.btn_job_open)
    }

    fun setRedFilterActive(active: Boolean) {
        if (isRedFilterActive == active) return
        isRedFilterActive = active
        notifyItemRangeChanged(0, jobs.size)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context).inflate(R.layout.item_import_job, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val job = jobs[position]
        val context = holder.itemView.context
        val accent = ContextCompat.getColor(
            context,
            R.color.amber_accent,
        )
        val cardBg = ContextCompat.getColor(
            context,
            R.color.card_bg,
        )
        val stroke = ContextCompat.getColor(
            context,
            R.color.card_stroke,
        )
        holder.card.setCardBackgroundColor(cardBg)
        holder.card.strokeColor = stroke
        holder.name.setTextColor(accent)
        holder.name.text = job.displayName
        holder.stage.text = job.stage
        holder.progress.progressTintList = ColorStateList.valueOf(accent)
        when {
            ((job.status == ImportStatus.WORKING) && (job.progress < 0)) -> {
                holder.progress.isIndeterminate = true
                holder.progress.visibility = View.VISIBLE
            }
            ((job.status == ImportStatus.WORKING) || (job.status == ImportStatus.WAITING)) -> {
                holder.progress.isIndeterminate = false
                holder.progress.visibility = View.VISIBLE
                holder.progress.progress = job.progress.coerceIn(0, 100)
            }
            else -> {
                holder.progress.visibility = View.GONE
            }
        }
        if (job.error.isNullOrBlank()) {
            holder.error.visibility = View.GONE
        } else {
            holder.error.visibility = View.VISIBLE
            holder.error.text = job.error
        }
        val canOpen = job.status == ImportStatus.SUCCESS && !job.outputPath.isNullOrBlank()
        holder.open.visibility = if (canOpen) View.VISIBLE else View.GONE
        holder.open.text = when (job.kind) {
            ImportKind.MAP -> context.getString(R.string.btn_open_map)
            ImportKind.ARCHIVE -> context.getString(R.string.btn_open_archive)
            else -> context.getString(R.string.btn_preview_text)
        }
        holder.open.setTextColor(accent)
        holder.open.strokeColor = ColorStateList.valueOf(accent)
        holder.open.setOnClickListener { onOpen(job) }
    }

    override fun getItemCount(): Int = jobs.size
}
