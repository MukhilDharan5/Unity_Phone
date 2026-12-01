# Unity Phone

<img src="docs/screenshots/keypad-light.png" alt="Unity Phone Android keypad" width="300"> <img src="docs/screenshots/contacts-light.png" alt="Unity Phone Android contacts" width="300">

![Unity Phone Linux favorites](linux/screenshots/favorites.png)

Android and Linux UI test captures use example contacts and phone numbers.

## Windows 10 and Windows 11

A native WinUI 3 desktop port is implemented in the adjacent `Unity_Windows`
project. Build it with `scripts/build.ps1 -Publish -SelfContained` and launch
`dist/Unity/UnityPhone.exe`, or use the installed **Unity Phone** Start menu entry.
It uses Unity's existing authenticated transport and this Android app's Phone API.
The main Unity Windows app no longer contains a Calls tab. Desktop cellular HFP
audio is still a Windows parity gap; Android audio endpoints remain available.
See `Unity_Windows/docs/communications.md` for setup and validation.

Part of [Unity](https://github.com/MukhilDharan5/Unity). This is an independent repository. See [repository scope and dependencies](docs/repository.md) and the [Core / Basic / Advanced definitions](https://github.com/MukhilDharan5/Unity/blob/main/README.md#unity-core-basic-and-advanced). The current sources are combined builds; separate tier builds are not implemented.


An independently implemented Kotlin / Jetpack Compose cellular dialer and contacts application. Android Telecom owns every call; Contacts Provider and CallLog remain the system of record. Unity Phone works without Unity, a computer, Bluetooth, or Wi-Fi. The Phone app has no Internet permission.

## Install

The development APK is in `dist/Unity-Phone-1.2.1-debug.apk`. The build scripts also produce `dist/Unity-Phone-source.zip`, verified signer information and `dist/SHA256SUMS`.

1. Copy the APK to the phone and open it to install. Allow installation from that source if Android asks.
2. Open Unity Phone, choose **Set up Unity Phone**, and accept the system's default Phone role dialog. Alternatively use Android **Settings → Apps → Choose default apps → Phone app**.
3. Open **Settings → Allow access** and grant the permissions you want. Call-log access is requested after the Phone role is held.
4. In **Settings → Full-screen call alerts**, allow full-screen call presentation. Check incoming-call channel settings as well. Android decides between a heads-up notification and a full-screen screen according to device state and user settings.
5. Test incoming and outgoing calls from another phone before relying on this app as your everyday dialer. The Samsung hardware acceptance checklist is in `docs/VALIDATION.md`.

Minimum Android 12 / API 31. Compile and target SDK are pinned to 37; Android 16 / API 36 remains supported. The debug APK is for development evaluation. Release signing and store publication have not been configured or performed.

## Implemented behavior

- Four main sections: Recents, Contacts, Favorites and Keypad; accessible labeled controls, rounded cards, light/dark/system themes and optional system accent colors.
- Full-screen incoming and active call screens, contact photos, caller privacy, SIM labels, call duration, call waiting and independent multiple-call identities.
- Capability-checked answer, reject, disconnect, hold, resume, swap, merge and conference participant separation/disconnection. Carrier and connection-service capabilities decide which controls are enabled.
- Modern Telecom audio endpoint selection on API 34+, legacy audio routes on API 31–33, Bluetooth/wired changes, mute, press/release/cancel DTMF, bounded abandoned tones, and post-dial wait confirmation.
- Dialer-role enrollment, `tel:` intents, Telecom outgoing calls, SIM choice, system default calling account and stale-SIM fallback. Emergency dialing stays with Android's preinstalled emergency dialer; remote emergency control and remote service codes are denied.
- Incoming and ongoing `Notification.CallStyle` alerts with immutable, call-specific action intents; system-dispatched missed-call notifications. Telecom handles ringing. No audio recording or custom cellular connection service.
- Provider-backed contacts, indexed name/phone/email search, pagination, A–Z prefix navigation, avatars, details, favorites and speed dial 2–9. Contacts can call, open SMS/email/map/browser apps, share vCards, link/unlink writable sources, and manage exposed account group membership.
- Account-aware contact creation/editing through the system Contacts editor, preserving its account capabilities, synchronization, fields and photo support. Original in-app device-contact creation/editing fallbacks support structured names, multiple labeled phone/email/address rows, organization/job title, birthday, notes, websites and a resized photo. They are used if no corresponding system editor is installed; unknown custom data and group rows are preserved during local edits.
- Provider-backed recent/missed/rejected calls, timestamps, durations, SIM identity, call details, contact resolution, redial and confirmed per-entry/all-history deletion.
- Optional, versioned, bidirectional AIDL IPC. A shared client library and a real adapter for the adjacent Unity Android companion are included. No changes to computer pairing or network transports are necessary.

## Build

Open this directory in Android Studio. Install Android SDK platform 37 and Build Tools 36.0.0 or newer, and configure the SDK through `ANDROID_HOME` or `local.properties` (not committed). Use a full JDK 21 or newer supported by Gradle 9.6, plus Python 3 for inventory and packaging.

On Linux/macOS:

```sh
export JAVA_HOME=/path/to/jdk-21
export ANDROID_HOME=/path/to/android-sdk
./tools/build.sh
# With already cached dependencies: ./tools/build.sh --offline
```

On Windows:

```powershell
$env:JAVA_HOME = 'C:\path\to\jdk-21'
.\tools\build.ps1
```

Both scripts run APK assembly, JVM/Robolectric tests, lint for both modules, runtime dependency inventory, APK signature/16 KiB alignment checks and source packaging. To reuse the existing debug signing identity on a different machine, set `UNITY_PHONE_DEBUG_KEYSTORE` to the existing debug keystore path. See `docs/VALIDATION.md` before changing the certificate pinned by the companion. Standard Gradle commands also work:

```text
gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:lintDebug :ipc:lintDebug
```

See the actual test results and device acceptance checklist in `docs/VALIDATION.md`. Real cellular calls, Samsung lock-screen behavior and paired-computer round trips require hardware validation.

The Android build passed 43 JVM/Robolectric tests, lint with zero errors, signature/alignment verification, and Android 16 emulator installation/incoming/outgoing-call smoke checks. Machine-readable results are included in `docs`.

Refresh/check the adjacent Unity Android adapter on either platform:

```sh
python3 integration/apply-companion.py --check
python3 integration/apply-companion.py
```

On Windows, use `python` in place of `python3`. The adapter refreshes the client/AIDL/transport bridge in the migrated companion and refuses legacy dialer checkouts. The companion no longer owns dialing, an in-call screen or provider access; full Phone snapshots/events travel through its existing transports. Rebuild the companion with its existing signing identity after applying.

## Source structure

`app` has `telecom`, `contacts`, `history`, `notifications`, `integration`, `core` and `ui` packages. `ipc` contains the AIDL and explicitly bound client usable by another Android app. `integration` contains the companion adapter and an idempotent workspace-specific application script. `tools` contains build and inventory tooling.

Application-owned preferences and eight speed-dial slots use DataStore. System contacts/history are never mirrored into a separate database. There is no relational application-owned dataset that would justify adding Room.

See `docs/IPC.md`, `docs/ARCHITECTURE.md`, `docs/REFERENCE.md`, `docs/DEPENDENCIES.md` and `docs/VALIDATION.md` for contracts, implementation decisions, independent-source review, licenses and limitations. No license has been assigned to the new project's original source.

Unity Phone 1.1.0 and Unity 0.1.43 add the full Linux mirror protocol. The original package uses the previously selected persistent key; the historical original signer remains approved.

## Linux Phone

[Unity Phone for Linux](linux/README.md) is a separate native libadwaita application. It mirrors calling, contacts, recents, favorites, editing, groups, SIMs and settings through Unity. The main Unity app has no call UI; only Unity Phone owns desktop call windows and notifications. Install the matching Unity Linux daemon/CLI and `phone` component, then launch `unity-phone`. Android permissions, emergency calls, Android lock-screen settings and synchronized-account editors stay on the phone.

The complete popup follows Android capabilities for answer/decline/end, mute, hold/resume, add/swap/merge/split, participants, account selection, post-dial confirmation, DTMF and every audio endpoint. It adds optional computer Bluetooth audio and local audio-device selectors. Updates use one event-triggered asynchronous D-Bus read for a known phone. [Measured local bridge results](linux/latency-results.json) cover the loopback TLS/daemon/D-Bus path; physical phone and network latency remain unmeasured.

## Audio choice priority

Phone 1.1.1 and Unity 0.1.44 preserve explicit audio selections. Phone endpoint requests have a monotonic selection version; stale completions cannot replace newer requests. Choosing another phone endpoint or Bluetooth device cancels pending computer audio and releases its loopbacks. Unity defers restoring its Bluetooth profiles until the call ends, and background recovery preserves externally changed profiles.

For normal music and video, use **Unity → Media → Phone media output**, choose an available phone output, then press **Use output**. The Android Unity Media page exposes the same control. This requires running Shizuku with Unity authorized and Android 12 or newer. Reading or refreshing the chooser never changes the route; controls are disabled during calls. Call routing stays in Unity Phone.

## Phone UI (1.2.0)

Android uses a solid Phone-style interface: large section titles, compact contact/history rows, an indexed contact list, circular dial keys and a charcoal in-call screen with round controls. Primary call actions remain pinned while call details and DTMF scroll on compact screens. Short labels and accessibility names identify every icon. Additional keypad actions live in its overflow menu, and speed-dial setup lives in Settings. Light/dark appearance and optional system accents remain available; there is no glass or blur.

Linux contact rows open a full native contact card with Call, Message, Favorite and Edit actions. Multiple phone numbers open a chooser. The card includes available provider fields, photo, account/group information, vCard export and contact management. Message opens the phone's SMS composer through Unity. Android still enforces permissions and account capabilities.

## Samsung contacts and screen sizing (1.2.1)

Samsung providers that reject `raw_contact_is_read_only` are queried again without that optional column. Contact cards remain readable. Missing writability is reported as unknown; direct edits, deletes and linking require confirmed writable sources. Android's account editor remains available through Edit on phone. Provider permission failures continue to propagate.

Phone activities draw to the full window with system-bar insets reserved for controls. Dial keys and call buttons size themselves from the current content width and height, and the keypad spreads through the available vertical space. There is no fixed narrow keypad wrapper or height threshold that forces a normal phone into compact mode. End-call controls remain outside the scroll area on small displays.

## Relationship to other Unity projects

Unity Phone can run on Android without a computer. For the Linux client, [Unity Android](https://github.com/MukhilDharan5/Unity_Android) connects to its approved Phone service and relays calls and contacts through [Unity Linux](https://github.com/MukhilDharan5/Unity_Linux). [Unity Messages](https://github.com/MukhilDharan5/Unity_Messages) is a separate SMS app; contact and call actions can open the appropriate app. The [Unity hub](https://github.com/MukhilDharan5/Unity) describes the shared architecture.
