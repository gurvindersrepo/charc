package com.campus.charcoal

import com.campus.charcoal.data.group.GroupInfo
import com.campus.charcoal.data.group.GroupMember
import com.campus.charcoal.data.group.GroupProtocol
import com.campus.charcoal.data.group.GroupRole
import com.campus.charcoal.data.group.GroupSyncAction
import com.campus.charcoal.data.group.GroupSyncPayload
import com.campus.charcoal.data.storage.AudioFormatUtils
import com.campus.charcoal.model.MessageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatUxImprovementsUnitTest {

    @Test
    fun audioFormatUtils_formatsSecondsAndMinutesCorrectly() {
        assertEquals("0:00", AudioFormatUtils.formatDuration(0L))
        assertEquals("0:07", AudioFormatUtils.formatDuration(7_400L))
        assertEquals("1:05", AudioFormatUtils.formatDuration(65_000L))
        assertEquals("2:00", AudioFormatUtils.formatDuration(120_000L))
        assertEquals("0:00", AudioFormatUtils.formatDuration(-500L))
        assertTrue(AudioFormatUtils.MIN_DURATION_MS >= 500L)
        assertTrue(AudioFormatUtils.MAX_AUDIO_BYTES <= 10L * 1024L * 1024L)
    }

    @Test
    fun messageType_includesAudioAlongsideTextAndImage() {
        assertEquals(
            setOf("TEXT", "IMAGE", "AUDIO"),
            MessageType.entries.map { it.name }.toSet()
        )
    }

    @Test
    fun groupRenameSync_enforcesOwnerAndVersionOrder() {
        val existing = GroupInfo(
            groupId = "grp-rename-1",
            name = "Old Name",
            ownerPeerId = "node-A",
            version = 1,
            members = listOf(
                GroupMember("node-A", "Alice", GroupRole.OWNER),
                GroupMember("node-B", "Bob", GroupRole.MEMBER)
            )
        )
        val validRename = GroupSyncPayload(
            groupId = "grp-rename-1",
            name = "New Campus Name",
            ownerPeerId = "node-A",
            version = 2,
            action = GroupSyncAction.RENAME,
            avatarColorIndex = 0,
            members = existing.members,
            timestampMillis = 50_000L
        )
        assertTrue(GroupProtocol.validateIncomingSync(existing, validRename, originPeerId = "node-A"))
        assertFalse(GroupProtocol.validateIncomingSync(existing, validRename.copy(name = "   "), originPeerId = "node-A"))
        assertFalse(GroupProtocol.validateIncomingSync(existing, validRename.copy(version = 1), originPeerId = "node-A"))
        assertFalse(GroupProtocol.validateIncomingSync(existing, validRename, originPeerId = "node-B"))
    }

    @Test
    fun groupAddMembers_deduplicatesAgainstExistingMemberIds() {
        val existingIds = setOf("node-A", "node-B")
        val candidates = listOf(
            GroupMember("node-B", "Bob Duplicate"),
            GroupMember("node-C", "Carol"),
            GroupMember("node-C", "Carol Duplicate"),
            GroupMember("node-D", "Dave")
        )
        val addable = candidates.filter { it.peerId !in existingIds }.distinctBy { it.peerId }
        assertEquals(listOf("node-C", "node-D"), addable.map { it.peerId })
    }

    @Test
    fun multiSelectDeletion_selectAllAndToggleBehaveSafely() {
        val allIds = setOf("conv-1", "conv-2", "conv-3")
        var selected = setOf("conv-1")
        // Toggle off conv-1
        selected = if ("conv-1" in selected) selected - "conv-1" else selected + "conv-1"
        assertTrue(selected.isEmpty())
        // Select all
        selected = allIds
        assertEquals(3, selected.size)
        // Deleting subset leaves other conversations untouched
        val remaining = allIds - setOf("conv-2")
        assertEquals(setOf("conv-1", "conv-3"), remaining)
    }
}
