package com.example.arkmobile.storage

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.appcompat.widget.AppCompatCheckBox
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.R
import com.example.arkmobile.RepositoryAdapter
import com.google.android.material.card.MaterialCardView
import java.io.File

data class StorageRow(
    val label: String,
    val file: File?,
    val directory: Boolean,
    val locked: Boolean,
    val selectable: Boolean,
    val detail: String,
)

class StorageEntryAdapter(
    private val rows: List<StorageRow>,
    private val onOpen: (StorageRow) -> Unit,
    private val onSelectionChanged: (List<StorageRow>) -> Unit,
    initialSelection: Set<String> = emptySet(),
) : RecyclerView.Adapter<StorageEntryAdapter.ViewHolder>() {

    private val selected = linkedSetOf<String>().apply {
        val present = rows.asSequence().map { keyOf(it) }.toSet()
        addAll(initialSelection.intersect(present))
    }

    fun selectedRows(): List<StorageRow> = rows.filter { selected.contains(keyOf(it)) }

    fun selectableCount(): Int = rows.count { it.selectable }

    fun selectAll() {
        selected.clear()
        rows.filter { it.selectable }.forEach { selected.add(keyOf(it)) }
        notifyItemRangeChanged(0, rows.size)
        onSelectionChanged(selectedRows())
    }

    fun clearSelection() {
        if (selected.isEmpty()) return
        selected.clear()
        notifyItemRangeChanged(0, rows.size)
        onSelectionChanged(emptyList())
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val card: MaterialCardView = view.findViewById(R.id.card_file)
        val icon: android.widget.ImageView = view.findViewById(R.id.iv_file_icon)
        val extension: TextView = view.findViewById(R.id.tv_file_ext)
        val name: TextView = view.findViewById(R.id.tv_file_name)
        val detail: TextView = view.findViewById(R.id.tv_file_size)
        val check: AppCompatCheckBox = view.findViewById(R.id.check_file)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_storage_entry, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val row = rows[position]
        val context = holder.itemView.context
        val key = keyOf(row)
        val selectedNow = selected.contains(key)
        val accent = ContextCompat.getColor(context, R.color.amber_accent)
        val ink = if ((row.directory) || (row.file == null)) {
            accent
        } else {
            ContextCompat.getColor(context, RepositoryAdapter.extensionColor(row.file.extension))
        }

        holder.icon.setImageResource(if (row.directory || row.locked) R.drawable.ic_library else R.drawable.ic_file)
        holder.icon.imageTintList = ColorStateList.valueOf(ink)
        if (row.directory || row.file == null) {
            holder.extension.visibility = View.GONE
        } else {
            holder.extension.visibility = View.VISIBLE
            holder.extension.text = RepositoryAdapter.extensionLabel(row.file.extension)
            holder.extension.setTextColor(ink)
        }

        holder.name.text = row.label
        holder.name.setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        holder.detail.text = row.detail
        holder.detail.setTextColor(ContextCompat.getColor(context, R.color.text_secondary))
        holder.card.setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_bg))
        holder.card.strokeColor = ContextCompat.getColor(
            context,
            if (selectedNow) R.color.field_green else R.color.card_stroke,
        )
        holder.check.visibility = if (row.selectable) View.VISIBLE else View.GONE
        holder.check.isChecked = selectedNow
        holder.check.buttonTintList = ColorStateList.valueOf(accent)
        holder.check.contentDescription = context.getString(R.string.library_select_file, row.label)
        holder.check.setOnClickListener { toggle(holder.bindingAdapterPosition) }
        holder.card.setOnClickListener { onOpen(row) }
        holder.card.setOnLongClickListener {
            toggle(holder.bindingAdapterPosition)
            true
        }
    }

    override fun getItemCount(): Int = rows.size

    private fun toggle(position: Int) {
        if (position == RecyclerView.NO_POSITION) return
        val row = rows[position]
        if (!row.selectable) return
        val key = keyOf(row)
        if (!selected.add(key)) selected.remove(key)
        notifyItemChanged(position)
        onSelectionChanged(selectedRows())
    }

    companion object {
        fun keyOf(row: StorageRow): String = row.file?.absolutePath ?: "locked:${row.label}"
    }
}
