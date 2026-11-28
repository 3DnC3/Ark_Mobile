package com.example.arkmobile.comms

/**
 * Pure conversation rules for mesh text. The radio layer and the unit tests share these.
 * [BROADCAST] is Meshtastic's all-ones node number, which is -1 as a signed 32-bit value.
 */
object MeshThreads {
    const val BROADCAST: Int = -1
    const val MAX_TEXT_BYTES: Int = 233
    const val MAX_LONG_NAME: Int = 24
    const val MAX_SHORT_NAME: Int = 4

    fun isBroadcast(node: Int): Boolean = node == BROADCAST

    fun conversationId(from: Int, to: Int, channel: Int, self: Int): String {
        if (isBroadcast(to)) return "channel:$channel"
        val other = if (from == self) to else from
        return "dm:$other"
    }

    fun textTooLong(text: String): Boolean = text.encodeToByteArray().size > MAX_TEXT_BYTES

    fun validateNames(longName: String, shortName: String): String? {
        val long = longName.trim()
        val short = shortName.trim()
        if (long.isEmpty()) return "Enter a long name."
        if (long.length > MAX_LONG_NAME) return "Long name must be $MAX_LONG_NAME characters or fewer."
        if (short.isEmpty()) return "Enter a short name."
        if (short.length > MAX_SHORT_NAME) return "Short name must be $MAX_SHORT_NAME characters or fewer."
        return null
    }

    fun senderLabel(longName: String, shortName: String): String {
        val short = shortName.trim()
        val long = longName.trim().ifBlank { "Unknown" }
        return if (short.isEmpty()) long else "$long ($short)"
    }

    fun fallbackName(node: Int): String = "!%08x".format(node.toLong() and 0xFFFFFFFFL)
}

data class MeshNodeName(
    val nodeNum: Int,
    val longName: String,
    val shortName: String,
)

data class MeshChannel(
    val index: Int,
    val name: String,
)

data class MeshMessage(
    val localId: Long,
    val packetId: Int,
    val conversationId: String,
    val fromNode: Int,
    val toNode: Int,
    val senderLongName: String,
    val senderShortName: String,
    val body: String,
    val sentAt: Long,
    val outgoing: Boolean,
    val status: String,
)

data class ConversationRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val preview: String,
    val timeMillis: Long,
    val channelIndex: Int?,
    val peerNode: Int?,
)

data class FoundRadio(
    val address: String,
    val name: String,
    val rssi: Int,
)

enum class MeshPhase {
    IDLE,
    SCANNING,
    CONNECTING,
    CONFIGURING,
    CONNECTED,
    RECONNECTING,
    DISCONNECTED,
    FAILED,
}

data class MeshUiState(
    val phase: MeshPhase = MeshPhase.IDLE,
    val detail: String = "Mesh radio is idle.",
    val radios: List<FoundRadio> = emptyList(),
    val conversations: List<ConversationRow> = emptyList(),
    val nodes: List<MeshNodeName> = emptyList(),
    val selfLongName: String = "",
    val selfShortName: String = "",
    val selfNode: Int = 0,
    val canSend: Boolean = false,
)

fun buildConversations(
    channels: List<MeshChannel>,
    latest: Map<String, MeshMessage>,
    nodes: Map<Int, MeshNodeName>,
    connected: Boolean,
): List<ConversationRow> {
    val knownChannels = if (connected && channels.none { it.index == 0 }) {
        listOf(MeshChannel(0, "Primary")) + channels
    } else {
        channels
    }
    val rows = linkedMapOf<String, ConversationRow>()
    for (channel in knownChannels) {
        val id = "channel:${channel.index}"
        val last = latest[id]
        rows[id] = ConversationRow(
            id = id,
            title = channel.name,
            subtitle = "Channel",
            preview = last?.body ?: "No messages yet",
            timeMillis = last?.sentAt ?: 0L,
            channelIndex = channel.index,
            peerNode = null,
        )
    }
    for ((id, message) in latest) {
        if (id.startsWith("channel:")) {
            if (rows.containsKey(id)) continue
            val index = id.removePrefix("channel:").toIntOrNull() ?: continue
            rows[id] = ConversationRow(
                id = id,
                title = knownChannels.firstOrNull { it.index == index }?.name ?: "Channel $index",
                subtitle = "Channel",
                preview = message.body,
                timeMillis = message.sentAt,
                channelIndex = index,
                peerNode = null,
            )
        } else if (id.startsWith("dm:")) {
            val peer = id.removePrefix("dm:").toIntOrNull() ?: continue
            val name = nodes[peer]
            rows[id] = ConversationRow(
                id = id,
                title = name?.longName ?: MeshThreads.fallbackName(peer),
                subtitle = name?.shortName?.takeIf { it.isNotBlank() }?.let { "Direct · $it" } ?: "Direct",
                preview = message.body,
                timeMillis = message.sentAt,
                channelIndex = null,
                peerNode = peer,
            )
        }
    }
    return rows.values.sortedByDescending { it.timeMillis }
}

fun MeshMessage.withCurrentNames(
    nodes: Map<Int, MeshNodeName>,
    selfLongName: String,
    selfShortName: String,
): MeshMessage {
    if (outgoing) {
        return copy(
            senderLongName = selfLongName.ifBlank { senderLongName.ifBlank { "You" } },
            senderShortName = selfShortName.ifBlank { senderShortName },
        )
    }
    val known = nodes[fromNode] ?: return this
    return copy(senderLongName = known.longName, senderShortName = known.shortName)
}
