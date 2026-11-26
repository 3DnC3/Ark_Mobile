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

class DashboardAdapter(
    private val items: List<MenuItem>,
    private var isRedFilterActive: Boolean = false,
    private val onItemClick: (MenuItem) -> Unit,
) : RecyclerView.Adapter<DashboardAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val cardView: MaterialCardView = view.findViewById(R.id.card_view)
        val iconImageView: ImageView = view.findViewById(R.id.iv_card_icon)
        val titleTextView: TextView = view.findViewById(R.id.tv_card_title)
    }

    fun setRedFilterActive(active: Boolean) {
        if (isRedFilterActive != active) {
            isRedFilterActive = active
            notifyDataSetChanged()
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_dashboard_card, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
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

        holder.iconImageView.setImageResource(item.iconResId)
        holder.iconImageView.imageTintList = ColorStateList.valueOf(accentColor)

        holder.titleTextView.setText(item.titleResId)
        holder.titleTextView.setTextColor(accentColor)

        holder.cardView.setCardBackgroundColor(cardBgColor)
        holder.cardView.strokeColor = cardStrokeColor

        holder.cardView.setOnClickListener {
            onItemClick(item)
        }
    }

    override fun getItemCount(): Int = items.size
}
