package com.example.arkmobile.comms

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import androidx.core.content.edit
import com.juul.kable.Advertisement
import com.juul.kable.Peripheral
import com.juul.kable.Scanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.meshtastic.proto.Channel
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.NodeInfo
import org.meshtastic.sdk.AdminResult
import org.meshtastic.sdk.ChannelIndex
import org.meshtastic.sdk.ConnectionState
import org.meshtastic.sdk.NodeChange
import org.meshtastic.sdk.NodeId
import org.meshtastic.sdk.RadioClient
import org.meshtastic.sdk.SendOutcome
import org.meshtastic.sdk.asText
import org.meshtastic.sdk.storage.sqldelight.AndroidContextHolder
import org.meshtastic.sdk.storage.sqldelight.SqlDelightStorageProvider
import org.meshtastic.sdk.transport.ble.BleConstants
import org.meshtastic.sdk.transport.ble.BleTransport

/**
 * One Meshtastic session for the process.
 *
 * SDK 0.2.0 connects a Kable peripheral. The 0.3 scanner is not in that release, so the scan
 * uses the same Kable stack the BLE transport is built on and then hands the radio to [BleTransport].
 */
// StaticFieldLeak: the only Context held (app, set in prepare()) is the applicationContext.
@SuppressLint("StaticFieldLeak")
object MeshRadio {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val gate = Any()
    private val ads = LinkedHashMap<String, Advertisement>()
    private val nodeNames = LinkedHashMap<Int, MeshNodeName>()

    private val uiState = MutableStateFlow(MeshUiState())
    val ui: StateFlow<MeshUiState> = uiState.asStateFlow()

    private var app: Context? = null
    private var store: MeshMessageStore? = null
    private var notifier: ((String) -> Unit)? = null
    private var prefsName = "ark_comms_prefs"
    private var scanJob: Job? = null
    private var sessionJob: Job? = null
    private var activeClient: RadioClient? = null
    private var generation = 0
    private var opening = false
    private var userPaused = false
    private var serviceBound = false
    private var phase = MeshPhase.IDLE
    private var detail = "Mesh radio is idle."
    private var channels = emptyList<MeshChannel>()
    private var selfNode = 0
    private var selfLong = ""
    private var selfShort = ""
    private var connectedAddress = ""
    private var connectedName = ""

    fun prepare(context: Context) {
        val application = context.applicationContext
        app = application
        if (store == null) store = MeshMessageStore(application)
        publish()
    }

    fun bind(context: Context, onStatus: (String) -> Unit) {
        prepare(context)
        notifier = onStatus
        serviceBound = true
        val token = ++generation
        if ((scanJob?.isActive != true) && (sessionJob?.isActive != true)) {
            startScan(token)
        }
        publish()
    }

    fun unbind() {
        serviceBound = false
        val token = ++generation
        scope.launch { stopWork(token) }
    }

    fun connectAddress(address: String) {
        synchronized(gate) {
            if (opening) return
            opening = true
            userPaused = false
        }
        scope.launch {
            try {
                openAddress(address)
            } finally {
                opening = false
            }
        }
    }

    fun disconnect() {
        userPaused = true
        val token = ++generation
        scope.launch {
            stopSession()
            if ((generation == token) && serviceBound) startScan(token)
        }
    }

    suspend fun messages(conversationId: String): List<MeshMessage> =
        withContext(Dispatchers.IO) { store?.messages(conversationId).orEmpty() }

    /**
     * Sends a text and records it locally. Returns an error message, or null
     * on success. SQLite reads/writes and the prune DELETE run on IO, not on
     * the caller (UI) thread.
     */
    suspend fun send(channelIndex: Int?, peerNode: Int?, text: String): String? {
        val body = text.trim()
        if (body.isEmpty()) return null
        if (MeshThreads.textTooLong(body)) return "That message is longer than 233 bytes."
        val client = activeClient ?: return "The radio is not connected."
        if (phase != MeshPhase.CONNECTED) return "Wait until the radio is connected."
        val channel = (channelIndex ?: 0).coerceIn(0, 7)
        val destination = if (channelIndex != null) NodeId.BROADCAST.raw else {
            peerNode ?: return "Choose a person to message."
        }
        return withContext(Dispatchers.IO) {
            try {
                val handle = client.sendText(body, NodeId(destination), ChannelIndex(channel), 0)
                val conversationId = MeshThreads.conversationId(selfNode, destination, channel, selfNode)
                val names = nodeNames[selfNode]
                store?.insert(
                    MeshMessage(
                        localId = 0,
                        packetId = handle.id.raw,
                        conversationId = conversationId,
                        fromNode = selfNode,
                        toNode = destination,
                        senderLongName = selfLong.ifBlank { names?.longName ?: "You" },
                        senderShortName = selfShort.ifBlank { names?.shortName.orEmpty() },
                        body = body,
                        sentAt = System.currentTimeMillis(),
                        outgoing = true,
                        status = "sending",
                    ),
                )
                publish()
                scope.launch {
                    val status = when (handle.await()) {
                        SendOutcome.Success -> "sent"
                        is SendOutcome.Failure -> "failed"
                    }
                    val saved = store?.messages(conversationId)?.lastOrNull { it.packetId == handle.id.raw }
                    saved?.let { store?.updateStatus(it.localId, status) }
                    publish()
                }
                null
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e.message ?: "The message was not sent."
            }
        }
    }

