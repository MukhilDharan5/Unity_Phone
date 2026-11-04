# Architecture and operational behavior

## Telecom

`PhoneInCallService` owns binding lifecycle and forwards platform callbacks to a process-scoped `CallRepository`. The repository holds the live `Call` instances privately and publishes immutable `CallSnapshot` values through StateFlow. It does not infer telephony transitions or implement a second call state machine. Contact resolution happens on IO; call methods run on the Android main thread. Children, parents, conferenceable calls, capabilities, account choice and disconnect causes are refreshed from Telecom details.

Call IDs are opaque UUIDs valid for one service/process lifetime. A companion reconnect must replace its snapshot, not reuse stored IDs. Telecom rebinds the service and re-delivers calls following process recreation. No persisted synthetic active call can outlive the system's call. On service teardown callbacks, tones, jobs, snapshots and owned notifications are cleared. Losing the dialer role disables new local dialing and IPC commands; Android owns handoff to its selected/default emergency dialer. Existing bound-call UI continues to represent calls until Telecom removes/unbinds them.

API 34+ endpoint changes use the exact `CallEndpoint` objects reported by Telecom, never fabricated endpoint objects. API 31–33 use the supported legacy route mask. The optional paired-computer bridge uses the still-supported address-based Bluetooth request solely for a device in Telecom's `supportedBluetoothDevices`, preserving Unity's existing HFP computer selection. Endpoint-switch errors appear in call state. Available endpoints and muted state are observed; they are not optimistic local toggles.

DTMF uses press/release and cancellation cleanup. Activity pause, call removal and a five-second abandoned-tone deadline stop tones. Post-dial waits require explicit user confirmation. Duration redraws only while the call screen is started. A proximity screen-off lock exists only while that screen is resumed during an active earpiece call; it releases on pause, route/call changes and destruction, with a maximum OS timeout. It is not a permanent CPU wake lock.

## Notifications and background operation

Telecom binds the in-call service; no independent foreground worker, boot receiver, polling service or permanent wake lock is needed. Android owns the cellular ringtone (`IN_CALL_SERVICE_RINGING=false`). Incoming and ongoing alerts use per-call notification identities and private lock-screen visibility. Pending intents are explicit and immutable and encode both call ID and action, avoiding cross-call reuse. Both CallStyle notifications carry a full-screen intent to satisfy Android's non-foreground-service posting contract; incoming alerts request high priority, while ongoing alerts use a quiet low-importance channel without high priority. If notification/full-screen access is unavailable, the system-bound in-call service attempts its permitted activity launch and keeps the notification fallback. User settings and OEM policy ultimately govern presentation. Primary answer/decline/end controls stay fixed outside the scrollable call details/keypad so they remain reachable on compact screens.

Missed-call alerts are generated only by Telecom's protected `SHOW_MISSED_CALLS_NOTIFICATION` broadcast. The receiver requires the system's `MODIFY_PHONE_STATE` permission on its sender; it does not request that privileged permission for the app. This avoids independently guessing missed calls or duplicating system events. Runtime notification denial is caught.

## Contacts, history and accounts

Repositories use Contacts/CallLog provider cursors on IO, provider sorting, bounded pages, stable ID tie-breakers and indexed filter URIs. Searches debounce 200 ms. Primary phone numbers for contact pages are fetched together rather than through a query per displayed row. Observer invalidations are shared across UI and IPC and coalesced; no synchronization polling or network sync engine exists. Native contact/account synchronization remains authoritative.

The native account-aware editor is the primary creation/edit path. It preserves provider-specific capabilities and unknown data instead of rewriting entire aggregated contacts. The fallback device editor builds a single atomic provider batch, with back-referenced raw-contact IDs for new contacts, structured field MIME types, and bounded/resized photos. Local edits replace only supported data MIME types for one verified writable local raw contact, preserving group memberships and unknown custom rows. Large fallback drafts are bounded to 64 KiB of text and 512 KiB photos; photo drafts live in private cache files rather than large saved-state bundles. Account-backed/aggregated editing requires the native account-aware editor. Contact deletion requires all sources to be writable. Linking/unlinking checks both raw contacts; group edits check matching account and read-only flags. Sync adapters may still decline a write; errors are surfaced. New group creation is local-device only; account-specific group creation remains with the native Contacts/account application.

Call history uses the system provider, including rejected/missed types and recorded phone account IDs. Deletion requires both current default-dialer role and write permission, and UI deletion is confirmed. It never pretends to access restricted logs without permission.

## Settings and security

DataStore holds themes, caller-number display, per-app SIM preference, optional IPC consent and speed dial. The app has no network permission, telemetry, custom cloud sync, exported contact provider, recording or overlay permission. Backup and device transfer exclude app-private settings/data. Logging does not write phone numbers or contact metadata.

IPC has independent manifest permission, package/certificate and user-consent checks; see `IPC.md`. It never blocks the in-call UI waiting for Unity. A stalled/disconnected companion affects only its Binder clients. No changes were made to Unity's pairing credentials, Wi-Fi/Bluetooth transports or Linux protocol authentication.
