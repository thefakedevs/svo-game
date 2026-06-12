#!/usr/bin/env python3
"""
Build and deploy SVO artifacts to LifeHosting/Pterodactyl servers.

Auth options, in priority order:
  1. LIFEHOSTING_API_KEY - Pterodactyl client API key (recommended).
  2. LIFEHOSTING_COOKIE - raw Cookie header copied from an authenticated browser.
  3. Playwright browser session - opens a real browser for Cloudflare/login.

Credentials are intentionally not hardcoded. Use environment variables:
  LIFEHOSTING_LOGIN
  LIFEHOSTING_PASSWORD
"""

from __future__ import annotations

import argparse
import getpass
import json
import mimetypes
import os
import platform
import subprocess
import sys
import time
from dataclasses import dataclass
from datetime import datetime
from pathlib import Path
from typing import Iterable
from urllib.parse import unquote

import requests


PANEL_URL = "https://panel.lifehosting.pro"
ROOT = Path(__file__).resolve().parents[1]
ARTIFACTS_DIR = ROOT / "build" / "artifacts"
STATE_FILE = ROOT / ".lifehosting-deploy-state.json"
PLAYWRIGHT_PROFILE = ROOT / ".lifehosting-browser-profile"


@dataclass(frozen=True)
class UploadRule:
    local_glob: str
    remote_glob: str
    remote_name: str | None = None


@dataclass(frozen=True)
class ServerTarget:
    label: str
    server_id: str
    directory: str
    uploads: tuple[UploadRule, ...]


TARGETS: tuple[ServerTarget, ...] = (
    ServerTarget(
        label="Event Games",
        server_id="77d24680",
        directory="/mods",
        uploads=(
            UploadRule("svocraft-*.jar", "svocraft-*.jar"),
            UploadRule("svoruntime-*.jar", "svoruntime-*.jar"),
        ),
    ),
    ServerTarget(
        label="Proxy",
        server_id="6d555f98",
        directory="/plugins",
        uploads=(
            UploadRule("velocityPlugin-*.jar", "velocityPlugin-*.jar"),
        ),
    ),
    ServerTarget(
        label="Lobby",
        server_id="b6d90337",
        directory="/mods",
        uploads=(
            UploadRule("duel_pit-*.jar", "duel_pit-*.jar"),
            UploadRule("svocraft-*.jar", "svocraft-*.jar"),
            UploadRule("svoruntime-*.jar", "svoruntime-*.jar"),
        ),
    ),
)


class DeployError(RuntimeError):
    pass


def parse_args() -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Build and deploy SVO jars to LifeHosting.")
    parser.add_argument("--skip-build", action="store_true", help="Do not run gradlew clean build.")
    parser.add_argument("--dry-run", action="store_true", help="Show actions without renaming/uploading.")
    parser.add_argument(
        "--targets",
        nargs="+",
        choices=["event", "proxy", "lobby"],
        default=["event", "proxy", "lobby"],
        help="Subset of targets to deploy.",
    )
    parser.add_argument(
        "--config",
        type=Path,
        help="Optional JSON config overriding target directories/globs.",
    )
    parser.add_argument(
        "--save-password",
        action="store_true",
        help="Persist interactively entered password in the gitignored state file.",
    )
    return parser.parse_args()


def run_build() -> None:
    gradlew = ROOT / ("gradlew.bat" if platform.system().lower().startswith("win") else "gradlew")
    cmd = [str(gradlew), "clean", "build"]
    print(f"==> Running: {' '.join(cmd)}")
    subprocess.run(cmd, cwd=ROOT, check=True)


def load_targets(config_path: Path | None, selected: Iterable[str]) -> list[ServerTarget]:
    target_map = {
        "event": TARGETS[0],
        "proxy": TARGETS[1],
        "lobby": TARGETS[2],
    }
    targets = [target_map[key] for key in selected]
    if config_path is None:
        return targets

    raw = json.loads(config_path.read_text(encoding="utf-8"))
    by_label = {target.label: target for target in targets}
    overridden: list[ServerTarget] = []
    for item in raw.get("targets", []):
        label = item["label"]
        if label not in by_label:
            continue
        uploads = tuple(
            UploadRule(
                local_glob=upload["local_glob"],
                remote_glob=upload["remote_glob"],
                remote_name=upload.get("remote_name"),
            )
            for upload in item["uploads"]
        )
        overridden.append(
            ServerTarget(
                label=label,
                server_id=item.get("server_id", by_label[label].server_id),
                directory=item.get("directory", by_label[label].directory),
                uploads=uploads,
            )
        )
    return overridden or targets


