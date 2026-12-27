# CHARC Bug Log (Stabilization Phase)

**Baseline commit:** `0668f08`  
**Severity levels:** `Critical` · `High` · `Medium` · `Low`  
**Status:** `OPEN` · `IN PROGRESS` · `FIXED (unit-verified)` · `FIXED (device-pending)` · `VERIFIED (device)`

---

## Confirmed Bugs

### BUG-001 — False E2E ACK and silent message loss when local persistence fails
- **Affected feature:** Mesh Relay / Delivery & ACK state
- **Severity:** Critical
- **Status:** FIXED (unit-verified: `StabilizationRegressionTest.bug001_failedLocalPersist_doesNotMarkSeenOrSendFalseAck_andRetrySucceeds`)
- **File:** `app/src/main/java/com/campus/charcoal/data/mesh/MeshRelayEngine.kt`
- **Root cause:** `handleIncomingEnvelope()` calls `markSeen(envelope.messageId)` **before** calling `onDeliverLocal(envelope)`. If `onDeliverLocal` returns `IncomingPersistResult.FAILED`, retries from the sender are treated as `"Duplicate suppressed"` and `handleIncomingEnvelope()` immediately sends an `END_TO_END_ACK` for a message that was never persisted.
- **Expected:** Only mark a locally-destined envelope as seen after `PERSISTED` or `DUPLICATE_EXISTS`, and never send an E2E ACK for an unpersisted message.
- **Verification:** Unit test (reproducible with failing `onDeliverLocal` callback).

