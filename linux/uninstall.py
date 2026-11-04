#!/usr/bin/env python3
"""Remove only Phone frontend files; preserve Unity, pairing and Android data."""
import argparse
from pathlib import Path
parser=argparse.ArgumentParser(description=__doc__);parser.add_argument('--prefix',type=Path,default=Path.home()/'.local');args=parser.parse_args()
for name in ['bin/unity-phone','share/unity-phone/unity_phone.py','share/doc/unity-phone/README.md','share/applications/org.unityconnect.Unity.Phone.desktop','share/icons/hicolor/scalable/apps/org.unityconnect.Unity.Phone.svg','share/icons/hicolor/symbolic/apps/org.unityconnect.Unity.Phone-symbolic.svg']:
    (args.prefix/name).unlink(missing_ok=True)
if args.prefix==Path.home()/'.local':(Path.home()/'.config/autostart/org.unityconnect.Unity.Phone.desktop').unlink(missing_ok=True)
print('Unity Phone frontend removed; Unity and pairing are preserved.')
