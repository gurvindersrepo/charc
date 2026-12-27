# CHARC Stabilization Test Plan

**Scope:** Stabilization, QA & Bug-Fixing Phase (no new features).  
**Baseline commit:** `0668f08` (`Fix Wi-Fi Direct private chat routing, scan button sync, and persistent peer mapping`)  
**Status Legend:** `PASS (unit)` · `PASS (device)` · `FAIL (see BUG-xxx)` · `PENDING DEVICE` · `NOT RUN`

---

## 1. Messaging

| ID | Test Case | Verification Type | Status | Notes |
|---|---|---|---|---|
| MSG-01 | Direct private text messaging (BT & Wi-Fi Direct) | Unit + Device | PENDING DEVICE | Code path reviewed in `HybridMessengerRepository` |
| MSG-02 | Group messaging (create, send, receive, rename, add/remove member) | Unit + Device | PENDING DEVICE | Existing `GroupMessagingUnitTest` covers protocol |
| MSG-03 | Sending and receiving while offline (queues in outbox) | Unit + Device | PENDING DEVICE | BUG-005 fixed; alias-aware outbox flush |
| MSG-04 | Delivery and acknowledgment states (`PENDING` → `SENDING` → `SENT` → `DELIVERED` / `FAILED`) | Unit + Device | PASS (unit) | BUG-001 fixed + regression tested; device check pending |
| MSG-05 | Duplicate message prevention across transports & retries | Unit | PASS (unit) | Covered by `ReliabilityUnitTest` + `MeshNetworkingUnitTest` |
| MSG-06 | Monotonic message ordering within a conversation | Unit | PASS (unit) | Covered by `ReliabilityUnitTest` |
| MSG-07 | Reply metadata persistence & display | Unit + Device | PENDING DEVICE | Passed in text, image, audio, group payloads |
| MSG-08 | Reaction toggle, ACK, stale-event protection (BT + Wi-Fi Direct) | Unit + Device | AUTOMATED TEST PASSED · DEVICE TEST PENDING | BUG-011 & BUG-015 fixed via `CompositeMeshSink` |
| MSG-09 | Retry failed text / image / audio message after connection loss | Unit + Device | PENDING DEVICE | BUG-003 fixed; `AUDIO` now retries via media pipeline |

## 2. Bluetooth RFCOMM

| ID | Test Case | Verification Type | Status | Notes |
|---|---|---|---|---|
| BT-01 | Device discovery & bonded list loading | Device | PENDING DEVICE | Requires real BT radios |
| BT-02 | Initial connection, handshake, & auto-listen reconnect | Device | PENDING DEVICE | Unverified handshake guard on non-mesh frames (BUG-010) |
| BT-03 | Multiple concurrent RFCOMM peers (up to 7) | Device | FAIL (BUG-004, BUG-006) | Media fallback may target wrong peer; state observer uses single peer |
| BT-04 | Background operation via `CharcoalConnectionService` | Device | PENDING DEVICE | Subject to OEM battery limits |
| BT-05 | Large message queues flushed on reconnect | Unit + Device | FAIL (BUG-005) | Flush key mismatch skips `node-...` queued items |
| BT-06 | Disconnecting and reconnecting during transfer | Device | PENDING DEVICE | `closeSession` aborts peer transfers & fails peer ACKs |

## 3. Wi-Fi Direct

| ID | Test Case | Verification Type | Status | Notes |
|---|---|---|---|---|
| WIFI-01 | Peer discovery, scan button sync, & timeout | Unit + Device | PENDING DEVICE | `Stage9FixesUnitTest` covers state |
| WIFI-02 | Private chat routing via Wi-Fi Direct | Unit + Device | FAIL (BUG-002) | BT observer evicts Wi-Fi peers from topology tracker |
| WIFI-03 | Group messaging over Wi-Fi Direct | Device | FAIL (BUG-002) | Depends on topology tracker keeping Wi-Fi peers |
| WIFI-04 | Persistent `nodeId` ↔ BT MAC mapping across disconnects | Unit + Device | PENDING DEVICE | Stored in `PreferencesRepository` |
| WIFI-05 | Disconnect & reconnect cleanup (sockets, streams, temp files) | Unit + Device | DEVICE TEST PENDING | BUG-009, BUG-012, BUG-017 fixed (zero `NetworkInfo` warnings) |
| WIFI-06 | BT / Wi-Fi Direct transport interaction & fallback | Unit + Device | FAIL (BUG-002, BUG-006) | BT disconnect marks Wi-Fi peers `OFFLINE` |

