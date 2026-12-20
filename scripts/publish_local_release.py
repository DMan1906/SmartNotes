#!/usr/bin/env python3
"""
Smart Notes Local Release Builder & Direct GitHub Release Uploader (Variant 2).

Policy:
  - The permanent release keystore (`smartnotes-release.keystore`) stays ONLY on this local machine
    (git-ignored) and is NEVER uploaded to GitHub Secrets.
  - This script builds `:app:assembleGithubRelease` locally signed with `smartnotes-release.keystore`,
    verifies the APK binary integrity AND exact SHA-256 certificate digest via `apksigner`,
    and uploads `SmartNotes-v<version>-github.apk` directly to GitHub Releases.

Usage:
  python3 scripts/publish_local_release.py [--skip-tests] [--notes "Custom release notes"]
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP_GRADLE = ROOT / "apps" / "android-tablet" / "app" / "build.gradle.kts"
KEYSTORE_PROPS = ROOT / "apps" / "android-tablet" / "keystore.properties"
KEYSTORE_FILE = ROOT / "smartnotes-release.keystore"
APK_PATH = ROOT / "apps" / "android-tablet" / "app" / "build" / "outputs" / "apk" / "github" / "release" / "app-github-release.apk"

REPO = "DMan1906/SmartNotes"
EXPECTED_CERT_SHA256 = "e572293cf612e8b27d141e8edfb98fd05dd60dc9ee9658e71b1203fb0e8be07f"


def read_gradle_version() -> tuple[str, int]:
    text = APP_GRADLE.read_text(encoding="utf-8")
    m_name = re.search(r'versionName\s*=.*?"([0-9]+\.[0-9]+\.[0-9]+)"', text)
    m_code = re.search(r'versionCode\s*=.*?(\d+)', text)
    if not m_name or not m_code:
        raise RuntimeError(f"Could not parse versionName / versionCode from {APP_GRADLE}")
    return m_name.group(1), int(m_code.group(1))


def find_apksigner() -> Path:
    sdk = Path(os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT") or Path.home() / "Android" / "Sdk")
    bt_dir = sdk / "build-tools"
    if bt_dir.is_dir():
        candidates = sorted(bt_dir.glob("*/apksigner"), reverse=True)
        if candidates:
            return candidates[0]
    raise FileNotFoundError(f"apksigner not found under {bt_dir}")


def get_github_token() -> str:
    env_tok = os.environ.get("GITHUB_TOKEN", "").strip()
    if env_tok:
        return env_tok
    proc = subprocess.run(
        ["git", "credential", "fill"],
        input="protocol=https\nhost=github.com\n\n",
        text=True,
        capture_output=True,
        check=True,
    )
    for line in proc.stdout.splitlines():
        if line.startswith("password="):
            tok = line.split("=", 1)[1].strip()
            if tok:
                return tok
    raise RuntimeError("No GitHub token found in GITHUB_TOKEN or git credential helper.")


def verify_apk_signed_with_permanent_key(apk: Path) -> None:
    if not apk.is_file():
        raise FileNotFoundError(f"Release APK not found: {apk}")
    size = apk.stat().st_size
    if size < 1_000_000:
        raise RuntimeError(f"APK too small ({size} bytes)")
    with apk.open("rb") as f:
        magic = f.read(4)
    if magic != b"PK\x03\x04":
        raise RuntimeError(f"APK ZIP magic mismatch: {magic!r}")

    apksigner = find_apksigner()
    proc = subprocess.run(
        [str(apksigner), "verify", "--print-certs", str(apk)],
        text=True,
        capture_output=True,
        check=True,
    )
    m = re.search(r"SHA-256 digest:\s*([0-9a-fA-F]{64})", proc.stdout)
    if not m:
        raise RuntimeError(f"Could not extract SHA-256 digest from apksigner output:\n{proc.stdout}")
    actual_sha = m.group(1).lower()
    if actual_sha != EXPECTED_CERT_SHA256:
        raise RuntimeError(
            f"REFUSING TO PUBLISH: APK certificate SHA-256 mismatch!\n"
            f"  Expected (permanent Smart Notes keystore): {EXPECTED_CERT_SHA256}\n"
            f"  Actual:                                    {actual_sha}"
        )
    print(f"  ✓ APK verified ({size / (1024 * 1024):.1f} MB, ZIP OK, permanent cert SHA-256 OK)")


def gh_api(method: str, url: str, token: str, payload: dict | None = None) -> dict:
    data = json.dumps(payload).encode("utf-8") if payload is not None else None
    req = urllib.request.Request(
        url,
        data=data,
        method=method,
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "SmartNotes-Local-Release-Publisher",
            **({"Content-Type": "application/json"} if data is not None else {}),
        },
    )
    with urllib.request.urlopen(req) as resp:
        body = resp.read().decode("utf-8")
        return json.loads(body) if body else {}


def ensure_release(tag: str, version_name: str, version_code: int, notes: str | None, token: str) -> dict:
    by_tag_url = f"https://api.github.com/repos/{REPO}/releases/tags/{urllib.parse.quote(tag)}"
    try:
        rel = gh_api("GET", by_tag_url, token)
        print(f"  ✓ Found existing GitHub Release {tag} (id={rel['id']})")
        return rel
    except urllib.error.HTTPError as e:
        if e.code != 404:
            raise

    body = notes or (
        f"Smart Notes {tag} (`versionCode={version_code}`) — semnat local cu certificatul permanent "
        f"`Smart Notes` (`SHA-256: {EXPECTED_CERT_SHA256[:16]}...`) pentru actualizări automate compatibile pe Android / HyperOS."
    )
    create_url = f"https://api.github.com/repos/{REPO}/releases"
    rel = gh_api(
        "POST",
        create_url,
        token,
        {
            "tag_name": tag,
            "target_commitish": "main",
            "name": f"Smart Notes {tag}",
            "body": body,
            "draft": False,
            "prerelease": False,
            "make_latest": "true",
        },
    )
    print(f"  ✓ Created GitHub Release {tag} (id={rel['id']})")
    return rel


def upload_apk_asset(release: dict, apk: Path, asset_name: str, token: str) -> str:
    # Remove existing asset with same name (or any stale .apk on this release)
    for asset in release.get("assets", []):
        if asset["name"] == asset_name or asset["name"].endswith(".apk"):
            del_url = f"https://api.github.com/repos/{REPO}/releases/assets/{asset['id']}"
            gh_api("DELETE", del_url, token)
            print(f"  ✓ Deleted previous asset {asset['name']} (id={asset['id']})")

    upload_url = f"https://uploads.github.com/repos/{REPO}/releases/{release['id']}/assets?name={urllib.parse.quote(asset_name)}"
    apk_bytes = apk.read_bytes()
    req = urllib.request.Request(
        upload_url,
        data=apk_bytes,
        method="POST",
        headers={
            "Authorization": f"Bearer {token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "SmartNotes-Local-Release-Publisher",
            "Content-Type": "application/vnd.android.package-archive",
            "Content-Length": str(len(apk_bytes)),
        },
    )
    with urllib.request.urlopen(req, timeout=300) as resp:
        res = json.loads(resp.read().decode("utf-8"))
        return res["browser_download_url"]


def main() -> None:
    parser = argparse.ArgumentParser(description="Build locally signed Smart Notes APK & publish to GitHub Releases")
    parser.add_argument("--skip-tests", action="store_true", help="Skip Gradle unit tests (only assembleGithubRelease)")
    parser.add_argument("--skip-build", action="store_true", help="Skip Gradle build and upload existing APK")
    parser.add_argument("--notes", type=str, default=None, help="Optional release notes markdown")
    args = parser.parse_args()

    if not KEYSTORE_FILE.is_file() or not KEYSTORE_PROPS.is_file():
        raise SystemExit(
            f"ERROR: Local permanent keystore files missing!\n"
            f"  Expected: {KEYSTORE_FILE}\n"
            f"  Expected: {KEYSTORE_PROPS}"
        )

    version_name, version_code = read_gradle_version()
    tag = f"v{version_name}"
    asset_name = f"SmartNotes-{tag}-github.apk"
    print(f"[LocalRelease] Publishing Smart Notes {tag} (versionCode={version_code})...")

    if not args.skip_build:
        gradle_tasks = [":app:assembleGithubRelease"]
        if not args.skip_tests:
            gradle_tasks = [":core-engine:test", ":app:testGithubDebugUnitTest"] + gradle_tasks
        print(f"[LocalRelease] Running gradle {' '.join(gradle_tasks)}...")
        subprocess.run(
            ["gradle", "-p", str(ROOT / "apps" / "android-tablet")] + gradle_tasks,
            check=True,
        )

    verify_apk_signed_with_permanent_key(APK_PATH)

    token = get_github_token()
    release = ensure_release(tag, version_name, version_code, args.notes, token)
    download_url = upload_apk_asset(release, APK_PATH, asset_name, token)
    print(f"[LocalRelease] SUCCESS! Published {asset_name}")
    print(f"  Release page: https://github.com/{REPO}/releases/tag/{tag}")
    print(f"  Direct APK:   {download_url}")


if __name__ == "__main__":
    main()
