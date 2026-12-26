package com.example.arkmobile.comms


import com.example.arkmobile.TopToast
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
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

class CommsActivity : AppCompatActivity() {

    private var redFilterActive = false
    private val radios = mutableListOf<FoundRadio>()
    private val conversations = mutableListOf<ConversationRow>()
    private lateinit var radioAdapter: RadioAdapter
    private lateinit var conversationAdapter: ConversationAdapter

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ ->
        if (MeshPermissions.bluetoothGranted(this)) {
            MeshConnectionService.start(this)
        } else {
            TopToast.makeText(this, R.string.comms_permission_required, Toast.LENGTH_LONG).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_comms)
        redFilterActive = intent.getBooleanExtra(EXTRA_RED_FILTER_ACTIVE, false)
        MeshRadio.prepare(this)
        findViewById<View>(R.id.btn_back).setOnClickListener { finish() }
        findViewById<View>(R.id.btn_node_name).setOnClickListener {
            startActivity(CommsNodeActivity.createIntent(this, redFilterActive))
        }
        findViewById<View>(R.id.btn_disconnect).setOnClickListener { MeshRadio.disconnect() }
        findViewById<View>(R.id.btn_new_direct).setOnClickListener { pickDirect() }

        radioAdapter = RadioAdapter(radios) { MeshRadio.connectAddress(it.address) }
        conversationAdapter = ConversationAdapter(conversations) { row ->
            startActivity(
                CommsChatActivity.createIntent(
                    this,
                    redFilterActive,
                    row.id,
                    row.title,
                    row.channelIndex ?: -1,
                    row.peerNode ?: 0,
                ),
            )
        }
        findViewById<RecyclerView>(R.id.rv_radios).apply {
            layoutManager = LinearLayoutManager(this@CommsActivity)
            adapter = radioAdapter
        }
        findViewById<RecyclerView>(R.id.rv_conversations).apply {
            layoutManager = LinearLayoutManager(this@CommsActivity)
            adapter = conversationAdapter
        }
        applyWindow()
        lifecycleScope.launch {
            MeshRadio.ui.collect { render(it) }
        }
        ensureRadio()
    }

    override fun onResume() {
        super.onResume()
        applyWindow()
        ensureRadio()
    }

    private fun ensureRadio() {
        val missing = MeshPermissions.missing(this)
        val bluetoothMissing = missing.any { it != "android.permission.POST_NOTIFICATIONS" }
        if (bluetoothMissing) {
            if (missing.isNotEmpty()) permissionLauncher.launch(missing)
        } else {
            MeshConnectionService.start(this)
        }
    }

    private fun render(state: MeshUiState) {
        findViewById<TextView>(R.id.tv_link_status).text = state.detail
        val color = when (state.phase) {
            MeshPhase.CONNECTED -> R.color.field_green
            MeshPhase.FAILED -> R.color.red_accent
            else -> R.color.amber_accent
        }
        findViewById<TextView>(R.id.tv_link_status).setTextColor(ContextCompat.getColor(this, color))
        findViewById<View>(R.id.btn_disconnect).visibility = when (state.phase) {
            MeshPhase.CONNECTING, MeshPhase.CONFIGURING, MeshPhase.CONNECTED, MeshPhase.RECONNECTING -> View.VISIBLE
            else -> View.GONE
        }
        radios.clear()
        radios.addAll(state.radios)
        radioAdapter.submitList(radios)
        findViewById<View>(R.id.tv_radios_label).visibility = if (radios.isEmpty()) View.GONE else View.VISIBLE
        findViewById<View>(R.id.rv_radios).visibility = if (radios.isEmpty()) View.GONE else View.VISIBLE
        conversations.clear()
        conversations.addAll(state.conversations)
        conversationAdapter.submitList(conversations)
        findViewById<View>(R.id.tv_empty_comms).visibility =
            if (conversations.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun pickDirect() {
        val state = MeshRadio.ui.value
        val people = state.nodes.filter { ((it.nodeNum != 0) && (it.nodeNum != state.selfNode)) }
        if (people.isEmpty()) {
            TopToast.makeText(this, R.string.comms_no_nodes, Toast.LENGTH_LONG).show()
            return
        }
        val labels = people.map { MeshThreads.senderLabel(it.longName, it.shortName) }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(R.string.comms_new_direct)
            .setItems(labels) { _, which ->
                val person = people[which]
                startActivity(
                    CommsChatActivity.createIntent(
                        this,
                        redFilterActive,
                        "dm:${person.nodeNum}",
                        person.longName,
                        -1,
                        person.nodeNum,
                    ),
                )
            }
            .show()
    }

    private fun applyWindow() {
        val root = findViewById<View>(R.id.root_comms)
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

    private class RadioAdapter(
        items: List<FoundRadio>,
        private val onClick: (FoundRadio) -> Unit,
    ) : RecyclerView.Adapter<RadioAdapter.Holder>() {
        private val current = items.toMutableList()

        fun submitList(newItems: List<FoundRadio>) {
            val snapshot = newItems.toList()
            val diff = DiffUtil.calculateDiff(
                object : DiffUtil.Callback() {
                    override fun getOldListSize() = current.size
                    override fun getNewListSize() = snapshot.size
                    override fun areItemsTheSame(oldPos: Int, newPos: Int) =
                        current[oldPos].address == snapshot[newPos].address
                    override fun areContentsTheSame(oldPos: Int, newPos: Int) =
                        current[oldPos] == snapshot[newPos]
                },
            )
            current.clear()
            current.addAll(snapshot)
            diff.dispatchUpdatesTo(this)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_comms_radio, parent, false)
            return Holder(view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val radio = current[position]
            holder.name.text = radio.name
            holder.detail.text = holder.itemView.context.getString(R.string.comms_radio_rssi, radio.rssi)
            holder.itemView.setOnClickListener { onClick(radio) }
        }

        override fun getItemCount(): Int = current.size

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val name: TextView = view.findViewById(R.id.tv_radio_name)
            val detail: TextView = view.findViewById(R.id.tv_radio_detail)
        }
    }

    private class ConversationAdapter(
        items: List<ConversationRow>,
        private val onClick: (ConversationRow) -> Unit,
    ) : RecyclerView.Adapter<ConversationAdapter.Holder>() {
        private val current = items.toMutableList()

        fun submitList(newItems: List<ConversationRow>) {
            val snapshot = newItems.toList()
            val diff = DiffUtil.calculateDiff(
                object : DiffUtil.Callback() {
                    override fun getOldListSize() = current.size
                    override fun getNewListSize() = snapshot.size
                    override fun areItemsTheSame(oldPos: Int, newPos: Int) =
                        current[oldPos].id == snapshot[newPos].id
                    override fun areContentsTheSame(oldPos: Int, newPos: Int) =
                        current[oldPos] == snapshot[newPos]
                },
            )
            current.clear()
            current.addAll(snapshot)
            diff.dispatchUpdatesTo(this)
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val view = LayoutInflater.from(parent.context).inflate(R.layout.item_comms_conversation, parent, false)
            return Holder(view)
        }

        override fun onBindViewHolder(holder: Holder, position: Int) {
            val row = current[position]
            holder.title.text = row.title
            holder.subtitle.text = row.subtitle
            holder.preview.text = row.preview
            holder.itemView.setOnClickListener { onClick(row) }
        }

        override fun getItemCount(): Int = current.size

        class Holder(view: View) : RecyclerView.ViewHolder(view) {
            val title: TextView = view.findViewById(R.id.tv_conversation_title)
            val subtitle: TextView = view.findViewById(R.id.tv_conversation_subtitle)
            val preview: TextView = view.findViewById(R.id.tv_conversation_preview)
        }
    }

    companion object {
        private const val EXTRA_RED_FILTER_ACTIVE = "extra_red_filter_active"

        fun createIntent(context: Context, redFilterActive: Boolean): Intent {
            return Intent(context, CommsActivity::class.java)
                .putExtra(EXTRA_RED_FILTER_ACTIVE, redFilterActive)
        }
    }
}
