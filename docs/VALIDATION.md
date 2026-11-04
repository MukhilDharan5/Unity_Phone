# Validation and device acceptance

## Automated verification

Run `./tools/build.sh` on Linux/macOS or `.\tools\build.ps1` on Windows with a full JDK 21+, Python 3, SDK platform 37 and Build Tools 36.0.0+. Configure `ANDROID_HOME` or `local.properties`. The scripts resolve the runtime dependency inventory, bundle license metadata, assemble the APK, run the JVM/Robolectric suite, lint both Android modules, check APK signing and ZIP/64-bit ELF 16 KiB alignment, and write the APK, source archive and SHA-256 checksums to `dist`.

The suite exercises input limits, role and permission checks, certificate pinning and consent, real AIDL request/event dispatch, malformed commands, Telecom call identity and capabilities, modern/legacy audio state, private caller presentation, unbind/rebind cleanup, nonblocking IPC listener cleanup, provider pagination/mutations, local contact preservation and Compose navigation/theme/keypad interaction. Robolectric uses API 33 and 34 platform implementations; it does not emulate cellular radios or Samsung notification policy.

The completion build on 3 November 2026 passed all **42 tests**, with no failures, errors or skipped tests. App lint has zero errors and one update-availability warning for the deliberately pinned Gradle 9.6 wrapper; IPC lint has no findings. APK signing and ZIP/64-bit ELF 16 KiB alignment passed. The signer matches the companion adapter's existing pin. `validation-results.json` records the suite counts and checks. The refreshed companion client also compiled successfully in an isolated copy of the adjacent source. Compact-screen tests cover always-visible answer/decline/end controls, including an expanded DTMF keypad; notification tests cover the full-screen intent required for non-FGS CallStyle alerts.

For a disposable Android emulator, run `python3 tools/emulator-smoke.py --serial emulator-5554` (optionally `--adb /path/to/adb`). It installs this APK, sets its default role and permissions, checks a `tel:` intent, injects an incoming call through the emulator console, and places an outgoing call through the app's Telecom path. It exercises answer/end controls and verifies current Telecom state. It refuses physical-device serials. The test changes the emulator's Phone role and creates test call history; use an emulator with no existing calls. Results and screenshots are written to `emulator-validation.json` and `screenshots/emulator-*.png` only after the corresponding checks execute. These calls do not exercise real cellular networks.

The final **Android 16 / API 36 emulator smoke test passed** on 3 November 2026: APK installation, default-role selection, permissions, `tel:` keypad handling, screen-off incoming presentation, answer, active timer/controls and notification, end/removal, outgoing Telecom placement and ending the outgoing call. The emulator used a compact 360 × 640 dp display. `emulator-validation.json` records the executed checks. Initial host-emulator renderer crashes were resolved with the ANGLE renderer and Vulkan disabled; they occurred before application testing. No attached physical phone was available. The Samsung and computer-integration rows below remain pending.

## Samsung Galaxy M35 acceptance

Hardware acceptance requires an attached phone, its SIM(s), another phone for real calls and, for integration, a paired computer with the rebuilt Unity companion. These checks are not automated by the source package. Do not make test emergency calls.

| Check | Procedure and expected behavior | Status |
| --- | --- | --- |
| Install/upgrade | Install the APK, verify existing app settings survive a same-signer upgrade, open every main section. | Pending hardware |
| Default role | Accept and decline the Phone role dialog; revoke the role in Android Settings. New call commands require the current role. | Pending hardware |
| Permissions | Grant/deny/revoke contacts, call history, phone, Nearby devices and notification access. UI reports missing access and local calling remains independent of Unity. | Pending hardware |
| Outgoing calls | Call a normal test number from keypad, contacts, recents and a `tel:` link. Verify correct SIM, dialing/active/end state and duration. | Pending hardware |
| Incoming presentation | Call while unlocked, locked, screen off, app backgrounded and after process recreation. Check full-screen access and notification-channel denial. Answer/decline/end affect the intended call. | Pending hardware |
| Call waiting | Receive a second call during an active call; answer, hold/resume, swap, disconnect each and verify distinct identities. | Pending hardware |
| Conferences | With a carrier/SIM supporting conferences, merge and manage participants. Unsupported controls stay disabled. | Pending hardware |
| Audio | Test earpiece, speaker, wired headset and Bluetooth connect/disconnect; mute and route failures reflect Telecom. Verify proximity releases when leaving the active earpiece screen. | Pending hardware |
| DTMF/post-dial | Test a normal IVR with press/release, drag/cancel, app background and post-dial pause/wait confirmation. No tone remains stuck. | Pending hardware |
| Dual SIM | Check explicit SIM choice, Android default/ask-each-time, disabled/removed SIM and stale preference fallback. | Pending hardware |
| Contacts/accounts | Create/edit/delete a disposable contact; check Google/device/native editor, multiple phones, photo, groups, link/unlink and favorites. Verify account-specific/unknown fields survive edits. | Pending hardware |
| History/notifications | Check missed/rejected calls, private caller presentation, callback actions, per-entry deletion and confirmed clear-all using disposable history. | Pending hardware |
| Companion trust | Install the rebuilt, approved-signer companion. Keep Phone consent disabled and verify denial; enable it and reconnect. An unrecognized package or signer must fail. | Pending hardware |
| Computer round trip | Use the paired computer to dial/answer/end/hold/resume, change audio and read paged contacts/history. Confirm updates in both directions and Bluetooth desktop eligibility. | Pending hardware |
| Disconnect/revoke | Stop/restart the companion, disconnect the computer and revoke Phone consent during a call. Calling continues; remote access stops and reconnect uses a fresh snapshot. | Pending hardware |
| Android versions | Repeat essential incoming/outgoing, permission and audio checks on API 31–33 and a recent API 34+ device. | Pending hardware |

