# Unity Phone — Android and Linux: repository scope

Part of [Unity](https://github.com/MukhilDharan5/Unity). [Core](https://github.com/MukhilDharan5/Unity/blob/main/docs/core.md), [Basic](https://github.com/MukhilDharan5/Unity/blob/main/docs/basic.md) and [Advanced](https://github.com/MukhilDharan5/Unity/blob/main/docs/advanced.md) describe feature boundaries, not additional repositories.

## Ownership

Android `app/` owns Telecom, contacts, call history, default Phone role and consent. `ipc/` defines the local Android contract. `linux/` owns the libadwaita Phone frontend, call windows and notifications. `integration/` owns companion adapter sources.

Ordinary role/permission-based Phone integration is an optional Basic application. Unity Core carries authorized messages but contains no dialer, contact provider or call UI. Privileged platform workarounds and experimental computer audio stay in the platform Advanced layer. Android Telecom remains authoritative.

## Independent development

Android builds independently using the local Gradle wrapper with a configured SDK/JDK. Linux requires the installed matching Unity Linux daemon/CLI. `python3 linux/install.py` defaults to adjacent `Unity_Linux`; pass `--unity-linux-root /path/to/Unity_Linux` for another checkout layout. The adapter accepts `--companion-root /path/to/Unity_Android`; use `--check` to inspect drift. Unity Messages is optional for desktop message actions. Phone original source retains its existing unassigned license status; this reorganization does not relicense it.

The repository split preserves the current implementation and work in progress. It does not create tier-specific packages, enforce privilege isolation, change Android package identities/signers, or establish new physical-device/security validation. Keep protocol and IPC changes coordinated with the other affected repositories.

## Related repositories

| Repository | Purpose |
| --- | --- |
| [Unity](https://github.com/MukhilDharan5/Unity) | Documentation and tier definitions |
| [Unity Linux](https://github.com/MukhilDharan5/Unity_Linux) | Linux communication and platform app |
| [Unity Windows](https://github.com/MukhilDharan5/Unity_Windows) | Windows communication and platform app |
| [Unity Android](https://github.com/MukhilDharan5/Unity_Android) | Android connectivity companion |
| [Unity Phone](https://github.com/MukhilDharan5/Unity_Phone) | Android and Linux Phone apps |
| [Unity Messages](https://github.com/MukhilDharan5/Unity_Messages) | Android and Linux SMS apps |
| [Unity Continuity Companion](https://github.com/MukhilDharan5/Unity_Continuity_Companion) | Firefox extension and browser continuity |
