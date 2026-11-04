#!/usr/bin/env python3
"""Install the native Phone frontend beside an installed, matching Unity bridge."""
from pathlib import Path
import argparse
import subprocess
import sys
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument('--unity-linux-root',type=Path,default=Path(__file__).resolve().parents[2]/'Unity_Linux')
args, install_args=parser.parse_known_args()
root=args.unity_linux_root.resolve()
if not (root/'scripts/install.py').is_file():
    raise SystemExit('Build the matching Unity Linux bridge and pass --unity-linux-root /path/to/Unity_Linux.')
raise SystemExit(subprocess.call([sys.executable,str(root/'scripts/install.py'),*install_args,'--component','phone','--phone-source',str(Path(__file__).resolve().parent)]))
