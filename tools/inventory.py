#!/usr/bin/env python3
"""Build the bundled runtime license inventory from resolved, cached Maven POMs."""
import argparse
import csv
import os
from pathlib import Path
import shutil
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]


def licenses(cache, coordinate, seen=None):
    seen = set() if seen is None else seen
    if coordinate in seen or len(seen) >= 8:
        return [], []
    seen.add(coordinate)
    poms = sorted((cache / Path(*coordinate.split(":"))).glob("*/*.pom"))
    if not poms:
        return [], []
    pom = ET.parse(poms[0]).getroot()
    ns = {"m": "http://maven.apache.org/POM/4.0.0"}
    entries = pom.findall("m:licenses/m:license", ns)
    names = [entry.findtext("m:name", "", ns) for entry in entries]
    if any(names):
        return names, [entry.findtext("m:url", "", ns) for entry in entries]
    parent = pom.find("m:parent", ns)
    if parent is not None:
        parts = [parent.findtext(f"m:{name}", "", ns) for name in ("groupId", "artifactId", "version")]
        if all(parts):
            return licenses(cache, ":".join(parts), seen)
    return [], []


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--cache", type=Path, default=Path(os.environ.get("GRADLE_USER_HOME", Path.home() / ".gradle")) / "caches/modules-2/files-2.1")
    args = parser.parse_args()
    records = []
    for coordinate in (ROOT / "docs/runtime-dependencies.txt").read_text().splitlines():
        if len(coordinate.split(":")) != 3:
            continue
        names, urls = licenses(args.cache, coordinate)
        if coordinate.startswith("UnityPhone:"):
            names = ["Original project source; license not assigned"]
        elif not names and coordinate.startswith("androidx."):
            names, urls = ["Apache License 2.0 (AndroidX project)"], ["https://source.android.com/docs/setup/about/licenses"]
        records.append((coordinate, "; ".join(names) or "REVIEW: POM license metadata unavailable", "; ".join(urls)))
    output = ROOT / "docs/runtime-licenses.csv"
    with output.open("w", newline="", encoding="utf-8") as stream:
        writer = csv.writer(stream)
        writer.writerow(("dependency", "license", "source"))
        writer.writerows(records)
    shutil.copyfile(output, ROOT / "app/src/main/assets/licenses/runtime-licenses.csv")
    print(f"Inventoried {len(records)} runtime dependencies.")


if __name__ == "__main__":
    main()