### BUG-002 — Bluetooth state updates evict active Wi-Fi Direct peers from topology tracker
- **Affected feature:** Wi-Fi Direct / Mesh Topology / Group messaging
- **Severity:** Critical
- **Status:** FIXED (device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/CharcoalApplication.kt`
- **Root cause:** The `offlineTransport.observeConnectionState()` collector iterates over all `peerTopologyTracker.snapshot().connectedPeers` and calls `onDirectPeerDisconnected(peer.nodeId)` whenever `peer.address !in connectedAddresses`. Wi-Fi Direct peers have `address = "wifi:<nodeId>"`, which is never in Bluetooth's `connectedAddresses`, so any BT status update evicts live Wi-Fi Direct peers.
- **Expected:** The Bluetooth observer should only disconnect peers that are tracked via Bluetooth (not `"wifi:..."` peers).
- **Verification:** Source-code inspection + real-device dual-transport check.

### BUG-003 — Retrying a failed voice message sends literal text `"Voice message"` instead of audio file
- **Affected feature:** Audio Messaging / Retry
- **Severity:** High
- **Status:** FIXED (build-verified; device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/data/repository/HybridMessengerRepository.kt`
- **Root cause:** `retryMessage()` checks only `existing.messageType == MessageType.IMAGE.name`. When `existing.messageType == MessageType.AUDIO.name`, it falls through to `transmitPersistedMessage()`.
- **Expected:** Both `IMAGE` and `AUDIO` should call `transmitPersistedImage()`.
- **Verification:** Unit test.

### BUG-004 — Multi-peer media fallback can send private image/audio to the wrong Bluetooth peer
- **Affected feature:** Media Transfer / Multi-peer Bluetooth
- **Severity:** High
- **Status:** FIXED (device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/CharcoalApplication.kt`
- **Root cause:** `attachMediaSender` checks `wifiDirectTransport.isConnectedToNode(peerIdOrAddr)` and `offlineTransport.getVerifiedAddressForNode(peerIdOrAddr)`. If the chat is keyed by a BT MAC address instead of `nodeId`, `getVerifiedAddressForNode` returns `null`, falling back to `offlineTransport.sendImage(media)` which sends to an arbitrary `primaryVerifiedSession()`.
- **Expected:** Call `offlineTransport.sendMediaToPeer(peerIdOrAddr, ...)` directly (which resolves both `nodeId` and BT MAC address) and never fall back to an arbitrary peer session.
- **Verification:** Source-code inspection + real-device multi-peer test.

### BUG-005 — Offline outbox flush misses queued messages after `nodeId` ↔ BT MAC canonicalization
- **Affected feature:** Offline Outbox / Store-and-forward / Reconnect
- **Severity:** High
- **Status:** FIXED (build-verified; device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/data/repository/HybridMessengerRepository.kt`, `CharcoalApplication.kt`
- **Root cause:** `flushPendingOutboxForPeer(connected.address)` queries `outbox_events` strictly by the raw BT MAC address. Conversations created with canonical `node-...` keys store `peerId = "node-..."`, so queued TEXT/IMAGE/AUDIO/REACTION events are never flushed when reconnecting over Bluetooth. Wi-Fi Direct `onPeerVerified` also never invokes `flushPendingOutboxForPeer(nodeId)`.
- **Expected:** Flush outbox entries matching any known alias (`nodeId` and BT MAC address) when a peer connects over either Bluetooth or Wi-Fi Direct.
- **Verification:** Unit test + real-device reconnect test.

### BUG-006 — Bluetooth disconnect marks active Wi-Fi Direct and relayed contacts as OFFLINE
- **Affected feature:** Connection State / Multi-peer BT + Wi-Fi Direct
- **Severity:** High
- **Status:** FIXED (device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/data/repository/HybridMessengerRepository.kt`
- **Root cause:** The `transport.observeConnectionState()` collector calls `contactDao.markAllConnectionState(OFFLINE)` on any BT disconnect regardless of active Wi-Fi Direct links or relayed peers, and only inspects `status.connectedPeer` instead of `status.connectedPeers`.
- **Expected:** Handle all `status.connectedPeers` on connect, and avoid marking actively connected Wi-Fi Direct peers as `OFFLINE` on Bluetooth disconnect.
- **Verification:** Source-code inspection + real-device check.

### BUG-007 — `NODE_ANNOUNCE` broadcasts are persisted as `QUEUED` forever in `mesh_relay_events`
- **Affected feature:** Mesh Relay / Topology Discovery / Room DB
- **Severity:** High
- **Status:** FIXED (unit-verified: `StabilizationRegressionTest.bug007_nodeAnnounceBroadcast_isNotPersistedAsQueuedRelayRecord`)
- **File:** `app/src/main/java/com/campus/charcoal/data/mesh/MeshRelayEngine.kt`
- **Root cause:** `forwardEnvelope()` sets `status = QUEUED` whenever `destinationPeerId !in forwardedTo`. For `NODE_ANNOUNCE` (`destinationPeerId == "*"`), this is always true, so every topology gossip frame stays queued in Room, inflating `pendingRelayCount` and replaying stale announcements on every reconnect.
- **Expected:** Forward `NODE_ANNOUNCE` to current neighbors within TTL without persisting it as a store-and-forward `QUEUED` chat record.
- **Verification:** Unit test.

### BUG-008 — `onPeerConnected()` prematurely marks queued relay messages as `FORWARDED`
- **Affected feature:** Mesh Relay / Store-and-forward
- **Severity:** High
- **Status:** FIXED (unit-verified: `StabilizationRegressionTest.bug008_onPeerConnected_keepsMessageQueuedUntilSentToActualDestination`)
- **File:** `app/src/main/java/com/campus/charcoal/data/mesh/MeshRelayEngine.kt`
- **Root cause:** Unlike `forwardEnvelope()` (which keeps a message `QUEUED` when sent only to an intermediate relay), `onPeerConnected()` marks a queued message `FORWARDED` even when `connectedPeerNodeId != envelope.destinationPeerId`. If that relay cannot reach the destination, the origin will not deliver it when the destination connects directly later.
- **Expected:** Only transition `QUEUED` → `FORWARDED` when sent directly to `envelope.destinationPeerId`; otherwise increment `forwardAttempts` and keep `QUEUED` until `maxForwardAttempts` or destination ACK.
- **Verification:** Unit test.

### BUG-009 — Wi-Fi Direct media transfer lifecycle gaps (handshake guard, stream leaks, cancel, unchecked ACK)
- **Affected feature:** Wi-Fi Direct Media Transfer
- **Severity:** High
- **Status:** FIXED (device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/data/transport/wifi/WifiDirectTransport.kt`
- **Root cause:**
  1. `JSON_TYPE_IMG_START` and `JSON_TYPE_IMG_COMPLETE` do not check `session.handshakeCompleted`.
  2. Duplicate `transferId` overwrites `incomingTransfers` without closing the previous `FileOutputStream`.
  3. `closeSession()` does not abort/close active `incomingTransfers` for the disconnected session.
  4. `sendMediaToPeer()` ignores the boolean return value of `sendJson(..., JSON_TYPE_IMG_COMPLETE)`.
  5. `JSON_TYPE_IMG_CANCEL` is not handled.
- **Expected:** Guard media frames behind `handshakeCompleted`, cleanly abort/close replaced or disconnected transfers, handle `img_cancel`, and fail fast if sending `img_complete` fails.
- **Verification:** Source-code inspection + real-device interrupted transfer test.

### BUG-010 — Bluetooth RFCOMM non-mesh frames lack `handshakeCompleted` guard
- **Affected feature:** Bluetooth RFCOMM Security / Handshake Integrity
- **Severity:** Medium
- **Status:** FIXED (build-verified; device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/data/transport/BluetoothRfcommTransport.kt`
- **Root cause:** `JSON_TYPE_MESSAGE`, `JSON_TYPE_REACTION`, `JSON_TYPE_AVATAR_META`, `JSON_TYPE_AVATAR_REQUEST`, `JSON_TYPE_IMG_START`, `JSON_TYPE_IMG_COMPLETE`, and `JSON_TYPE_IMG_CANCEL` are processed before verifying `session.handshakeCompleted`.
- **Expected:** Ignore application frames until `hello` / `hello_ack` handshake completes.
- **Verification:** Source-code inspection.

### BUG-011 — `persistIncomingReaction()` ignores canonical peer key mapping
- **Affected feature:** Reactions / Cross-transport peer identity
- **Severity:** Medium
- **Status:** FIXED (build-verified; device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/data/repository/HybridMessengerRepository.kt`
- **Root cause:** Uses `liveConversationIdFor(reaction.senderId)` directly instead of `resolveCanonicalPeerKey(reaction.senderId)`.
- **Expected:** Resolve canonical peer key before checking `deletedConversationDao` so reactions match the right chat tombstone.
- **Verification:** Unit test.

### BUG-012 — Wi-Fi Direct `connectedPeer` status does not refresh on partial client disconnect
- **Affected feature:** Wi-Fi Direct UI Status
- **Severity:** Medium
- **Status:** FIXED (device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/data/transport/wifi/WifiDirectTransport.kt`
- **Root cause:** `closeSession()` only clears `connectedPeer` / `connectedNodeId` when `sessionsByNodeId.isEmpty()`. If two clients connect to a Group Owner and the first disconnects, `connectedPeer` still displays the disconnected client.
- **Expected:** Update `connectedPeer` / `connectedNodeId` to one of the remaining verified sessions when another disconnects.
- **Verification:** Source-code inspection + real-device multi-client test.

### BUG-013 — Cold-start notification deep link races with `SplashScreen` navigation
- **Affected feature:** Notification Deep Links
- **Severity:** Medium
- **Status:** FIXED (device-pending)
- **File:** `app/src/main/java/com/campus/charcoal/ui/navigation/CharcoalNavHost.kt`
- **Root cause:** `LaunchedEffect(deepLinkConversationId)` navigates immediately on cold start while the start destination is still `Routes.SPLASH`. `SplashScreen`'s `onFinished` timer then fires and navigates away.
- **Expected:** Defer deep-link navigation until after splash finishes, or route directly to `CONVERSATIONS` + `chat(id)`.
- **Verification:** Real-device cold-start notification tap test.
