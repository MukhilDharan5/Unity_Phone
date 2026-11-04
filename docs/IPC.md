# Unity Phone Binder protocol v1

## Binding and trust

The service component is `org.unityconnect.phone/org.unityconnect.phone.integration.PhoneIpcService`. Bind with an explicit component and declare `org.unityconnect.phone.permission.CONTROL_PHONE` in the companion manifest. This is a `signature|knownSigner` permission on Android 12+, allowing the existing public companion signing certificates. Every transaction and event delivery also verifies the caller UID's complete package list and the current certificate for each package. Unrecognized/shared UID packages and unexpected/additional signers fail closed.

Approved package/certificate pairs are defined in `CompanionTrust` and the manifest's known-certificate resource. The historical original, Preview and Preview Next companion digests are included. Unity Phone 1.0.1 additionally permits the original package signed with the user-approved retained `cea4fb…bb7b57` development key. The historical original pair remains trusted. This is an explicit additional package/certificate pair, not an Android signing lineage or an in-place-upgrade claim. Rotation/release signing must update both inventories intentionally; accepting a package name alone or arbitrary fingerprints entered by a remote computer is not supported.

The user must enable **Unity Phone → Settings → Allow companion access**. It defaults off. Disabling it blocks further requests, sends a metadata-free `INTEGRATION_DISABLED` event to previously trusted listeners and unregisters them. Contacts and history also require the Phone app's relevant runtime provider permissions. Call commands require the current default Phone role. Remote emergency controls and remote service/post-dial codes are rejected.

The provided `ipc` Android library contains `IUnityPhone`, `IPhoneEvents` and `UnityPhoneClient`. The client pins the Phone app's server certificate and never makes synchronous IPC on the UI thread. The applied companion adapter pins the delivered debug Phone APK certificate `a9e9a00dd9af56b78121ca5a83a03c3c0ea826b62d720253b52ed4c0eb191a02`. This is a public certificate fingerprint, not a signing secret. A differently signed Phone release requires intentionally updating/rebuilding that adapter. No signing key was copied into the project.

## Wire contract

The AIDL uses JSON strings and a one-way event callback. No framework call, account, endpoint, cursor, parcelable or Contact object crosses the interface. Binder methods are:

```text
String request(String requestJson)
void registerListener(IPhoneEvents listener)
void unregisterListener(IPhoneEvents listener)
IPhoneEvents.onEvent(String eventJson)  // one-way
```

Request:

```json
{"version":1,"id":"request-123","method":"answerCall","args":{"callId":"opaque-id"}}
```

Success:

```json
{"version":1,"id":"request-123","ok":true,"result":{"submitted":true}}
```

Failure:

```json
{"version":1,"id":"request-123","ok":false,"error":{"code":"UNAVAILABLE","message":"Call no longer exists"}}
```

An untrusted or nonconsenting caller receives a Binder `SecurityException` before parsing or dispatch. Authenticated request errors use `INVALID_REQUEST`, `PERMISSION_DENIED`, `UNAVAILABLE` or `TIMEOUT`. A submitted call action is not confirmation of its eventual success: observe Telecom state/events. Audio routing errors are present in call-state snapshots.

Requests are limited to 16 KiB and responses to 240 KiB. Provider pages use `offset` (0–100000) and `limit` (1–100, default 50), returning `items` and nullable `nextOffset`. Contact detail fields are capped to 100 rows with 1024 characters per value over IPC; the local UI/provider retains full values. Sort order is stable within a snapshot, but provider modifications can move offsets; restart pagination after an invalidation.

## Methods

| Method | Arguments | Result |
| --- | --- | --- |
| `getCallState` | none | calls, mute, endpoints, current endpoint ID, add-call ability, error |
| `getActiveCalls` | none | array of versioned call DTOs |
| `answerCall`, `rejectCall`, `endCall`, `holdCall`, `resumeCall` | `callId` | submitted |
| `mergeCall`, `splitCall`, `swapCalls` | `callId` | submitted if currently supported |
| `setMuted` | boolean `enabled` | submitted |
| `getAvailableAudioEndpoints`, `getCurrentAudioEndpoint` | none | endpoint DTOs / nullable endpoint |
| `setAudioEndpoint` | `endpointId` | submitted using a current Telecom endpoint |
| `setPairedBluetoothDevice` | `address` | submitted only for a Telecom-eligible Bluetooth call device; existing Unity HFP bridge |
| `sendDtmf`, `stopDtmf` | `callId`, and `digit` for send | submitted; clients must stop on release/cancel |
| `placeCall` | `number`, optional opaque `simId` | submitted; remote emergency/service codes denied |
| `getSimAccounts` | none | opaque ID, label, enabled state |
| `getContacts`, `getFavoriteContacts` | page arguments | summary page, including primary phone number |
| `searchContacts` | `query`, page arguments | name/normalized phone/email search page |
| `getContact` | string `contactId` | nullable detail DTO with fields, sources and groups |
| `getRecentCalls` | page arguments, optional boolean `missed` | system call-log page |

Call IDs and audio endpoint IDs must be obtained from the current snapshot and treated as opaque. `simId` combines a flattened phone-account component and account ID; clients must not invent or persist it as a subscription-slot number. The service resolves it against current Telecom accounts before use.

## Events and resynchronization

