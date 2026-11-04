#!/usr/bin/env python3
"""Verify and package the APK and an explicitly allowlisted source archive."""
import argparse
import hashlib
import json
from datetime import datetime, timezone
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import xml.etree.ElementTree as ET
from zipfile import ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parents[1]


def validation_report(certificate):
    suites = []
    for path in sorted((ROOT / "app/build/test-results/testDebugUnitTest").glob("TEST-*.xml")):
        suite = ET.parse(path).getroot()
        suites.append({"name": suite.attrib["name"], **{key: int(suite.attrib.get(key, 0)) for key in ("tests", "failures", "errors", "skipped")}})
    if not suites or any(suite["failures"] or suite["errors"] or suite["skipped"] for suite in suites):
        raise ValueError("Run and pass the complete unit test suite before packaging the APK.")
    lint = {}
    for module in ("app", "ipc"):
        report = ET.parse(ROOT / module / "build/reports/lint-results-debug.xml").getroot()
        issues = [{"id": issue.attrib["id"], "severity": issue.attrib["severity"]} for issue in report.findall("issue")]
        if any(issue["severity"] in {"Error", "Fatal"} for issue in issues):
            raise ValueError(f"Resolve {module} lint errors before packaging.")
        lint[module] = {"errors": 0, "warnings": sum(issue["severity"] == "Warning" for issue in issues), "issues": issues}
    result = {"generatedAt": datetime.now(timezone.utc).isoformat(), "tests": sum(suite["tests"] for suite in suites),
              "suites": suites, "lint": lint, "apkSignatureVerified": True, "signerSha256": certificate,
              "zipAlignment16KiB": True, "nativeAlignment16KiB": True, "hardwareAcceptance": "pending"}
    (ROOT / "docs/validation-results.json").write_text(json.dumps(result, indent=2) + "\n")


def native_alignment(apk):
    with ZipFile(apk) as archive:
        for name in archive.namelist():
            if not re.match(r"lib/(arm64-v8a|x86_64)/.*\.so$", name):
                continue
            data = archive.read(name)
            if data[:6] != b"\x7fELF\x02\x01":
                raise ValueError(f"Unsupported ELF format: {name}")
            offset = struct.unpack_from("<Q", data, 32)[0]
            size, count = struct.unpack_from("<HH", data, 54)
            loads = [offset + index * size for index in range(count)
                     if struct.unpack_from("<I", data, offset + index * size)[0] == 1]
            if not loads or any(struct.unpack_from("<Q", data, header + 48)[0] < 16384 for header in loads):
                raise ValueError(f"Native library lacks 16 KiB alignment: {name}")
            print(f"16 KiB ELF alignment: {name}")


def build_tools():
    sdk = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if not sdk and (ROOT / "local.properties").exists():
        for line in (ROOT / "local.properties").read_text().splitlines():
            if line.startswith("sdk.dir="):
                sdk = line.split("=", 1)[1].replace("\\:", ":").replace("\\\\", "\\")
    if not sdk:
        raise ValueError("Set ANDROID_HOME or sdk.dir in local.properties.")
    candidates = sorted((Path(sdk) / "build-tools").glob("*"),
                        key=lambda p: tuple(int(n) for n in re.findall(r"\d+", p.name)), reverse=True)
    suffix = ".bat" if os.name == "nt" else ""
    for candidate in candidates:
        if (candidate / f"apksigner{suffix}").is_file():
            return candidate
    raise ValueError("Install Android SDK Build Tools 36.0.0 or newer.")


def source_archive(output):
    files = set()
    for folder in ("app/src", "ipc/src", "docs", "tools", "integration", "linux", "gradle/wrapper"):
        files.update(path for path in (ROOT / folder).rglob("*") if path.is_file())
    files.update(ROOT / name for name in (".gitignore", "README.md", "settings.gradle.kts", "build.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat", "app/build.gradle.kts", "ipc/build.gradle.kts"))
    with ZipFile(output, "w", ZIP_DEFLATED) as archive:
        for path in sorted(files):
            relative = path.relative_to(ROOT)
            if any(part in {"build", ".reference", ".git", ".gradle", "__pycache__"} for part in relative.parts):
                continue
            if path.is_symlink() or path.suffix.lower() in {".jks", ".keystore", ".pyc"}:
                raise ValueError(f"Unexpected source entry: {relative}")
            archive.write(path, relative.as_posix())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source-only", action="store_true", help="Package source without building/verifying an APK")
    args = parser.parse_args()
    dist = ROOT / "dist"
    dist.mkdir(exist_ok=True)
    outputs = []
    version = re.search(r'versionName\s*=\s*"([^"]+)"', (ROOT / "app/build.gradle.kts").read_text())[1]
    apk_name = f"Unity-Phone-{version}-debug.apk"
    if not args.source_only:
        apk = ROOT / "app/build/outputs/apk/debug/app-debug.apk"
        native_alignment(apk)
        sdk_tools = build_tools()
        subprocess.run([str(sdk_tools / ("zipalign.exe" if os.name == "nt" else "zipalign")), "-c", "-P", "16", "4", str(apk)], check=True)
        result = subprocess.run([str(sdk_tools / ("apksigner.bat" if os.name == "nt" else "apksigner")), "verify", "--print-certs", str(apk)], check=True, text=True, capture_output=True)
        certificates = set(re.findall(r"certificate SHA-256 digest: ([a-fA-F0-9]{64})", result.stdout))
        if len(certificates) != 1:
            raise ValueError("Cannot determine the verified APK signing certificate.")
        certificate = next(iter(certificates)).lower()
        validation_report(certificate)
        (dist / "signer.sha256").write_text(certificate + "\n")
        destination = dist / apk_name
        shutil.copyfile(apk, destination)
        outputs.append(destination)
    source = dist / "Unity-Phone-source.zip"
    source_archive(source)
    outputs.append(source)
    # Include any existing APK when creating a source-only refresh.
    existing = dist / apk_name
    if existing.exists() and existing not in outputs:
        outputs.insert(0, existing)
    (dist / "SHA256SUMS").write_text("".join(f"{hashlib.sha256(path.read_bytes()).hexdigest()}  {path.name}\n" for path in outputs))
    for path in outputs:
        print(path)


if __name__ == "__main__":
    main()
