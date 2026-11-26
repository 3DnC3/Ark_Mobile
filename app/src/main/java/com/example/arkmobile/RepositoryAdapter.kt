package com.example.arkmobile

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import java.io.File

class RepositoryAdapter(
    private val files: List<File>,
    private var isRedFilterActive: Boolean = false,
    private val onFileClick: (File) -> Unit,
) : RecyclerView.Adapter<RepositoryAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val cardView: MaterialCardView = view.findViewById(R.id.card_view)
        val iconImageView: ImageView = view.findViewById(R.id.iv_card_icon)
        val titleTextView: TextView = view.findViewById(R.id.tv_card_title)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_dashboard_card, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val file = files[position]
        val context = holder.itemView.context

        val accentColor = ContextCompat.getColor(
            context,
            if (isRedFilterActive) R.color.red_accent else R.color.amber_accent,
        )
        val cardBgColor = ContextCompat.getColor(
            context,
            if (isRedFilterActive) R.color.red_card_bg else R.color.card_bg,
        )
        val cardStrokeColor = ContextCompat.getColor(
            context,
            if (isRedFilterActive) R.color.red_card_stroke else R.color.card_stroke,
        )

        val iconRes = if (file.isDirectory) R.drawable.ic_library else R.drawable.ic_download
        holder.iconImageView.setImageResource(iconRes)
        holder.iconImageView.imageTintList = ColorStateList.valueOf(accentColor)

        holder.titleTextView.text = file.name
        holder.titleTextView.setTextColor(accentColor)

        holder.cardView.setCardBackgroundColor(cardBgColor)
        holder.cardView.strokeColor = cardStrokeColor

        holder.cardView.setOnClickListener {
            onFileClick(file)
        }
    }

    override fun getItemCount(): Int = files.size
}
