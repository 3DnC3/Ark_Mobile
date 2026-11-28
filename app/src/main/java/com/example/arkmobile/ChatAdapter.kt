package com.example.arkmobile

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView

class ChatAdapter(
    private val messages: List<ChatMessage>,
) : RecyclerView.Adapter<ChatAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val rootLayout: LinearLayout = view as LinearLayout
        val cardBubble: MaterialCardView = view.findViewById(R.id.card_chat_bubble)
        val tvSender: TextView = view.findViewById(R.id.tv_sender_name)
        val tvMessage: TextView = view.findViewById(R.id.tv_message_text)
        val photo: ImageView = view.findViewById(R.id.iv_message_photo)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_chat_message, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val msg = messages[position]
        val context = holder.itemView.context

        val accentColor = ContextCompat.getColor(
            context,
            R.color.amber_accent,
        )
        val cardStrokeColor = ContextCompat.getColor(
            context,
            R.color.card_stroke,
        )

        holder.tvMessage.text = msg.text
        holder.tvMessage.setTextColor(accentColor)
        holder.tvSender.setTextColor(accentColor)
        bindPhoto(holder.photo, msg)

        if (msg.sender == MessageSender.USER) {
            holder.rootLayout.gravity = Gravity.END
            holder.tvSender.setText(R.string.sender_user)
            val userBg = ContextCompat.getColor(
                context,
                R.color.card_bg,
            )
            holder.cardBubble.setCardBackgroundColor(userBg)
        } else {
            holder.rootLayout.gravity = Gravity.START
            holder.tvSender.setText(R.string.sender_ai)
            val aiBg = ContextCompat.getColor(
                context,
                R.color.bg_dark,
            )
            holder.cardBubble.setCardBackgroundColor(aiBg)
        }

        holder.cardBubble.strokeColor = cardStrokeColor
    }

    override fun getItemCount(): Int = messages.size

    private fun bindPhoto(photo: ImageView, message: ChatMessage) {
        val path = message.imagePath
        photo.setImageDrawable(null)
        if (path.isNullOrBlank()) {
            photo.visibility = View.GONE
            return
        }
        val bitmap = PhotoBitmaps.decodeUpright(path, 720)
        if (bitmap == null) {
            photo.visibility = View.GONE
            return
        }
        photo.visibility = View.VISIBLE
        photo.contentDescription = message.text
        photo.setImageBitmap(bitmap)
    }
}
