package com.example.arkmobile

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Typeface
import android.util.LruCache
import android.graphics.Color
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.method.LinkMovementMethod
import android.text.style.ClickableSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.text.style.UnderlineSpan
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.bible.BibleActivity
import com.example.arkmobile.library.GutenbergEpubCatalog
import com.example.arkmobile.library.LibraryDocumentOpener
import com.example.arkmobile.library.LibraryFileAccess
import com.example.arkmobile.library.ZimReaderActivity
import com.google.android.material.card.MaterialCardView
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

// Markdown **bold** emitted by the model (TextView does not parse it natively).
// Unmatched trailing ** while streaming stays literal until its pair arrives.
private val BOLD_PATTERN = Regex("""\*\*(.+?)\*\*""", RegexOption.DOT_MATCHES_ALL)

private fun styledText(
    raw: String,
    links: List<SourceLink> = emptyList(),
    linkColor: Int = WARNING_RED,
    onLinkClick: (SourceLink) -> Unit = {},
    warningPrefixes: List<String> = WARNING_LINE_PREFIXES,
): CharSequence {
    val hasBold = raw.contains("**")
    val hasWarning = warningPrefixes.any { raw.lineSequence().any { line -> line.startsWith(it) } }
    if (!hasBold && !hasWarning && links.isEmpty()) return raw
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
    if (hasWarning) {
        // Identify warnings/disclaimers render in red bold lettering.
        var lineStart = 0
        val plain = out.toString()
        for (index in plain.indices) {
            if (plain[index] == '\n' || index == plain.lastIndex) {
                val lineEnd = if (plain[index] == '\n') index else plain.length
                val line = plain.substring(lineStart, lineEnd)
                if (warningPrefixes.any { line.startsWith(it) }) {
                    out.setSpan(
                        ForegroundColorSpan(WARNING_RED),
                        lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                    out.setSpan(
                        StyleSpan(Typeface.BOLD),
                        lineStart, lineEnd, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                lineStart = index + 1
            }
        }
    }
    // Source links are spanned here, BEFORE setText: TextView copies the
    // CharSequence on setText (NORMAL buffer), so spans added afterwards
    // would land on a detached builder and never render or receive clicks.
    if (links.isNotEmpty()) {
        // Link each label where it first appears. Labels are not assumed to
        // follow the same order as the message, so a family name printed
        // above the other candidates still receives its span.
        val ordered = links.mapNotNull { link ->
            val start = out.indexOf(link.label)
            if (start < 0) null else link to start
        }.sortedBy { it.second }
        var searchFrom = 0
        for ((link, _) in ordered) {
            val start = out.indexOf(link.label, searchFrom)
            if (start < 0) continue
            val end = start + link.label.length
            out.setSpan(
                object : ClickableSpan() {
                    override fun onClick(view: View) = onLinkClick(link)
                },
                start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
            out.setSpan(ForegroundColorSpan(linkColor), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(UnderlineSpan(), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            searchFrom = end
        }
    }
    return out
}

private val WARNING_LINE_PREFIXES = listOf(
    "NOT 100% CONFIDENT",
    "Medical disclaimer:",
    "WARNING:",
)

// Muted dark red: clearly red against the dark chat background, without the
// glare of pure Color.RED.
private val WARNING_RED = Color.rgb(205, 62, 62)

class ChatAdapter(
    private val messages: List<ChatMessage>,
) : RecyclerView.Adapter<ChatAdapter.ViewHolder>() {

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val rootLayout: LinearLayout = view as LinearLayout
        val cardBubble: MaterialCardView = view.findViewById(R.id.card_chat_bubble)
        val cardPhoto: MaterialCardView = view.findViewById(R.id.card_chat_photo)
        val tvSender: TextView = view.findViewById(R.id.tv_sender_name)
        val tvMessage: TextView = view.findViewById(R.id.tv_message_text)
        val tvSearchStatus: TextView = view.findViewById(R.id.tv_search_status)
        val photo: ImageView = view.findViewById(R.id.iv_message_photo)
        private var thinkingTick: Runnable? = null
        private var thinkingPhase = 0
        private var thinkingBase: CharSequence = ""
        private var thinkingTrailing = false
        private var searchStatusTick: Runnable? = null
        private var searchStatusPhase = 2

        /**
         * Placeholder bubbles cycle ".", "..", "...". A real answer that is
         * still being searched or revised keeps its text and animates dots
         * after it until the turn is finished.
         */
        fun setThinking(placeholder: Boolean, trailing: Boolean, base: CharSequence) {
            thinkingBase = base
            if (!placeholder && !trailing) {
                thinkingTick?.let { tvMessage.removeCallbacks(it) }
                thinkingTick = null
                thinkingTrailing = false
                tvMessage.text = base
                return
            }
            val modeChanged = thinkingTick != null && thinkingTrailing != trailing
            thinkingTrailing = trailing
            if (thinkingTick != null && !modeChanged) {
                applyThinkingFrame()
                return
            }
            thinkingTick?.let { tvMessage.removeCallbacks(it) }
            val next = object : Runnable {
                override fun run() {
                    if (thinkingTick !== this) return
                    thinkingPhase = (thinkingPhase + 1) % 3
                    applyThinkingFrame()
                    tvMessage.postDelayed(this, 420L)
                }
            }
            thinkingTick = next
            thinkingPhase = 2
            applyThinkingFrame()
            tvMessage.postDelayed(next, 420L)
        }

        private fun applyThinkingFrame() {
            val dots = ".".repeat(thinkingPhase + 1)
            tvMessage.text = if (thinkingTrailing) TextUtils.concat(thinkingBase, dots) else dots
        }

        /**
         * After the first answer is visible, the model searches the library
         * for more information. Show animated dots followed by animated
         * search text under the original answer until new text arrives.
         */
        fun setSearchingMoreInfo(active: Boolean) {
            if (!active) {
                searchStatusTick?.let { tvSearchStatus.removeCallbacks(it) }
                searchStatusTick = null
                tvSearchStatus.visibility = View.GONE
                tvSearchStatus.alpha = 1f
                return
            }
            tvSearchStatus.visibility = View.VISIBLE
            if (searchStatusTick != null) return
            val phase = object : Runnable {
                override fun run() {
                    if (searchStatusTick !== this) return
                    searchStatusPhase = (searchStatusPhase + 1) % 3
                    applySearchStatusFrame()
                    tvSearchStatus.postDelayed(this, 420L)
                }
            }
            searchStatusTick = phase
            searchStatusPhase = 2
            applySearchStatusFrame()
            tvSearchStatus.postDelayed(phase, 420L)
        }

        private fun applySearchStatusFrame() {
            val dots = ".".repeat(searchStatusPhase + 1)
            val label = tvSearchStatus.context.getString(R.string.ai_searching_more_info)
            tvSearchStatus.text = "$label$dots"
            // Pulse the text between full and dimmed once per dot phase.
            tvSearchStatus.alpha = when (searchStatusPhase) {
                0 -> 0.55f
                1 -> 0.78f
                else -> 1f
            }
        }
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

        holder.tvMessage.movementMethod =
            if (msg.sourceLinks.isEmpty()) null else LinkMovementMethod.getInstance()
        val styled = styledText(
            displayText(msg, context),
            msg.sourceLinks,
            ContextCompat.getColor(context, R.color.field_green),
            { link -> openSourceLink(holder.itemView.context, link) },
            warningPrefixes(context),
        )
        val searchingMore = msg.sender == MessageSender.AI && msg.searchingMoreInfo
        holder.setThinking(
            placeholder = msg.sender == MessageSender.AI && msg.text == "..." && !searchingMore,
            trailing = msg.sender == MessageSender.AI && msg.stillWorking &&
                msg.text != "..." && !searchingMore,
            base = styled,
        )
        holder.setSearchingMoreInfo(searchingMore)
        holder.tvMessage.setTextColor(accentColor)
        holder.tvSender.setTextColor(accentColor)
        bindPhoto(holder, msg)

        if (msg.sender == MessageSender.USER) {
            holder.rootLayout.gravity = Gravity.END
            holder.tvSender.setText(R.string.sender_user)
            val userBg = ContextCompat.getColor(
                context,
                R.color.card_bg,
            )
            holder.cardBubble.setCardBackgroundColor(userBg)
            holder.cardPhoto.setCardBackgroundColor(userBg)
        } else {
            holder.rootLayout.gravity = Gravity.START
            holder.tvSender.setText(R.string.sender_ai)
            val aiBg = ContextCompat.getColor(
                context,
                R.color.bg_dark,
            )
            holder.cardBubble.setCardBackgroundColor(aiBg)
            holder.cardPhoto.setCardBackgroundColor(aiBg)
        }

        holder.cardBubble.strokeColor = cardStrokeColor
        holder.cardPhoto.strokeColor = cardStrokeColor
    }

    // Streaming updates only change the message text; bind just that instead of
    // rebinding sender/photo/colors on every token.
    override fun onBindViewHolder(holder: ViewHolder, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_TEXT)) {
            val message = messages[position]
            val context = holder.itemView.context
            holder.tvMessage.movementMethod =
                if (message.sourceLinks.isEmpty()) null else LinkMovementMethod.getInstance()
            val styled = styledText(
                displayText(message, context),
                message.sourceLinks,
                ContextCompat.getColor(context, R.color.field_green),
                { link -> openSourceLink(context, link) },
                warningPrefixes(context),
            )
            val searchingMore = message.sender == MessageSender.AI && message.searchingMoreInfo
            holder.setThinking(
                placeholder = message.sender == MessageSender.AI &&
                    message.text == "..." && !searchingMore,
                trailing = message.sender == MessageSender.AI && message.stillWorking &&
                    message.text != "..." && !searchingMore,
                base = styled,
            )
            holder.setSearchingMoreInfo(searchingMore)
            // Photo bubble may have been attached after the initial bind
            // (e.g. a picture found by retrieval for this answer).
            bindPhoto(holder, message)
            return
        }
        onBindViewHolder(holder, position)
    }

    override fun getItemCount(): Int = messages.size

    override fun onViewRecycled(holder: ViewHolder) {
        holder.setThinking(placeholder = false, trailing = false, base = "")
        holder.setSearchingMoreInfo(false)
        super.onViewRecycled(holder)
    }

    private fun warningPrefixes(context: Context): List<String> =
        WARNING_LINE_PREFIXES + context.getString(R.string.chat_gutenberg_caution)

    /**
     * Gutenberg EPUB citations keep a red caution on the last line of the
     * assistant reply. The stored message text is left unchanged.
     */
    private fun displayText(message: ChatMessage, context: Context): String {
        if (message.sender != MessageSender.AI) return message.text
        val references = ArrayList<String?>(message.sourceLinks.size * 2 + 2)
        for (link in message.sourceLinks) {
            references += link.target
            references += link.label
        }
        message.imageLink?.let { link ->
            references += link.target
            references += link.label
        }
        return GutenbergEpubCatalog.answerWithOldPublicationCaution(
            message.text,
            references,
            context.getString(R.string.chat_gutenberg_caution),
        )
    }

    /**
     * Makes each cited source label in the message a link to the passage it
     * references (ZIM article, library document, or Bible reference).
     */
    private fun openSourceLink(context: Context, link: SourceLink) {
        val redFilter = runCatching { SettingsManager(context).isRedFilterActive }.getOrDefault(false)
        runCatching {
            when (link.kind) {
                SourceLinkKind.ZIM_ARTICLE -> {
                    val parts = link.target.split("|", limit = 2)
                    if (parts.size == 2) {
                        context.startActivity(
                            ZimReaderActivity.createArticleIntent(context, parts[0], parts[1], redFilter),
                        )
                    }
                }
                SourceLinkKind.DOCUMENT -> {
                    val activity = context as? AppCompatActivity ?: return
                    val libraryDir = LibraryStorageManager(context).libraryDir
                    val file = LibraryFileAccess.resolve(libraryDir, link.target)
                    LibraryDocumentOpener.open(activity, libraryDir, file, redFilter, link.page)
                }
                SourceLinkKind.BIBLE -> {
                    val parts = link.target.split(":")
                    if (parts.size == 4) {
                        context.startActivity(
                            BibleActivity.createRefIntent(
                                context,
                                parts[0],
                                parts[1].toIntOrNull() ?: 43,
                                parts[2].toIntOrNull() ?: 3,
                                parts[3].toIntOrNull() ?: 1,
                                redFilter,
                            ),
                        )
                    }
                }
            }
        }
    }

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

    private fun bindPhoto(holder: ViewHolder, message: ChatMessage) {
        val photo = holder.photo
        val path = message.imagePath
        if (path.isNullOrBlank()) {
            holder.cardPhoto.visibility = View.GONE
            photo.setTag(null)
            photo.setImageDrawable(null)
            photo.setOnClickListener(null)
            return
        }
        // The photo lives in its own bubble above the text bubble.
        holder.cardPhoto.visibility = View.VISIBLE
        photo.visibility = View.VISIBLE
        photo.contentDescription = message.text
        photo.setOnClickListener {
            holder.itemView.context.startActivity(
                ImageViewerActivity.createIntent(holder.itemView.context, path),
            )
        }
        val cached = photoCache.get(path)
        if (cached != null) {
            photo.setTag(path)
            photo.setImageBitmap(cached)
            return
        }
        // Decode off the UI thread: doing this synchronously in bind() janked scrolling.
        photo.setTag(path)
        photo.setImageDrawable(null)
        photoExecutor.execute {
            val bitmap = PhotoBitmaps.decodeUpright(path, 720)
            if (bitmap != null) photoCache.put(path, bitmap)
            photo.post {
                if (photo.getTag() == path && bitmap != null) {
                    photo.setImageBitmap(bitmap)
                }
            }
        }
    }
}
