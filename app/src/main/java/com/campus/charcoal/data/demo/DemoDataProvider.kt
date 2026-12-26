package com.campus.charcoal.data.demo

import com.campus.charcoal.model.ConnectionState
import com.campus.charcoal.model.Contact
import com.campus.charcoal.model.Conversation
import com.campus.charcoal.model.Message
import com.campus.charcoal.model.MessageStatus

object DemoDataProvider {

    private const val MIN = 60_000L
    private const val HOUR = 60 * MIN
    private const val DAY = 24 * HOUR

    val contacts: List<Contact> = listOf(
        Contact(
            id = "c-ananya",
            displayName = "Ananya Verma",
            handle = "@ananya.v",
            department = "Computer Science · 3rd yr",
            locationHint = "Central Library, 2F",
            connectionState = ConnectionState.DIRECT,
            lastSeenLabel = "Nearby · sample",
            avatarColorIndex = 0,
            hopCount = 1
        ),
        Contact(
            id = "c-rohan",
            displayName = "Rohan Kulkarni",
            handle = "@rohan.k",
            department = "Electrical Eng · 4th yr",
            locationHint = "Lab Block B",
            connectionState = ConnectionState.RELAYED,
            lastSeenLabel = "2 hops · sample",
            avatarColorIndex = 1,
            hopCount = 2
        ),
        Contact(
            id = "c-meera",
            displayName = "Meera Nair",
            handle = "@meera.n",
            department = "Architecture · 2nd yr",
            locationHint = "Design Studio 3",
            connectionState = ConnectionState.DIRECT,
            lastSeenLabel = "Nearby · sample",
            avatarColorIndex = 2,
            hopCount = 1
        ),
        Contact(
            id = "c-kabir",
            displayName = "Kabir Sharma",
            handle = "@kabir.s",
            department = "Mechanical Eng · 3rd yr",
            locationHint = "Hostel H4",
            connectionState = ConnectionState.OFFLINE,
            lastSeenLabel = "Last seen 2h ago",
            avatarColorIndex = 3,
            hopCount = 0
        ),
        Contact(
            id = "c-priya",
            displayName = "Priya Deshmukh",
            handle = "@priya.d",
            department = "Data Science · 2nd yr",
            locationHint = "Lecture Hall 204",
            connectionState = ConnectionState.SEARCHING,
            lastSeenLabel = "Last seen 18m ago",
            avatarColorIndex = 4,
            hopCount = 0
        ),
        Contact(
            id = "c-dev",
            displayName = "Dev Patel",
            handle = "@dev.p",
            department = "Robotics Club Lead",
            locationHint = "Maker Space",
            connectionState = ConnectionState.OFFLINE,
            lastSeenLabel = "Last seen yesterday",
            avatarColorIndex = 5,
            hopCount = 0
        ),
        Contact(
            id = "c-sana",
            displayName = "Sana Siddiqui",
            handle = "@sana.s",
            department = "Civil Eng · 1st yr",
            locationHint = "Cafeteria Annex",
            connectionState = ConnectionState.DIRECT,
            lastSeenLabel = "Nearby · sample",
            avatarColorIndex = 6,
            hopCount = 1
        )
    )

