package com.example.arkmobile

import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView

class ChatAdapter(
    private val messages: List<ChatMessage>,
    private var isRedFilterActive: Boolean = false,
) : RecyclerView.Adapter<ChatAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val rootLayout: LinearLayout = view as LinearLayout
        val cardBubble: MaterialCardView = view.findViewById(R.id.card_chat_bubble)
        val tvSender: TextView = view.findViewById(R.id.tv_sender_name)
        val tvMessage: TextView = view.findViewById(R.id.tv_message_text)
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
            if (isRedFilterActive) R.color.red_accent else R.color.amber_accent,
        )
        val cardStrokeColor = ContextCompat.getColor(
            context,
            if (isRedFilterActive) R.color.red_card_stroke else R.color.card_stroke,
        )

        holder.tvMessage.text = msg.text
        holder.tvMessage.setTextColor(accentColor)
        holder.tvSender.setTextColor(accentColor)

        if (msg.sender == MessageSender.USER) {
            holder.rootLayout.gravity = Gravity.END
            holder.tvSender.setText(R.string.sender_user)
            val userBg = ContextCompat.getColor(
                context,
                if (isRedFilterActive) R.color.red_card_bg else R.color.card_bg,
            )
            holder.cardBubble.setCardBackgroundColor(userBg)
        } else {
            holder.rootLayout.gravity = Gravity.START
            holder.tvSender.setText(R.string.sender_ai)
            val aiBg = ContextCompat.getColor(
                context,
                if (isRedFilterActive) R.color.red_bg_dark else R.color.bg_dark,
            )
            holder.cardBubble.setCardBackgroundColor(aiBg)
        }

        holder.cardBubble.strokeColor = cardStrokeColor
    }

    override fun getItemCount(): Int = messages.size
}
