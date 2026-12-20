package com.example.arkmobile

import android.content.Context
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
import com.example.arkmobile.library.LibraryFileGroup
import com.example.arkmobile.library.LibraryFileLabel
import com.example.arkmobile.library.LibraryPaths
import com.google.android.material.card.MaterialCardView
import java.io.File

/**
 * One row per [LibraryFileGroup]: files that share a name but differ by
 * extension (and their metadata sidecars) read as a single library title.
 */
class RepositoryAdapter(
    private val groups: List<LibraryFileGroup>,
    private val onOpen: (LibraryFileGroup) -> Unit,
    private val onSelectionChanged: (List<File>) -> Unit,
    initialSelection: Set<String> = emptySet(),
) : RecyclerView.Adapter<RepositoryAdapter.ViewHolder>() {

    private val selected = linkedSetOf<String>().apply {
        groups.forEach { group ->
            if (group.files.isNotEmpty() &&
                group.files.all { file -> file.absolutePath in initialSelection }
            ) {
                add(group.key)
            }
        }
    }

    /** Every file inside the checked titles, so delete removes the whole bundle. */
    fun selectedFiles(): List<File> =
        groups.filter { it.key in selected }.flatMap { it.files }

    /** True when every visible title is checked. */
    fun allSelected(): Boolean = groups.isNotEmpty() && selected.size == groups.size

    fun selectAll() {
        selected.clear()
        groups.forEach { selected.add(it.key) }
        notifyItemRangeChanged(0, groups.size)
        onSelectionChanged(selectedFiles())
    }

    fun clearSelection() {
        if (selected.isEmpty()) return
        selected.clear()
        notifyItemRangeChanged(0, groups.size)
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
        val group = groups[position]
        val file = group.primary
        val context = holder.itemView.context
        val selectedNow = selected.contains(group.key)
        val label = extensionLabel(file.extension)
        val ink = ContextCompat.getColor(context, extensionColor(file.extension))
        val accent = ContextCompat.getColor(context, R.color.amber_accent)
        val sizeOnly = LibraryDownloadService.formatBytes(group.sizeBytes)
        val branch = LibraryPaths.storageBranch(file)
        val title = displayTitle(context, group)
        val kind = group.kindResources()
            .map { context.getString(it) }
            .distinct()
            .joinToString(", ")
        val sizeText = if (branch == null) {
            context.getString(R.string.library_file_location, kind, sizeOnly)
        } else {
            context.getString(
                R.string.library_file_details,
                kind,
                sizeOnly,
                context.getString(LibraryPaths.branchTitleRes(branch)),
            )
        }

        holder.icon.setImageResource(R.drawable.ic_file)
        holder.icon.imageTintList = ColorStateList.valueOf(ink)
        holder.icon.contentDescription = context.getString(R.string.library_file_type, label)

        holder.extension.text = label
        holder.extension.setTextColor(ink)

        holder.name.text = title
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
            title,
            sizeText,
        )

        holder.check.isChecked = selectedNow
        holder.check.buttonTintList = ColorStateList.valueOf(accent)
        holder.check.contentDescription = context.getString(R.string.library_select_file, title)
        holder.check.setOnClickListener {
            toggle(holder.bindingAdapterPosition)
        }
        holder.card.setOnClickListener { onOpen(group) }
        holder.card.setOnLongClickListener {
            toggle(holder.bindingAdapterPosition)
            true
        }
    }

    override fun getItemCount(): Int = groups.size

    private fun displayTitle(context: Context, group: LibraryFileGroup): String {
        if (group.metadataOnly) {
            LibraryFileLabel.metadataSubject(group.primary)?.let { subject ->
                return context.getString(R.string.library_metadata_for, subject)
            }
        }
        return group.title.ifBlank { group.primary.name }
    }

    private fun toggle(position: Int) {
        if (position == RecyclerView.NO_POSITION) return
        val key = groups[position].key
        if (!selected.add(key)) selected.remove(key)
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