    suspend fun setOwnNames(longName: String, shortName: String): String? {
        MeshThreads.validateNames(longName, shortName)?.let { return it }
        val client = activeClient ?: return "Connect a radio before changing its name."
        val existing = client.ownNode.value?.user
            ?: return "The radio has not reported its user record yet."
        val updated = existing.newBuilder().apply {
            long_name = longName.trim()
            short_name = shortName.trim()
        }.build()
        return when (client.admin.setOwner(updated)) {
            is AdminResult.Success -> {
                selfLong = longName.trim()
                selfShort = shortName.trim()
                publish()
                null
            }
            AdminResult.Timeout -> "The radio did not answer. Try again."
            AdminResult.RateLimited -> "The radio asked to wait. Try again in a moment."
            AdminResult.Unauthorized -> "The radio refused the name change."
            AdminResult.SessionKeyExpired -> "The radio session expired. Reconnect and try again."
            AdminResult.NodeUnreachable -> "The radio could not be reached."
            is AdminResult.Failed -> "The radio rejected the name."
        }
    }

    private suspend fun stopWork(token: Int) {
        if (generation != token) return
        stopSession()
        if (generation != token) return
        setPhase(MeshPhase.DISCONNECTED, "Disconnected")
    }

    private suspend fun stopSession() {
        scanJob?.cancel()
        scanJob = null
        val job = sessionJob
        sessionJob = null
        job?.cancel()
        job?.join()
        val client = activeClient
        activeClient = null
        runCatching { client?.disconnect() }
    }

