package com.example.arkmobile

import android.graphics.Bitmap
import android.graphics.Typeface
import android.util.LruCache
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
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
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

// Markdown **bold** emitted by the model (TextView does not parse it natively).
// Unmatched trailing ** while streaming stays literal until its pair arrives.
private val BOLD_PATTERN = Regex("""\*\*(.+?)\*\*""", RegexOption.DOT_MATCHES_ALL)

private fun styledText(raw: String): CharSequence {
    if (!raw.contains("**")) return raw
    val out = SpannableStringBuilder()
    var last = 0
    for (match in BOLD_PATTERN.findAll(raw)) {
        out.append(raw, last, match.range.first)
        val start = out.length
        out.append(match.groupValues[1])
        out.setSpan(StyleSpan(Typeface.BOLD), start, out.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        last = match.range.last + 1
    }
    out.append(raw, last, raw.length)
    return out
}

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

        holder.tvMessage.text = styledText(msg.text)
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

    // Streaming updates only change the message text; bind just that instead of
    // rebinding sender/photo/colors on every token.
    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_TEXT)) {
            holder.tvMessage.text = styledText(messages[position].text)
            return
        }
        onBindViewHolder(holder, position)
    }

    override fun getItemCount(): Int = messages.size

    companion object {
        const val PAYLOAD_TEXT = "text"

        // Shared across adapter instances; decoded chat photos are reused while scrolling.
        private val photoCache = object : LruCache<String, Bitmap>(
            (Runtime.getRuntime().maxMemory() / 1024 / 8).toInt().coerceAtLeast(2048),
        ) {
            override fun sizeOf(key: String, value: Bitmap): Int = (value.byteCount / 1024).coerceAtLeast(1)
        }
        private val photoExecutor: ExecutorService = Executors.newCachedThreadPool { runnable ->
            Thread(runnable, "chat-photo").apply { isDaemon = true }
        }
    }

    private fun bindPhoto(photo: ImageView, message: ChatMessage) {
        val path = message.imagePath
        if (path.isNullOrBlank()) {
            photo.setTag(null)
            photo.setImageDrawable(null)
            photo.visibility = View.GONE
            return
        }
        photo.contentDescription = message.text
        val cached = photoCache.get(path)
        if (cached != null) {
            photo.setTag(path)
            photo.setImageBitmap(cached)
            photo.visibility = View.VISIBLE
            return
        }
        // Decode off the UI thread: doing this synchronously in bind() janked scrolling.
        photo.setTag(path)
        photo.setImageDrawable(null)
        photo.visibility = View.GONE
        photoExecutor.execute {
            val bitmap = PhotoBitmaps.decodeUpright(path, 720)
            if (bitmap != null) photoCache.put(path, bitmap)
            photo.post {
                if (photo.getTag() == path && bitmap != null) {
                    photo.setImageBitmap(bitmap)
                    photo.visibility = View.VISIBLE
                }
            }
        }
    }
}