## 4. Mesh Relay

| ID | Test Case | Verification Type | Status | Notes |
|---|---|---|---|---|
| MESH-01 | A → B → C multi-hop text delivery | Unit + Device | PASS (unit) | `MeshNetworkingUnitTest` passing; device check pending |
| MESH-02 | Store-and-forward when intermediate peer is offline / retry budget | Unit + Device | AUTOMATED TEST PASSED · DEVICE TEST PENDING | BUG-008 & BUG-014 fixed + regression tested |
| MESH-03 | Duplicate suppression & loop/cycle prevention | Unit | PASS (unit) | `MeshNetworkingUnitTest` passing |
| MESH-04 | Broadcast `NODE_ANNOUNCE` not queued forever | Unit | PASS (unit) | BUG-007 fixed + regression tested |
| MESH-05 | End-to-end ACK propagation | Unit + Device | PASS (unit) | BUG-001 fixed + regression tested; device check pending |
| MESH-06 | Reconnection and delayed delivery | Unit + Device | PASS (unit) | `MeshNetworkingUnitTest` + `StabilizationRegressionTest` passing |

## 5. Media Transfer

| ID | Test Case | Verification Type | Status | Notes |
|---|---|---|---|---|
| MED-01 | Image sending and receiving (BT & Wi-Fi Direct; direct link only) | Device | DEVICE TEST PENDING | BUG-004, BUG-009, BUG-016 error text fixed; multi-hop media not supported |
| MED-02 | Audio sending and receiving (BT & Wi-Fi Direct; direct link only) | Device | DEVICE TEST PENDING | BUG-003, BUG-004, BUG-016 error text fixed; multi-hop media not supported |
| MED-03 | MIME type and file extension correctness (`.jpg` / `.m4a`) | Unit + Device | NOT RUN | `Stage9FixesUnitTest` covers extension helper |
| MED-04 | Media metadata and duration persistence | Unit + Device | PENDING DEVICE | `audioDurationMs` in Room v8 |
| MED-05 | SHA-256 hash verification on commit | Unit + Device | PENDING DEVICE | `ImageStorageHelper.verifyAndCommitTempFile` |
| MED-06 | Large file transfers (up to 10 MB image / 5 MB audio) | Device | PENDING DEVICE | Requires real devices |
| MED-07 | Interrupted transfer recovery & cancel handling | Device | FAIL (BUG-009) | Wi-Fi Direct missing `img_cancel` & stream cleanup |
| MED-08 | Media persistence after app restart | Device | PENDING DEVICE | Stored in `filesDir/images` and `filesDir/audio` |

## 6. Application Stability

| ID | Test Case | Verification Type | Status | Notes |
|---|---|---|---|---|
| STAB-01 | Notification suppression (own msgs, active chat, dupes) | Unit + Device | NOT RUN | `NotificationGate` in `Stage9FixesUnitTest` |
| STAB-02 | Notification deep link on cold start & warm start | Device | FAIL (BUG-013) | Races with `SplashScreen` on cold start |
| STAB-03 | Background messaging delivery & notifications | Device | PENDING DEVICE | Requires 2 physical devices with screen off |
| STAB-04 | App restart & Room database persistence (v1→v8 migrations) | Device | PENDING DEVICE | Non-destructive migrations defined |
| STAB-05 | Chat list consistency (pinning, deletion tombstones, unread) | Unit + Device | PENDING DEVICE | Tombstone logic reviewed |
| STAB-06 | UI scrolling and lag (smart auto-scroll) | Device | PENDING DEVICE | Requires manual check with long thread |
| STAB-07 | Empty states and error handling | Device | PENDING DEVICE | Check after fixes |
| STAB-08 | Crashes, freezes, and stuck delivery indicators | Device | PENDING DEVICE | Startup reconciles `PENDING`/`SENDING` → `FAILED` |
