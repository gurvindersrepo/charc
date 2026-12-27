package com.campus.charcoal

import com.campus.charcoal.data.notifications.NotificationGate
import com.campus.charcoal.data.repository.PreferencesRepository
import com.campus.charcoal.data.transport.wifi.WifiFrameCodec
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream

class Stage9FixesUnitTest {

    @Test
    fun notificationGate_suppressesSelfActiveDuplicatesAndBlankIds() {
        val gate = NotificationGate()

        assertTrue(gate.shouldNotify("m-1", isFromMe = false, isActiveConversation = false))
        // Duplicate relayed via another transport/device must not notify again
        assertFalse(gate.shouldNotify("m-1", isFromMe = false, isActiveConversation = false))
        assertTrue(gate.hasNotified("m-1"))

        // Own messages must never trigger notifications
        assertFalse(gate.shouldNotify("m-own", isFromMe = true, isActiveConversation = false))

        // Currently open conversation must not trigger notifications
        assertFalse(gate.shouldNotify("m-open", isFromMe = false, isActiveConversation = true))

        // Blank message IDs rejected
        assertFalse(gate.shouldNotify("", isFromMe = false, isActiveConversation = false))
        assertFalse(gate.shouldNotify("   ", isFromMe = false, isActiveConversation = false))
    }

    @Test
    fun compactChatListPreference_togglesWithoutResettingOtherSettings() {
        val prefs = PreferencesRepository(context = null)
        val initial = prefs.settings.value
        assertFalse(initial.compactConversations)

        prefs.updateSettings { it.copy(compactConversations = true) }
        assertTrue(prefs.settings.value.compactConversations)
        assertEquals(initial.darkTheme, prefs.settings.value.darkTheme)
        assertEquals(initial.relayMessagesEnabled, prefs.settings.value.relayMessagesEnabled)

        prefs.updateSettings { it.copy(compactConversations = false) }
        assertFalse(prefs.settings.value.compactConversations)
    }

    @Test
    fun wifiFrameCodec_transfersLargeChunkedAudioPayloadIntact() {
        val totalSize = 256 * 1024 // 256 KB (~64s of 32kbps AAC audio)
        val chunkSize = 16 * 1024
        val original = ByteArray(totalSize) { idx -> ((idx * 31) % 251).toByte() }

        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        var offset = 0
        while (offset < original.size) {
            val len = minOf(chunkSize, original.size - offset)
            val slice = original.copyOfRange(offset, offset + len)
            WifiFrameCodec.writeFrame(out, WifiFrameCodec.FRAME_IMG_CHUNK, slice)
            offset += len
        }

        val input = DataInputStream(ByteArrayInputStream(baos.toByteArray()))
        val reconstructed = ByteArrayOutputStream(totalSize)
        while (true) {
            val frame = WifiFrameCodec.readFrame(input) ?: break
            assertEquals(WifiFrameCodec.FRAME_IMG_CHUNK, frame.frameType)
            reconstructed.write(frame.payload)
        }

        assertArrayEquals(original, reconstructed.toByteArray())
    }

    @Test
    fun peerMapping_persistsBidirectionalNodeIdAndMacAndIgnoresInvalidAddresses() {
        val prefs = PreferencesRepository(context = null)
        prefs.recordPeerMapping("node-abc123", "aa:bb:cc:dd:ee:ff")

        assertEquals("AA:BB:CC:DD:EE:FF", prefs.getBtAddressForNode("node-abc123"))
        assertEquals("node-abc123", prefs.getNodeIdForBtAddress("AA:BB:CC:DD:EE:FF"))
        assertEquals("node-abc123", prefs.getNodeIdForBtAddress("aa:bb:cc:dd:ee:ff"))

        // Synthetic wifi: or node- handles must never pollute the BT MAC mapping
        prefs.recordPeerMapping("node-xyz", "wifi:node-xyz")
        assertEquals(null, prefs.getBtAddressForNode("node-xyz"))
    }
}
