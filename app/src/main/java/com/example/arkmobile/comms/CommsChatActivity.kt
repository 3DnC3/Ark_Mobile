package com.example.arkmobile.comms


import com.example.arkmobile.TopToast
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.example.arkmobile.R
import com.example.arkmobile.ScreenDisplay
import com.example.arkmobile.SettingsManager
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.DateFormat
import java.util.Date

class CommsChatActivity : AppCompatActivity() {

    private var redFilterActive = false
    private var conversationId = ""
    private var channelIndex = -1
    private var peerNode = 0
    private val messages = mutableListOf<MeshMessage>()
    private lateinit var adapter: MessageAdapter
    // Serializes reloads launched from onResume, the UI state flow and send,
    // so an older DB read cannot overwrite a newer list.
    private val reloadMutex = Mutex()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_comms_chat)
        redFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID).orEmpty()
        channelIndex = intent.getIntExtra(EXTRA_CHANNEL_INDEX, -1)
        peerNode = intent.getIntExtra(EXTRA_PEER_NODE, 0)
        findViewById<TextView>(R.id.tv_chat_title).text = intent.getStringExtra(EXTRA_TITLE).orEmpty()
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        adapter = MessageAdapter(messages)
        val list = findViewById<RecyclerView>(R.id.rv_messages)
        list.layoutManager = LinearLayoutManager(this)
        list.adapter = adapter
        findViewById<View>(R.id.btn_send).setOnClickListener { send() }
        applyWindow()
        lifecycleScope.launch {
            MeshRadio.ui.collect { reload() }
        }
    }

    override fun onResume() {
        super.onResume()
        applyWindow()
        reload()
    }

    private fun reload() {
        lifecycleScope.launch {
            reloadMutex.withLock {
                val state = MeshRadio.ui.value
                val names = state.nodes.associateBy { it.nodeNum }
                val loaded = MeshRadio.messages(conversationId)
                messages.clear()
                messages.addAll(
                    loaded.map {
                        it.withCurrentNames(names, state.selfLongName, state.selfShortName)
                    },
                )
                adapter.submitList(messages)
                if (messages.isNotEmpty()) {
                    findViewById<RecyclerView>(R.id.rv_messages).scrollToPosition(messages.lastIndex)
                }
                findViewById<View>(R.id.btn_send).isEnabled = state.canSend
            }
        }
    }

    private fun send() {
        val input = findViewById<EditText>(R.id.et_message)
        val text = input.text.toString()
        if (text.isBlank()) return
        lifecycleScope.launch {
            val error = MeshRadio.send(
                channelIndex = channelIndex.takeIf { it >= 0 },
                peerNode = peerNode.takeIf { it != 0 },
                text = text,
            )
            if (error == null) {
                input.setText("")
            } else {
                TopToast.makeText(this@CommsChatActivity, error, Toast.LENGTH_LONG).show()
            }
            reload()
        }
    }

    private fun applyWindow() {
        val root = findViewById<View>(R.id.root_comms_chat)
        androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(androidx.core.view.WindowInsetsCompat.Type.systemBars())
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        ScreenDisplay.apply(
            window,
            SettingsManager(this),
            redFilterActive,
            ContextCompat.getColor(this, R.color.bg_dark),
        )
    }

    private class MessageAdapter(
        items: List<MeshMessage>,
    ) : RecyclerView.Adapter<MessageAdapter.Holder>() {
        private val current = items.toMutableList()
        private val clock: DateFormat = DateFormat.getTimeInstance(DateFormat.SHORT)

        fun submitList(newItems: List<MeshMessage>) {
            val snapshot = newItems.toList()
            val diff = DiffUtil.calculateDiff(
                object : DiffUtil.Callback() {
                    override fun getOldListSize() = current.size
                    override fun getNewListSize() = snapshot.size
                    override fun areItemsTheSame(oldPos: Int, newPos: Int) =
                        current[oldPos].localId == snapshot[newPos].localId
                    override fun areContentsTheSame(oldPos: Int, newPos: Int) =
                        current[oldPos] == snapshot[newPos]
                },
            )
            current.clear()
            current.addAll(snapshot)
            diff.dispatchUpdatesTo(this)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_comms_message, parent, false)
            return Holder(view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val message = current[position]
            holder.sender.text = MeshThreads.senderLabel(message.senderLongName, message.senderShortName)
            holder.body.text = message.body
            val time = clock.format(Date(message.sentAt))
            holder.meta.text = if (message.outgoing) "$time · ${message.status}" else time
            val params = holder.bubble.layoutParams as FrameLayout.LayoutParams
            params.gravity = if (message.outgoing) Gravity.END else Gravity.START
            holder.bubble.layoutParams = params
        }

        override fun getItemCount(): Int = current.size

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val bubble: View = view.findViewById(R.id.message_bubble)
            val sender: TextView = view.findViewById(R.id.tv_sender)
            val body: TextView = view.findViewById(R.id.tv_body)
            val meta: TextView = view.findViewById(R.id.tv_meta)
        }
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"
        private const val EXTRA_CONVERSATION_ID = "extra_conversation_id"
        private const val EXTRA_TITLE = "extra_title"
        private const val EXTRA_CHANNEL_INDEX = "extra_channel_index"
        private const val EXTRA_PEER_NODE = "extra_peer_node"

        fun createIntent(
            context: Context,
            redFilterActive: Boolean,
            conversationId: String,
            title: String,
            channelIndex: Int,
            peerNode: Int,
        ): Intent {
            return Intent(context, CommsChatActivity::class.java)
                .putExtra(EXTRA_RED_FILTER_ACTIVE, redFilterActive)
                .putExtra(EXTRA_CONVERSATION_ID, conversationId)
                .putExtra(EXTRA_TITLE, title)
                .putExtra(EXTRA_CHANNEL_INDEX, channelIndex)
                .putExtra(EXTRA_PEER_NODE, peerNode)
        }
    }
}
