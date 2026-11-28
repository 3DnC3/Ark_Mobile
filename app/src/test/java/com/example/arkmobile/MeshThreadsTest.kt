package com.example.arkmobile

import com.example.arkmobile.comms.MeshChannel
import com.example.arkmobile.comms.MeshMessage
import com.example.arkmobile.comms.MeshNodeName
import com.example.arkmobile.comms.MeshThreads
import com.example.arkmobile.comms.buildConversations
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MeshThreadsTest {

    @Test
    fun channelBroadcastUsesTheChannelId() {
        assertEquals(
            "channel:0",
            MeshThreads.conversationId(from = 5, to = MeshThreads.BROADCAST, channel = 0, self = 9),
        )
    }

    @Test
    fun directMessageUsesTheOtherNode() {
        assertEquals("dm:4", MeshThreads.conversationId(from = 4, to = 9, channel = 0, self = 9))
        assertEquals("dm:4", MeshThreads.conversationId(from = 9, to = 4, channel = 0, self = 9))
    }

    @Test
    fun namesKeepTheShortNameWithTheLongName() {
        assertEquals("River (RV)", MeshThreads.senderLabel("River", "RV"))
        assertEquals("River", MeshThreads.senderLabel("River", " "))
    }

    @Test
    fun nameLimitsMatchTheRadio() {
        assertNull(MeshThreads.validateNames("River Camp", "RV"))
        assertTrue(MeshThreads.validateNames("", "RV")!!.contains("long name"))
        assertTrue(MeshThreads.validateNames("River", "RIVER")!!.contains("Short name"))
        assertTrue(MeshThreads.validateNames("x".repeat(25), "RV")!!.contains("24"))
    }

    @Test
    fun connectedRadioShowsPrimaryEvenBeforeTheFirstMessage() {
        val rows = buildConversations(
            channels = emptyList(),
            latest = emptyMap(),
            nodes = emptyMap(),
            connected = true,
        )
        assertEquals("channel:0", rows.single().id)
        assertEquals("Primary", rows.single().title)
    }

    @Test
    fun directPreviewUsesTheHeardLongName() {
        val message = sample(conversationId = "dm:4", from = 4, to = 9, body = "on the ridge")
        val rows = buildConversations(
            channels = listOf(MeshChannel(0, "Primary")),
            latest = mapOf(message.conversationId to message),
            nodes = mapOf(4 to MeshNodeName(4, "Ada", "AD")),
            connected = true,
        )
        val direct = rows.first { it.id == "dm:4" }
        assertEquals("Ada", direct.title)
        assertEquals("Direct · AD", direct.subtitle)
        assertEquals("on the ridge", direct.preview)
    }

    private fun sample(conversationId: String, from: Int, to: Int, body: String): MeshMessage {
        return MeshMessage(
            localId = 1,
            packetId = 7,
            conversationId = conversationId,
            fromNode = from,
            toNode = to,
            senderLongName = "stored",
            senderShortName = "ST",
            body = body,
            sentAt = 50,
            outgoing = false,
            status = "received",
        )
    }
}