    fun initialMessages(nowMillis: Long = System.currentTimeMillis()): Map<String, List<Message>> {
        return mapOf(
            "conv-ananya" to listOf(
                Message(
                    id = "m-101",
                    conversationId = "conv-ananya",
                    senderId = "c-ananya",
                    text = "Hey, are you still on the second floor reading room?",
                    timestampMillis = nowMillis - DAY - 2 * HOUR,
                    timeLabel = "4:12 PM",
                    dateGroupLabel = "Yesterday",
                    isFromMe = false,
                    status = MessageStatus.READ
                ),
                Message(
                    id = "m-102",
                    conversationId = "conv-ananya",
                    senderId = "local-self",
                    text = "Yeah, near the corner window. Wi-Fi went down again so this local thread is super handy.",
                    timestampMillis = nowMillis - DAY - 115 * MIN,
                    timeLabel = "4:17 PM",
                    dateGroupLabel = "Yesterday",
                    isFromMe = true,
                    status = MessageStatus.READ
                ),
                Message(
                    id = "m-103",
                    conversationId = "conv-ananya",
                    senderId = "c-ananya",
                    text = "I finished cleaning up the OS scheduling notes and exported a concise summary sheet for tonight's revision session. Want me to pass it along when we meet after the lab?",
                    timestampMillis = nowMillis - 16 * MIN,
                    timeLabel = "12:25 AM",
                    dateGroupLabel = "Today",
                    isFromMe = false,
                    status = MessageStatus.READ
                ),
                Message(
                    id = "m-104",
                    conversationId = "conv-ananya",
                    senderId = "c-ananya",
                    text = "I'll be near the quiet booths for another hour.",
                    timestampMillis = nowMillis - 14 * MIN,
                    timeLabel = "12:27 AM",
                    dateGroupLabel = "Today",
                    isFromMe = false,
                    status = MessageStatus.READ
                )
            ),
            "conv-rohan" to listOf(
                Message(
                    id = "m-201",
                    conversationId = "conv-rohan",
                    senderId = "local-self",
                    text = "Did the power supply bench in Lab B get repaired?",
                    timestampMillis = nowMillis - 3 * HOUR,
                    timeLabel = "9:40 PM",
                    dateGroupLabel = "Today",
                    isFromMe = true,
                    status = MessageStatus.READ
                ),
                Message(
                    id = "m-202",
                    conversationId = "conv-rohan",
                    senderId = "c-rohan",
                    text = "Yes, benches 2 and 4 are working fine now. Grab the multimeter from locker C if you're heading over.",
                    timestampMillis = nowMillis - 52 * MIN,
                    timeLabel = "11:49 PM",
                    dateGroupLabel = "Today",
                    isFromMe = false,
                    status = MessageStatus.DELIVERED
                )
            ),
            "conv-meera" to listOf(
                Message(
                    id = "m-301",
                    conversationId = "conv-meera",
                    senderId = "c-meera",
                    text = "Bringing the scale model to Studio 3 at 8:30 sharp.",
                    timestampMillis = nowMillis - 5 * HOUR,
                    timeLabel = "7:40 PM",
                    dateGroupLabel = "Today",
                    isFromMe = false,
                    status = MessageStatus.READ
                ),
                Message(
                    id = "m-302",
                    conversationId = "conv-meera",
                    senderId = "local-self",
                    text = "Sounds good. I'll reserve the wide desk by the north window.",
                    timestampMillis = nowMillis - 4 * HOUR - 50 * MIN,
                    timeLabel = "7:50 PM",
                    dateGroupLabel = "Today",
                    isFromMe = true,
                    status = MessageStatus.DELIVERED
                )
            ),
            "conv-kabir" to listOf(
                Message(
                    id = "m-401",
                    conversationId = "conv-kabir",
                    senderId = "c-kabir",
                    text = "Mess timing moved 30 mins earlier tonight because of the maintenance check.",
                    timestampMillis = nowMillis - DAY - 4 * HOUR,
                    timeLabel = "2:05 PM",
                    dateGroupLabel = "Yesterday",
                    isFromMe = false,
                    status = MessageStatus.READ
                ),
                Message(
                    id = "m-402",
                    conversationId = "conv-kabir",
                    senderId = "c-kabir",
                    text = "Save me a spot if you reach first!",
                    timestampMillis = nowMillis - DAY - 3 * HOUR - 58 * MIN,
                    timeLabel = "2:07 PM",
                    dateGroupLabel = "Yesterday",
                    isFromMe = false,
                    status = MessageStatus.READ
                ),
                Message(
                    id = "m-403",
                    conversationId = "conv-kabir",
                    senderId = "c-kabir",
                    text = "Actually heading out right now from H4.",
                    timestampMillis = nowMillis - 2 * HOUR - 20 * MIN,
                    timeLabel = "10:21 PM",
                    dateGroupLabel = "Today",
                    isFromMe = false,
                    status = MessageStatus.READ
                )
            ),
            "conv-priya" to listOf(
                Message(
                    id = "m-501",
                    conversationId = "conv-priya",
                    senderId = "local-self",
                    text = "Sent over the dataset schema notes for our Friday demo.",
                    timestampMillis = nowMillis - 2 * DAY,
                    timeLabel = "11:15 AM",
                    dateGroupLabel = "2 days ago",
                    isFromMe = true,
                    status = MessageStatus.SENT
                )
            ),
            // Empty chat conversation for testing empty chat state cleanly
            "conv-sana" to emptyList()
        )
    }

    fun initialConversations(
        messagesMap: Map<String, List<Message>>,
        nowMillis: Long = System.currentTimeMillis()
    ): List<Conversation> {
        fun build(
            id: String,
            contactId: String,
            unread: Int,
            pinned: Boolean = false
        ): Conversation {
            val contact = contacts.first { it.id == contactId }
            val msgs = messagesMap[id].orEmpty()
            val last = msgs.lastOrNull()
            return Conversation(
                id = id,
                contact = contact,
                lastMessagePreview = last?.text ?: "No messages yet",
                lastMessageTimestamp = last?.timestampMillis ?: (nowMillis - 7 * DAY),
                lastMessageTimeLabel = last?.timeLabel ?: "",
                unreadCount = unread,
                isLastMessageFromMe = last?.isFromMe ?: false,
                lastMessageStatus = last?.status ?: MessageStatus.SENT,
                isPinned = pinned
            )
        }

        return listOf(
            build("conv-ananya", "c-ananya", unread = 2, pinned = true),
            build("conv-rohan", "c-rohan", unread = 1),
            build("conv-meera", "c-meera", unread = 0),
            build("conv-kabir", "c-kabir", unread = 3),
            build("conv-priya", "c-priya", unread = 0)
        )
    }
}