    private fun startScan(token: Int) {
        if (!serviceBound || generation != token) return
        scanJob?.cancel()
        setPhase(MeshPhase.SCANNING, scanningDetail())
        scanJob = scope.launch {
            try {
                val scanner = Scanner {
                    filters {
                        match { services = listOf(BleConstants.MESH_SERVICE_UUID) }
                    }
                }
                scanner.advertisements.collect { advertisement ->
                    rememberRadio(advertisement)
                    considerAutoConnect()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                setPhase(MeshPhase.FAILED, e.message ?: "Bluetooth scan failed")
            }
        }
    }

    private fun rememberRadio(advertisement: Advertisement) {
        val address = advertisement.identifier
        ads[address] = advertisement
        publish()
    }

    private fun considerAutoConnect() {
        if (!serviceBound || userPaused) return
        val saved = prefs().getString(KEY_ADDRESS, null)
        val target = when {
            saved != null && ads.containsKey(saved) -> saved
            saved == null && ads.size == 1 -> ads.keys.first()
            else -> null
        } ?: return
        connectAddress(target)
    }

    private suspend fun openAddress(address: String) {
        val advertisement = ads[address]
        if (advertisement == null) {
            setPhase(MeshPhase.SCANNING, "That radio left range. Scanning again.")
            return
        }
        val name = advertisement.name?.takeIf { it.isNotBlank() } ?: "Meshtastic"
        connectedAddress = address
        connectedName = name
        prefs().edit { putString(KEY_ADDRESS, address); putString(KEY_NAME, name) }
        scanJob?.cancel()
        scanJob = null
        val previous = sessionJob
        sessionJob = null
        previous?.cancel()
        previous?.join()
        runCatching { activeClient?.disconnect() }
        activeClient = null
        setPhase(MeshPhase.CONNECTING, "Connecting to $name. Accept the pairing prompt if Android asks.")
        val context = app ?: return
        AndroidContextHolder.context = context.applicationContext
        val peripheral = Peripheral(advertisement) {}
        val transport = BleTransport(peripheral, address)
        val client = RadioClient.Builder()
            .transport(transport)
            .storage(SqlDelightStorageProvider(baseDir = context.filesDir.resolve("mesh-sdk").absolutePath))
            .build()
        activeClient = client
        val token = generation
        sessionJob = scope.launch {
            try {
                supervise(client)
            } finally {
                if (activeClient === client) {
                    runCatching { client.disconnect() }
                    activeClient = null
                }
                runCatching { peripheral.close() }
            }
            if (serviceBound && !userPaused && generation == token) startScan(token)
        }
    }

    private suspend fun supervise(client: RadioClient) = coroutineScope {
        launch { client.connection.collect { onConnection(it) } }
        launch { client.packets.collect { ingest(it) } }
        launch { client.nodes.collect { onNodes(it) } }
        launch { client.channels.collect { onChannels(it) } }
        launch { client.ownNode.collect { onOwn(it) } }
        try {
            client.connect()
            awaitCancellation()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            setPhase(MeshPhase.FAILED, e.message ?: "Connection failed")
        }
    }

    private fun onConnection(state: ConnectionState) {
        when (state) {
            ConnectionState.Connected -> {
                prefs().edit { putString(KEY_ADDRESS, connectedAddress) }
                setPhase(MeshPhase.CONNECTED, "Connected to $connectedName")
            }
            is ConnectionState.Connecting -> {
                setPhase(
                    MeshPhase.CONNECTING,
                    "Connecting to $connectedName. Accept the pairing prompt if Android asks.",
                )
            }
            is ConnectionState.Configuring -> setPhase(MeshPhase.CONFIGURING, "Reading the radio configuration")
            is ConnectionState.Reconnecting -> setPhase(MeshPhase.RECONNECTING, "Reconnecting to $connectedName")
            ConnectionState.Disconnected -> {
                if (phase == MeshPhase.CONNECTED || phase == MeshPhase.RECONNECTING) {
                    setPhase(MeshPhase.DISCONNECTED, "Disconnected from $connectedName")
                }
            }
        }
    }

    private fun onNodes(change: NodeChange) {
        when (change) {
            is NodeChange.Snapshot -> {
                nodeNames.clear()
                change.nodes.values.forEach { rememberNode(it) }
            }
            is NodeChange.Added -> rememberNode(change.node)
            is NodeChange.Updated -> rememberNode(change.node)
            is NodeChange.Removed -> nodeNames.remove(change.nodeId.raw)
            is NodeChange.CameOnline -> Unit
            is NodeChange.WentOffline -> Unit
        }
        publish()
    }

    private fun onChannels(list: List<Channel>?) {
        channels = list.orEmpty().mapNotNull { channel ->
            if (channel.role == Channel.Role.DISABLED) return@mapNotNull null
            val index = channel.index
            if (index !in 0..7) return@mapNotNull null
            val name = channel.settings?.name?.takeIf { it.isNotBlank() }
                ?: if (index == 0) "Primary" else "Channel $index"
            MeshChannel(index, name)
        }
        publish()
    }

    private fun onOwn(info: NodeInfo?) {
        if (info == null) return
        selfNode = info.num
        selfLong = info.user?.long_name.orEmpty()
        selfShort = info.user?.short_name.orEmpty()
        rememberNode(info)
        publish()
    }

    private fun rememberNode(info: NodeInfo) {
        val user = info.user
        nodeNames[info.num] = MeshNodeName(
            nodeNum = info.num,
            longName = user?.long_name?.takeIf { it.isNotBlank() } ?: MeshThreads.fallbackName(info.num),
            shortName = user?.short_name.orEmpty(),
        )
    }

    private fun ingest(packet: MeshPacket) {
        val text = packet.asText()?.takeIf { it.isNotBlank() } ?: return
        val from = packet.from
        val to = packet.to
        if (store?.hasPacket(packet.id, from) == true) return
        val channel = packet.channel.coerceIn(0, 7)
        val known = nodeNames[from]
        store?.insert(
            MeshMessage(
                localId = 0,
                packetId = packet.id,
                conversationId = MeshThreads.conversationId(from, to, channel, selfNode),
                fromNode = from,
                toNode = to,
                senderLongName = known?.longName ?: MeshThreads.fallbackName(from),
                senderShortName = known?.shortName.orEmpty(),
                body = text,
                sentAt = packet.rx_time?.takeIf { it > 0 }?.let { it.toLong() * 1000L }
                    ?: System.currentTimeMillis(),
                outgoing = from == selfNode && selfNode != 0,
                status = "received",
            ),
        )
        publish()
    }

    private fun publish() {
        val showRadios = phase != MeshPhase.CONNECTED && phase != MeshPhase.CONFIGURING
        val radios = if (showRadios) {
            ads.asSequence().map { (address, advertisement) ->
                FoundRadio(
                    address = address,
                    name = advertisement.name?.takeIf { it.isNotBlank() } ?: "Meshtastic",
                    rssi = advertisement.rssi,
                )
            }.sortedByDescending { it.rssi }.toList()
        } else {
            emptyList()
        }
        val names = nodeNames.toMap()
        uiState.value = MeshUiState(
            phase = phase,
            detail = detail,
            radios = radios,
            conversations = buildConversations(
                channels = channels,
                latest = store?.latestPerConversation().orEmpty(),
                nodes = names,
                connected = phase == MeshPhase.CONNECTED || phase == MeshPhase.CONFIGURING,
            ),
            nodes = names.values.sortedBy { it.longName.lowercase() },
            selfLongName = selfLong,
            selfShortName = selfShort,
            selfNode = selfNode,
            canSend = phase == MeshPhase.CONNECTED,
        )
    }

    private fun setPhase(next: MeshPhase, text: String) {
        phase = next
        detail = text
        notifier?.invoke(text)
        publish()
    }

    private fun scanningDetail(): String {
        val saved = prefs().getString(KEY_NAME, null)
        val base = if (saved.isNullOrBlank()) {
            "Scanning for a Meshtastic radio"
        } else {
            "Scanning for $saved"
        }
        return if (Build.VERSION.SDK_INT < 31) "$base. Location must be on for this Android version." else base
    }

    private fun prefs() = requireNotNull(app).getSharedPreferences(prefsName, Context.MODE_PRIVATE)
}

private const val KEY_ADDRESS = "radio_address"
private const val KEY_NAME = "radio_name"