## Signing and delivery

`dist/signer.sha256` identifies the verified APK signer. The companion adapter pins the original development identity; use `UNITY_PHONE_DEBUG_KEYSTORE` to point at that existing Android debug keystore when building on another machine. The standard debug credentials are used. Never add a private keystore to this project or source archive. A new debug/release identity requires intentionally updating and rebuilding the companion pin, and Android will not accept a different signer as an in-place upgrade.

No production signing, store upload or hardware acceptance is implied by an automated build. No license has been selected for the new original source. The package contains dependency notices and excludes reference code, private keys, SDKs, caches, machine settings and build intermediates.

Unity Phone 1.0.1 retains its existing APK signer and adds the explicitly approved original-package companion certificate pair. Its full 42-test suite, including the new original-package/legacy-pair trust check, passed. The prior API 36 call smoke result applies to the unchanged call implementation; the trust-only 1.0.1 update was validated by build/unit/lint/signature checks.

## Manual audio and normal media output acceptance

The 1.1.1 / 0.1.44 regression checks cover explicit endpoint selection versions, stale outcome callbacks, Bluetooth target matching, external desktop profile changes, loopback release without mid-call profile restoration, call-gated media controls and quiet picker refreshes. GTK capture was repeated after one Broadway screenshot allocation failure; the complete Phone UI run then passed.

On hardware, place a call with a paired headset and computer. Select earpiece, speaker and a different Bluetooth device from Android and Linux Phone; each manual selection must remain stable through subsequent snapshots and recovery ticks. After call end, Unity may restore only profiles it still owns. This real cellular-call test remains pending; automated fixtures do not demonstrate Samsung Bluetooth behavior under a live carrier call.

For normal media, query outputs through Unity with Shizuku authorized, confirm the currently selected output without changing audio, then test a connected alternate speaker/headset when convenient. The helper reads the complete system-route list, because the proxy's public filtered list can be empty when Android's target package has no discovery preferences. A route read, picker change, or refresh must never issue a transfer.

## Solid Phone UI (1.2.0)

The native Compose UI checks exercise navigation, theme changes, dial-intent handling without calls, number retention across recreation, DTMF cancellation and accessible icon actions. Screenshots cover the actual Recents/Contacts/Keypad compositions and dark active/incoming calls; compact 360 × 640 dp tests keep the red end-call and incoming primary actions visible with an expanded keypad. The active-call test opens the output picker, chooses a specific endpoint once, toggles mute and checks keypad tone release.

Linux's production-widget check activates a Contacts row, verifies its card actions, sends fixture Call/Message/Favorite requests through the same RPC entry points and chooses among multiple numbers. This uses a deterministic fake phone; no real calls or messages are sent for UI validation.

## Samsung projection and adaptive layout regressions (1.2.1)

The reported card failure was reproduced on the paired Samsung through Unity: `getContacts` succeeded and `getContact` returned `Invalid column raw_contact_is_read_only`. Empty provider queries confirmed Samsung rejects the raw-contact read-only column. Tests cover successful detail fallback, unknown writability blocking direct mutations, preserved known read-only restrictions, cached provider compatibility and propagated permission failures. Linux's native widget test covers Edit on phone for unknown writability.

The phone UI has a 384 × 832 dp viewport regression matching the M35's 1080 × 2340 display at density 450. It checks keypad width and distribution down the display alongside compact incoming/end-call visibility and DTMF release. Layout screenshots use fixture contacts and simulated calls; no real call or message is sent.
