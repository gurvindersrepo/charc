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
- **Status:** DEVICE TEST PENDING (FIXED IN CODE)
- **File:** `app/src/main/java/com/campus/charcoal/ui/navigation/CharcoalNavHost.kt`
- **Root cause:** `LaunchedEffect(deepLinkConversationId)` navigates immediately on cold start while the start destination is still `Routes.SPLASH`. `SplashScreen`'s `onFinished` timer then fires and navigates away.
- **Expected:** Defer deep-link navigation until after splash finishes, or route directly to `CONVERSATIONS` + `chat(id)`.
- **Verification:** Real-device cold-start notification tap test.

### BUG-014 — Intermediate mesh relay handoffs exhaust destination delivery retry budget
- **Affected feature:** Mesh Relay / Store-and-forward / Retry Budget
- **Severity:** High
- **Status:** AUTOMATED TEST PASSED · DEVICE TEST PENDING
- **File:** `app/src/main/java/com/campus/charcoal/data/mesh/MeshRelayEngine.kt`
- **Root cause:** `originateEnvelope()` incremented `forwardAttempts` even when queuing offline with zero peers, `forwardEnvelope()` initialized `forwardAttempts = 1` on intermediate handoffs, and `onPeerConnected()` incremented `forwardAttempts` for every intermediate relay handoff. Because `MeshRelayDao.getQueuedForForwarding(maxAttempts)` filters on `forwardAttempts < 5`, a message could hit the retry cap and become permanently stuck before the actual destination ever connected.
- **Fix:** Only increment `forwardAttempts` on direct destination handoffs or failed send attempts; track per-message intermediate relay handoffs in an in-memory bounded map (`MAX_RELAY_HANDOFFS_PER_MESSAGE = 16`) to prevent duplicate re-sends and unbounded fanout without consuming the destination retry budget. No Room schema change required.
- **Verification:** `StabilizationRegressionTest.bug014_repeatedRelayHandoffs_doNotExhaustDestinationDeliveryBudget`, `StabilizationRegressionTest.bug014_queuedMessagePersistsAcrossRestart_andDeliversOnReconnect`.

### BUG-015 — Reaction updates sent only over Bluetooth RFCOMM (not Wi-Fi Direct)
- **Affected feature:** Reactions / Wi-Fi Direct / Cross-transport routing
- **Severity:** High
- **Status:** AUTOMATED TEST PASSED · DEVICE TEST PENDING
- **Files:** `app/src/main/java/com/campus/charcoal/data/repository/HybridMessengerRepository.kt`
- **Root cause:** Both `toggleReaction()` and `flushPendingOutboxForPeer(EVENT_REACTION)` called `transport.sendReaction()` directly, which only uses Bluetooth RFCOMM's `primaryVerifiedSession()`. In addition, `markMeshMessageDelivered()` returned early when `messageDao.getById(messageId)` was `null`, so `END_TO_END_ACK` for outbox-only `REACTION` events (`rx-...`) never marked `outbox_events` as `ACKNOWLEDGED`.
- **Fix:** Added `dispatchReaction()` to route reactions through `MeshRelayEngine` + `CompositeMeshSink` (Wi-Fi Direct preferred, Bluetooth RFCOMM fallback, no duplicate send) whenever a stable `nodeId` is known, falling back to legacy `transport.sendReaction()` only for unmapped BT peers. Updated `markMeshMessageDelivered()` to also mark outbox-only events as `ACKNOWLEDGED`.
- **Verification:** `StabilizationRegressionTest.bug015_compositeReactionRouting_prefersWifiWithoutDuplicate_andFallsBackToBt`, `StabilizationRegressionTest.bug015_reactionDuplicateSuppression_andReconnectFlush`.

### BUG-016 — Multi-hop media relay not supported (documented limitation + error text fix)
- **Affected feature:** Image & Audio Messaging / Multi-hop Mesh
- **Severity:** Medium (Known Limitation)
- **Status:** FIXED IN CODE (accurate status/error) · BLOCKED (multi-hop binary relay deferred)
- **File:** `app/src/main/java/com/campus/charcoal/data/transport/BluetoothRfcommTransport.kt`
- **Root cause:** Binary image and audio transfers stream directly over RFCOMM/TCP chunks and are not carried inside `MeshEnvelope`. Attempting full multi-hop binary store-and-forward inside SQLite/Room would require major protocol and storage-quota architecture changes outside stabilization scope. Previously, private chats failing due to no direct link reported the misleading message `"Group member not directly connected"`.
- **Fix:** Kept existing honest `FAILED` status (never falsely marked `DELIVERED`) and updated the error message to `"Peer not directly connected (media requires direct link)"`. Group media already accurately reports `"Group members not directly connected (multi-hop media relay not yet supported)"`.
- **Verification:** Code inspection + `assembleDebug` + unit suite passed. Multi-hop binary media relay remains intentionally out of scope for stabilization.

### BUG-017 — Deprecated `NetworkInfo` / `EXTRA_NETWORK_INFO` in Wi-Fi Direct receiver
- **Affected feature:** Wi-Fi Direct Connectivity API Compatibility
- **Severity:** Medium
- **Status:** FIXED IN CODE · DEVICE TEST PENDING
- **File:** `app/src/main/java/com/campus/charcoal/data/transport/wifi/WifiDirectTransport.kt`
- **Root cause:** `WIFI_P2P_CONNECTION_CHANGED_ACTION` read deprecated `NetworkInfo` via `EXTRA_NETWORK_INFO` and checked `netInfo?.isConnected`.
- **Fix:** Removed `NetworkInfo` import and switched to `WifiP2pManager.EXTRA_WIFI_P2P_INFO` (`WifiP2pInfo.groupFormed`), falling back to `requestConnectionInfo()` if the extra is absent. Compiles cleanly against API 26–36 with zero Kotlin warnings.
- **Verification:** `assembleDebug` (zero Kotlin compiler warnings) + `WifiDirectUnitTest` (6/6 passed); physical device connect/disconnect/reconnect verification still pending.
