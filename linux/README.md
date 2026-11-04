# Unity Phone for Linux

An independent GTK 4 / libadwaita application in Unity's design language. Android Unity Phone owns Android Telecom, contact providers and history. Unity Android and unityd carry authenticated, paired-device commands and full snapshots. The main Unity app has no call page, popup, keypad or call actions.

Features: live incoming/outgoing/call-waiting windows; answer/decline/end; mute; hold/resume; add/swap/merge/split; conference participants; SIM selection; DTMF and post-dial confirmation; every Android audio endpoint; optional Bluetooth computer audio with output/microphone selection; recents/missed filter and history deletion; contacts/search/favorites; local contact editor with photos and all Android editor field types; account editor handoff; groups/link/separate; vCard export; shared speed dial and Android preferences; desktop notifications and background mode. Android remains the authority for permissions, emergency calls and allowed call capabilities.

Requires Python 3, PyGObject, GTK 4.16+, libadwaita 1.6+, and the matching Unity daemon/CLI. Install on Fedora with `python3 linux/install.py` from the Phone repository root; run `unity-phone`. The installer adds a desktop launcher and background login entry. Disable background behavior in Phone Settings, or quit Phone to stop alerts until the next call activates it. Pair the Android device in Unity, install the current Unity companion and Unity Phone APKs, make Unity Phone the default Android Phone app, allow its permissions and companion access, and enable the Unity Phone bridge from Linux Phone Settings.

No network or Bluetooth control is implemented in the frontend: it uses the public versioned session D-Bus API. Calls continue on the phone if this app closes. Desktop audio is optional and requires Bluetooth hands-free support; Unity's existing audio transport handles it. Android system permission dialogs, lock-screen/full-screen settings and synchronized-account editors remain on the phone, where Android requires them.

State changes are pushed by Unity. A known-device change needs one asynchronous D-Bus snapshot read, without a polling interval. A call command goes straight to Unity's Execute method and the authenticated Android Binder bridge. Transport reconnection triggers a full refresh; data and pending results are discarded on connection/access loss. Actual phone-to-laptop delay depends on the selected LAN/Bluetooth link and Android scheduling.

Validation: `python3 linux/tests/test_ui.py` on an isolated GTK display, Rust bridge/launcher tests, real TLS + public D-Bus tests, and Android provider/IPC tests. See `linux/validation.json` for measured local test results and device acceptance limits.

The GNOME launcher includes full-color and symbolic Unity Phone icons. Version 1.1.1 gives manual phone audio choices priority over pending computer-audio setup. Switching away releases Unity's audio links without reapplying Bluetooth profiles during the call. Phone normal-media output is controlled from the main Unity Media page, separately from this app's call controls.

Version 1.2.0 puts Call, Message, Favorite and Edit at the top of the contact card opened from Contacts or Favorites. Call and Message prompt for a number when the contact has several; Message opens the Android SMS composer. Available phone numbers, emails, addresses, websites, notes, photo, groups and contact accounts appear below with their available actions. Read-only sources retain their restrictions.

Version 1.2.1 accepts unknown provider writability so Samsung contact cards can open. The Edit action hands unknown sources to Android's account editor; direct deletion, linking and local editing remain restricted until writability is confirmed.
