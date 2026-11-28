package com.example.arkmobile

import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView

class DashboardAdapter(
    private val items: List<MenuItem>,
    private val onItemClick: (MenuItem) -> Unit,
) : RecyclerView.Adapter<DashboardAdapter.ViewHolder>() {

    private var tileHeight = 0

    fun setTileHeight(height: Int) {
        if (height <= 0 || height == tileHeight) return
        tileHeight = height
        notifyItemRangeChanged(0, itemCount)
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val cardView: MaterialCardView = view.findViewById(R.id.card_view)
        val iconImageView: ImageView = view.findViewById(R.id.iv_card_icon)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_home_tile, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val item = items[position]
        val context = holder.itemView.context

        if (tileHeight > 0 && holder.itemView.layoutParams.height != tileHeight) {
            holder.itemView.layoutParams.height = tileHeight
        }

        holder.iconImageView.setImageResource(item.iconResId)
        holder.iconImageView.imageTintList = null
        holder.iconImageView.colorFilter = null
        holder.iconImageView.contentDescription = context.getString(item.titleResId)

        holder.cardView.setCardBackgroundColor(Color.TRANSPARENT)
        holder.cardView.strokeWidth = 0
        holder.cardView.setOnClickListener {
            onItemClick(item)
        }
    }

    override fun getItemCount(): Int = items.size
}
