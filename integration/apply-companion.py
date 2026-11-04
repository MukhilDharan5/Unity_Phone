#!/usr/bin/env python3
"""Apply or check the small Unity Phone adapter in an existing Unity Android checkout."""
import argparse
from pathlib import Path
import os
import tempfile

ROOT = Path(__file__).resolve().parents[1]


def planned_files(target):
    java = target / "app/src/main/java"
    control_path = java / "org/unityconnect/companion/CallControl.kt"
    service_path = java / "org/unityconnect/companion/CompanionService.kt"
    manifest_path = target / "app/src/main/AndroidManifest.xml"
    control, service, manifest = [path.read_text() for path in (control_path, service_path, manifest_path)]
    if (java / "org/unityconnect/companion/UnityInCallService.kt").exists() or "UnityInCallService" in manifest or "UnityInCallService" in control:
        raise ValueError("This companion still contains the legacy dialer. Migrate it to the transport-only companion source before refreshing the adapter.")
    if "PhoneDialerBridge" not in control or "features.callControl.close()" not in service:
        raise ValueError("Missing transport-only call bridge/lifecycle hooks; review the companion before applying.")
    if "org.unityconnect.phone.permission.CONTROL_PHONE" not in manifest or '<package android:name="org.unityconnect.phone"' not in manifest:
        raise ValueError("Missing Unity Phone IPC permission or package visibility declaration.")
    plan = {control_path: control.encode(), service_path: service.encode(), manifest_path: manifest.encode()}
    plan[control_path] = (ROOT / "integration/CallControl.kt").read_bytes()
    plan[java / "org/unityconnect/companion/PhoneDialerBridge.kt"] = (ROOT / "integration/PhoneDialerBridge.kt").read_bytes()
    client = Path("org/unityconnect/phone/ipc/UnityPhoneClient.kt")
    plan[java / client] = (ROOT / "ipc/src/main/java" / client).read_bytes()
    for aidl in (ROOT / "ipc/src/main/aidl/org/unityconnect/phone/ipc").glob("*.aidl"):
        plan[target / "app/src/main/aidl/org/unityconnect/phone/ipc" / aidl.name] = aidl.read_bytes()
    return {path: content for path, content in plan.items() if not path.exists() or path.read_bytes() != content}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--companion-root", type=Path, default=ROOT.parent / "Unity_Android")
    parser.add_argument("--check", action="store_true", help="Report drift without modifying the companion")
    args = parser.parse_args()
    plan = planned_files(args.companion_root.resolve())
    if args.check:
        for path in plan:
            print(f"Needs update: {path}")
        if not plan:
            print("Companion adapter is current.")
        return int(bool(plan))
    # Every anchor and source is checked before the first destination is changed.
    for path, content in plan.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        with tempfile.NamedTemporaryFile(dir=path.parent, delete=False) as temporary:
            temporary.write(content)
            name = temporary.name
        try:
            os.replace(name, path)
        finally:
            Path(name).unlink(missing_ok=True)
        print(f"Updated: {path}")
    print("Companion adapter is current. Pairing and transport code are unchanged.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