Events contain `version`, `sequence`, `event`, `timestamp` and `data`. They include `CALL_INCOMING`, `CALL_OUTGOING`, `CALL_RINGING`, `CALL_CONNECTING`, `CALL_ACTIVE`, `CALL_HELD`, `CALL_DISCONNECTED`, `CALL_REMOVED`, `CALL_AUDIO_ENDPOINT_CHANGED`, `CALL_AVAILABLE_ENDPOINTS_CHANGED`, `CALL_MUTE_STATE_CHANGED`, `CONTACT_CREATED`, `CONTACT_UPDATED`, `CONTACT_DELETED` and `CALL_LOG_UPDATED`. Compatibility aliases `CALL_AUDIO_CHANGED` and `CALL_MUTED` are also emitted. Call transition payloads include the primitive call DTO (including direction and capability bitmask) and `callId`; audio events invalidate the audio portion of the snapshot. Native/external provider changes send a coalesced `CONTACT_UPDATED` invalidation rather than guessing a precise mutation type. Local create/delete operations emit their corresponding typed events.

Events are bounded, transient invalidations, not a persisted event log. Register once, fetch a fresh snapshot, then refresh affected pages on events. Sequence numbers reset with the process. Reconnect and replace all call IDs after Binder death; fetch a complete current snapshot after a gap. Listener death releases observers, and no local call operation waits for a companion listener. Re-register after consent is disabled/re-enabled.

## Existing Unity integration

`integration/apply-companion.py` applies or checks the adjacent `Unity_Android` source on Linux, macOS and Windows. It refreshes the AIDL/client and transport-only `PhoneDialerBridge`/`CallControl` in an already migrated companion; it rejects a legacy companion containing a dialer to avoid silently reintroducing the old implementation. Unity's `call_control` and `call_notifications` features use a shared Unity Phone listener. The companion has no dialer role, InCallService, call UI, direct dialing or provider fallback. Missing Phone setup/consent fails closed. Full snapshots and original events are forwarded alongside the desktop-compatible fields. The feature's existing user opt-in and paired-computer transport checks remain in effect.

The adapter translates existing `dial`, `contacts`, `history`, `answer`, `reject`, `hangup`, `hold`, `unhold`, `dtmf`, `mute`, `route`, `merge` and `swap` commands. `route=desktop` selects the companion's saved Bluetooth computer only if Telecom reports it as eligible for call audio. Linux retains ownership of its Bluetooth hands-free/audio processing. This IPC does not stream cellular audio over Wi-Fi, which a third-party dialer cannot access as raw call audio.

Install Unity Phone first, then a companion APK rebuilt with this adapter and its existing signing key. Enable access in both apps and reconnect/refresh Unity. Physical phone-to-Linux round-trip validation remains a device acceptance step.

The relay uses `backend=android_telecom` and `source=unity_phone`; legacy desktop call IDs are normalized to 32 hexadecimal characters and mapped back to the current Phone ID for each command. `phone_state` preserves the complete original snapshot and `phone_event` preserves the original callback envelope. Provider pages additionally retain `phone_page`. No periodic polling or duplicate local contact/history store is used. See the companion's `docs/phone-relay.md` for consent, overflow/reconnect and notification-only behavior.

## Full Linux mirror (Phone 1.1.0 / Unity 0.1.43)

Call snapshots now declare `apiVersion:2`, include account choices, swap capability and pending post-dial confirmation. Unity preserves the complete object at `call_control.phone_state`. `Device1.Execute("call_control", "phone", {"method": METHOD, "args": ARGS})` transports explicit, bounded Phone methods, returning `{method, result}`. The allowlist and parameter checks live in `Unity_Linux/unity-plugins/src/phone.rs`; the Android bridge has the same method allowlist. Calls use original Phone UUIDs on this path. Existing legacy actions and normalized IDs remain compatible. Requests/responses are limited to 240 KiB and framed inside Unity’s existing authenticated channel.

Additional operations cover settings read/update (theme, accent, numbers, SIM, speed dial), favorite contacts, full contact detail/local drafts, save/delete/star, group membership/create, link/separate sources, contact/caller thumbnails, vCard export, missed history and entry/all-history deletion, call account selection and post-dial continuation. Photos are bounded resized JPEGs; preserving a draft photo keeps its original phone bytes. Account editing and SMS composition can be opened on Android. Default Phone role, permissions, emergency restrictions and allowed call capabilities are checked on Android. Companion access cannot be enabled remotely. Native Android settings emit `PHONE_SETTINGS_CHANGED` so the desktop refreshes.

The Linux Phone frontend uses revocable read/control grants from the existing PID-verified launcher. It reads state on change signals, discards results after selection/connection/session changes and clears private views on access loss. No calls, contacts, audio stacks or cellular accounts are implemented in the frontend or companion.

## Audio selection ordering (Phone 1.1.1 / Unity 0.1.44)

`getCallState` includes monotonic `audioSelectionVersion` and the active legacy-eligible `bluetoothAddress` (empty when unavailable). Explicit endpoint/Bluetooth requests increment the version; observation callbacks do not. Successful selection replies include `selectionVersion`. Remote clients wait for the requested version and exact target Bluetooth address before starting computer audio, and abandon the request if a later manual selection arrives. Endpoint outcome callbacks from superseded requests are ignored. These values describe user intent and current observations; they do not ask clients to reassert any route.

The Unity daemon releases its owned audio loopbacks when a newer phone selection or different Bluetooth target appears. `audio_yield` defers owned profile restoration until call end; it does not request a phone route. External desktop profile choices are preserved by background recovery. Normal media routing uses Unity's separate `sound` feature and never these call endpoint methods.

## Provider compatibility (Phone 1.2.1)

Contact `accounts` entries may include `writableKnown` (boolean, default true for older servers). `writable=false, writableKnown=false` means the provider does not expose its read-only flag. Clients may show the card and offer `editContactOnPhone`; they must not infer direct mutation permission from this state. Known read-only sources remain restricted. Phone rechecks provider permissions and confirmed writability before direct editing, linking or deletion. The optional projection fallback catches only an `IllegalArgumentException` naming the unsupported read-only column; permission and unrelated provider errors are not suppressed.