def pick_artifact(local_glob: str) -> Path:
    candidates = [
        path
        for path in ARTIFACTS_DIR.glob(local_glob)
        if path.is_file() and "-sources" not in path.name and not path.name.endswith(".bak")
    ]
    if not candidates:
        raise DeployError(f"No artifact found in {ARTIFACTS_DIR} matching {local_glob!r}")
    return max(candidates, key=lambda path: path.stat().st_mtime)


def cookie_header_to_dict(header: str) -> dict[str, str]:
    cookies: dict[str, str] = {}
    for part in header.split(";"):
        if "=" not in part:
            continue
        key, value = part.split("=", 1)
        cookies[key.strip()] = value.strip()
    return cookies


def load_state() -> dict:
    if not STATE_FILE.exists():
        return {}
    try:
        return json.loads(STATE_FILE.read_text(encoding="utf-8"))
    except Exception as exc:
        raise DeployError(f"Failed to read {STATE_FILE}: {exc}") from exc


def save_state(state: dict) -> None:
    tmp = STATE_FILE.with_suffix(".tmp")
    tmp.write_text(json.dumps(state, ensure_ascii=False, indent=2), encoding="utf-8")
    tmp.replace(STATE_FILE)


def apply_state_cookies(session: requests.Session, state: dict) -> None:
    cookies = state.get("cookies") or []
    for cookie in cookies:
        name = cookie.get("name")
        value = cookie.get("value")
        if not name or value is None:
            continue
        session.cookies.set(
            name,
            value,
            domain=(cookie.get("domain") or "panel.lifehosting.pro").lstrip("."),
            path=cookie.get("path") or "/",
        )


def update_state_cookies(state: dict, cookies: list[dict]) -> None:
    state["cookies"] = [
        {
            "name": cookie["name"],
            "value": cookie["value"],
            "domain": cookie.get("domain", "panel.lifehosting.pro"),
            "path": cookie.get("path", "/"),
            "expires": cookie.get("expires"),
            "httpOnly": cookie.get("httpOnly"),
            "secure": cookie.get("secure"),
            "sameSite": cookie.get("sameSite"),
        }
        for cookie in cookies
        if cookie.get("name") and cookie.get("value") is not None
    ]


def apply_csrf_header(session: requests.Session) -> None:
    xsrf = session.cookies.get("XSRF-TOKEN")
    if xsrf:
        session.headers["X-XSRF-TOKEN"] = unquote(xsrf)


def make_session(save_password: bool) -> requests.Session:
    state = load_state()
    session = requests.Session()
    session.headers.update(
        {
            "Accept": "application/json",
            "Origin": PANEL_URL,
            "Referer": f"{PANEL_URL}/",
            "User-Agent": (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                "AppleWebKit/537.36 (KHTML, like Gecko) "
                "Chrome/125.0 Safari/537.36"
            ),
        }
    )

    api_key = os.environ.get("LIFEHOSTING_API_KEY")
    if api_key:
        state["api_key_present"] = True
        save_state(state)
        session.headers["Authorization"] = f"Bearer {api_key}"
        return session

    cookie_header = os.environ.get("LIFEHOSTING_COOKIE")
    if cookie_header:
        for key, value in cookie_header_to_dict(cookie_header).items():
            session.cookies.set(key, value, domain="panel.lifehosting.pro")
        apply_csrf_header(session)
        return session

    apply_state_cookies(session, state)
    apply_csrf_header(session)
    if session.cookies:
        return session

    return make_browser_session(session, state, save_password)


def make_browser_session(session: requests.Session, state: dict, save_password: bool) -> requests.Session:
    try:
        from playwright.sync_api import TimeoutError as PlaywrightTimeoutError
        from playwright.sync_api import sync_playwright
    except ImportError as exc:
        raise DeployError(
            "Playwright is required when LIFEHOSTING_API_KEY/LIFEHOSTING_COOKIE are not set. "
            "Install it with: pip install playwright && python -m playwright install chromium"
        ) from exc

    login = os.environ.get("LIFEHOSTING_LOGIN") or state.get("login") or input("LifeHosting login: ").strip()
    password = (
        os.environ.get("LIFEHOSTING_PASSWORD")
        or state.get("password")
        or getpass.getpass("LifeHosting password: ")
    )
    state["login"] = login
    if save_password:
        state["password"] = password
    else:
        state.pop("password", None)

    with sync_playwright() as playwright:
        context = playwright.chromium.launch_persistent_context(
            user_data_dir=str(PLAYWRIGHT_PROFILE),
            headless=False,
        )
        page = context.new_page()
        page.goto(f"{PANEL_URL}/auth/login", wait_until="domcontentloaded")

        try:
            user = page.locator('input[name="user"], input[name="email"], input[type="email"]').first
            passwd = page.locator('input[name="password"], input[type="password"]').first
            if user.is_visible(timeout=8000):
                user.fill(login)
                passwd.fill(password)
                page.locator('button[type="submit"], button:has-text("Login"), button:has-text("Войти")').first.click()
        except PlaywrightTimeoutError:
            pass

        print("If Cloudflare, 2FA, or login is still visible, finish it in the opened browser.")
        input("Press Enter after the panel is logged in and the server list/dashboard is visible...")

        browser_cookies = context.cookies(PANEL_URL)
        update_state_cookies(state, browser_cookies)
        save_state(state)

        for cookie in browser_cookies:
            session.cookies.set(
                cookie["name"],
                cookie["value"],
                domain=cookie.get("domain", "panel.lifehosting.pro").lstrip("."),
                path=cookie.get("path", "/"),
            )
        context.close()

    apply_csrf_header(session)
    return session


