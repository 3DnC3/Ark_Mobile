package com.example.arkmobile

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.library.LibraryDownloadService
import com.example.arkmobile.library.LibraryPaths
import com.google.android.material.card.MaterialCardView
import java.io.File

class RepositoryAdapter(
    private val files: List<File>,
    private val onOpen: (File) -> Unit,
    private val onSelectionChanged: (List<File>) -> Unit,
    initialSelection: Set<String> = emptySet(),
) : RecyclerView.Adapter<RepositoryAdapter.ViewHolder>() {

    private val selected = linkedSetOf<String>().apply {
        val present = files.asSequence().map { it.absolutePath }.toSet()
        addAll(initialSelection.intersect(present))
    }

    fun selectedFiles(): List<File> = files.filter { selected.contains(it.absolutePath) }

    fun selectAll() {
        selected.clear()
        files.forEach { selected.add(it.absolutePath) }
        notifyItemRangeChanged(0, files.size)
        onSelectionChanged(selectedFiles())
    }

    fun clearSelection() {
        if (selected.isEmpty()) return
        selected.clear()
        notifyItemRangeChanged(0, files.size)
        onSelectionChanged(emptyList())
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val card: MaterialCardView = view.findViewById(R.id.card_file)
        val icon: ImageView = view.findViewById(R.id.iv_file_icon)
        val extension: TextView = view.findViewById(R.id.tv_file_ext)
        val name: TextView = view.findViewById(R.id.tv_file_name)
        val size: TextView = view.findViewById(R.id.tv_file_size)
        val check: CheckBox = view.findViewById(R.id.check_file)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_library_file, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val file = files[position]
        val context = holder.itemView.context
        val selectedNow = selected.contains(file.absolutePath)
        val label = extensionLabel(file.extension)
        val ink = ContextCompat.getColor(context, extensionColor(file.extension))
        val accent = ContextCompat.getColor(context, R.color.amber_accent)
        val sizeOnly = LibraryDownloadService.formatBytes(file.length())
        val branch = LibraryPaths.storageBranch(file)
        val sizeText = if (branch == null) {
            sizeOnly
        } else {
            context.getString(
                R.string.library_file_location,
                context.getString(LibraryPaths.branchTitleRes(branch)),
                sizeOnly,
            )
        }

        holder.icon.setImageResource(R.drawable.ic_file)
        holder.icon.imageTintList = ColorStateList.valueOf(ink)
        holder.icon.contentDescription = context.getString(R.string.library_file_type, label)

        holder.extension.text = label
        holder.extension.setTextColor(ink)

        holder.name.text = file.name
        holder.name.setTextColor(ContextCompat.getColor(context, R.color.text_primary))
        holder.size.text = sizeText
        holder.size.setTextColor(ContextCompat.getColor(context, R.color.text_secondary))

        holder.card.setCardBackgroundColor(ContextCompat.getColor(context, R.color.card_bg))
        holder.card.strokeColor = ContextCompat.getColor(
            context,
            if (selectedNow) R.color.field_green else R.color.card_stroke,
        )
        holder.card.contentDescription = context.getString(
            if (selectedNow) R.string.library_file_row_selected else R.string.library_file_row,
            file.name,
            sizeText,
        )

        holder.check.isChecked = selectedNow
        holder.check.buttonTintList = ColorStateList.valueOf(accent)
        holder.check.contentDescription = context.getString(R.string.library_select_file, file.name)
        holder.check.setOnClickListener {
            toggle(holder.bindingAdapterPosition)
        }
        holder.card.setOnClickListener { onOpen(file) }
        holder.card.setOnLongClickListener {
            toggle(holder.bindingAdapterPosition)
            true
        }
    }

    override fun getItemCount(): Int = files.size

    private fun toggle(position: Int) {
        if (position == RecyclerView.NO_POSITION) return
        val path = files[position].absolutePath
        if (!selected.add(path)) selected.remove(path)
        notifyItemChanged(position)
        onSelectionChanged(selectedFiles())
    }

    companion object {
        fun extensionLabel(extension: String): String = when (extension.lowercase()) {
            "markdown" -> "MD"
            "mbtiles" -> "MB"
            else -> extension.uppercase().take(4).ifBlank { "FILE" }
        }

        fun extensionColor(extension: String): Int = when (extension.lowercase()) {
            "mbtiles", "gpx", "kml", "geojson" -> R.color.field_green
            "txt", "md", "markdown" -> R.color.text_secondary
            else -> R.color.amber_accent
        }
    }
}