def api_request(session: requests.Session, method: str, path: str, **kwargs) -> requests.Response:
    url = f"{PANEL_URL}{path}"
    response = session.request(method, url, timeout=60, **kwargs)
    if response.status_code >= 400:
        body = response.text[:1000].replace("\n", " ")
        raise DeployError(f"{method} {path} failed: HTTP {response.status_code}: {body}")
    return response


def list_files(session: requests.Session, server_id: str, directory: str) -> list[dict]:
    response = api_request(
        session,
        "GET",
        f"/api/client/servers/{server_id}/files/list",
        params={"directory": directory},
    )
    data = response.json()
    return [item["attributes"] for item in data.get("data", [])]


def glob_match(name: str, pattern: str) -> bool:
    return Path(name).match(pattern)


def backup_remote_matches(
    session: requests.Session,
    target: ServerTarget,
    remote_glob: str,
    stamp: str,
    dry_run: bool,
) -> None:
    files = list_files(session, target.server_id, target.directory)
    matches = [
        item["name"]
        for item in files
        if item.get("is_file", False)
        and glob_match(item["name"], remote_glob)
        and not item["name"].endswith(".bak")
    ]
    if not matches:
        return

    renames = [{"from": name, "to": f"{name}.{stamp}.bak"} for name in matches]
    print(f"  backup {target.label}: {', '.join(name for name in matches)}")
    if dry_run:
        return
    api_request(
        session,
        "PUT",
        f"/api/client/servers/{target.server_id}/files/rename",
        json={"root": target.directory, "files": renames},
    )


def upload_file(
    session: requests.Session,
    target: ServerTarget,
    artifact: Path,
    remote_name: str | None,
    dry_run: bool,
) -> None:
    upload_name = remote_name or artifact.name
    print(f"  upload {artifact.name} -> {target.label}:{target.directory}/{upload_name}")
    if dry_run:
        return

    response = api_request(
        session,
        "GET",
        f"/api/client/servers/{target.server_id}/files/upload",
    )
    upload_url = response.json()["attributes"]["url"]
    mime = mimetypes.guess_type(artifact.name)[0] or "application/octet-stream"
    with artifact.open("rb") as handle:
        files = {"files": (upload_name, handle, mime)}
        upload_response = requests.post(
            upload_url,
            data={"directory": target.directory},
            files=files,
            timeout=300,
            headers={"Accept": "application/json"},
        )
    if upload_response.status_code >= 400:
        body = upload_response.text[:1000].replace("\n", " ")
        raise DeployError(f"Upload failed for {artifact.name}: HTTP {upload_response.status_code}: {body}")


def deploy_target(session: requests.Session, target: ServerTarget, stamp: str, dry_run: bool) -> None:
    print(f"==> Deploying {target.label} ({target.server_id})")
    for upload in target.uploads:
        artifact = pick_artifact(upload.local_glob)
        backup_remote_matches(session, target, upload.remote_glob, stamp, dry_run)
        upload_file(session, target, artifact, upload.remote_name, dry_run)


def main() -> int:
    args = parse_args()
    targets = load_targets(args.config, args.targets)

    try:
        if not args.skip_build:
            run_build()

        session = make_session(save_password=args.save_password)
        stamp = datetime.now().strftime("%Y%m%d_%H%M%S")
        for target in targets:
            deploy_target(session, target, stamp, args.dry_run)
        print("==> Deploy complete")
        return 0
    except (subprocess.CalledProcessError, DeployError, requests.RequestException) as exc:
        print(f"ERROR: {exc}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
