#!/usr/bin/env python3
"""Build the GitAPK catalog from GitHub releases and F-Droid repositories."""

import hashlib
import json
import os
import urllib.parse
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
SOURCES = ROOT / "catalog" / "sources.json"
REPOSITORIES = ROOT / "catalog" / "repositories.json"
APPS = ROOT / "catalog" / "apps"
CATALOG = ROOT / "catalog" / "catalog.json"
GITHUB_API = "https://api.github.com/repos/{}"
GITHUB_TOKEN = os.environ.get("GITHUB_TOKEN", "")


def github_headers():
    headers = {"Accept": "application/vnd.github+json", "User-Agent": "GitAPK-Catalog"}
    if GITHUB_TOKEN:
        headers["Authorization"] = f"Bearer {GITHUB_TOKEN}"
    return headers


def get_json(url):
    request = urllib.request.Request(url, headers=github_headers())
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)


def download_hash(url):
    request = urllib.request.Request(url, headers={"User-Agent": "GitAPK-Catalog"})
    digest = hashlib.sha256()
    with urllib.request.urlopen(request, timeout=120) as response:
        while True:
            chunk = response.read(1024 * 1024)
            if not chunk:
                break
            digest.update(chunk)
    return digest.hexdigest()


def github_icon_url(repository):
    """Find a real raster launcher icon in the upstream repository."""
    try:
        repo = get_json(GITHUB_API.format(repository))
        branch = repo.get("default_branch") or "main"
        tree_url = GITHUB_API.format(repository) + "/git/trees/" + urllib.parse.quote(branch, safe="") + "?recursive=1"
        tree = get_json(tree_url)
        candidates = []
        for item in tree.get("tree", []):
            path = item.get("path", "")
            lower = path.lower()
            if item.get("type") != "blob" or not lower.endswith((".png", ".webp", ".jpg", ".jpeg")):
                continue
            filename = lower.rsplit("/", 1)[-1]
            if not any(token in filename for token in ("ic_launcher", "launcher_icon", "app_icon", "icon")):
                continue
            if any(part in lower for part in ("/test/", "/tests/", "/example/", "/preview/")):
                continue
            score = 0
            if "/mipmap-xxxhdpi/" in lower:
                score += 100
            elif "/mipmap-xxhdpi/" in lower:
                score += 90
            elif "/mipmap-xhdpi/" in lower:
                score += 80
            elif "/mipmap-hdpi/" in lower:
                score += 70
            elif "/mipmap-mdpi/" in lower:
                score += 60
            if "ic_launcher" in filename:
                score += 30
            if filename.endswith(".png"):
                score += 5
            candidates.append((score, path))
        if not candidates:
            return ""
        candidates.sort(reverse=True)
        path = urllib.parse.quote(candidates[0][1], safe="/")
        return f"https://raw.githubusercontent.com/{repository}/{urllib.parse.quote(branch, safe='')}/{path}"
    except Exception as exc:
        print(f"Icon lookup skipped for {repository}: {exc}")
        return ""


def github_apps(sources):
    apps = []
    for source in sources:
        try:
            release = get_json(GITHUB_API.format(source["repository"]) + "/releases/latest")
            assets = [a for a in release.get("assets", []) if a.get("name", "").lower().endswith(".apk")]
            if not assets:
                print(f"Skipping {source['name']}: latest release has no APK")
                continue
            assets.sort(key=lambda a: ("universal" not in a["name"].lower(), a["name"].lower()))
            asset = assets[0]
            apk_url = asset["browser_download_url"]
            app = {
                "id": source["id"], "name": source["name"], "summary": source["summary"],
                "description": source["summary"], "category": source["category"], "license": source["license"],
                "version": release.get("tag_name") or release.get("name") or "unknown",
                "apk": apk_url, "sha256": download_hash(apk_url),
                "repository": "https://github.com/" + source["repository"],
                "release": release.get("html_url", ""), "sourceType": "github",
                "iconUrl": github_icon_url(source["repository"])
            }
            (APPS / f"{source['id']}.json").write_text(json.dumps(app, indent=2) + "\n", encoding="utf-8")
            apps.append(app)
            print(f"Added {source['name']} {app['version']}")
        except Exception as exc:
            print(f"Skipping {source['name']}: {exc}")
    return apps


def fdroid_icon_url(repo, package):
    """Read the localized icon path supplied by an F-Droid v2 index."""
    package_metadata = package.get("metadata", package)
    icon = package_metadata.get("icon")
    if isinstance(icon, dict):
        icon = icon.get("en-US") or icon.get("en") or next(iter(icon.values()), None)
    if isinstance(icon, dict):
        icon = icon.get("name")
    if not isinstance(icon, str) or not icon:
        return ""
    if icon.startswith(("https://", "http://")):
        return icon
    return repo["url"].rstrip("/") + "/" + icon.lstrip("/")


def fdroid_apps(repositories):
    apps = []
    for repo in repositories:
        if not repo.get("enabled", True) or repo.get("type") != "fdroid":
            continue
        try:
            index = get_json(repo["index"])
            packages = index.get("packages", {})
            imported = 0
            for package_id, metadata in packages.items():
                versions = metadata.get("versions", {})
                if not versions:
                    continue
                latest = max(versions.values(), key=lambda item: item.get("versionCode", 0))
                apk_name = latest.get("apkName")
                if not apk_name:
                    continue
                apk_url = repo["url"].rstrip("/") + "/" + apk_name
                app = {
                    "id": package_id,
                    "name": metadata.get("name") or package_id,
                    "summary": metadata.get("summary") or "F-Droid application",
                    "description": metadata.get("description") or metadata.get("summary") or "F-Droid application",
                    "category": (metadata.get("categories") or ["Other"])[0],
                    "license": metadata.get("license") or "Unknown",
                    "version": latest.get("versionName") or str(latest.get("versionCode", "unknown")),
                    "versionCode": latest.get("versionCode"),
                    "apk": apk_url,
                    "sha256": latest.get("hash", ""),
                    "repository": repo["url"],
                    "sourceType": "fdroid",
                    "sourceRepository": repo["id"],
                    "iconUrl": fdroid_icon_url(repo, metadata)
                }
                filename = f"fdroid-{repo['id']}-{package_id}.json".replace("/", "-")
                (APPS / filename).write_text(json.dumps(app, indent=2) + "\n", encoding="utf-8")
                apps.append(app)
                imported += 1
            print(f"Imported {imported} package(s) from {repo['name']}")
        except Exception as exc:
            print(f"Skipping {repo['name']}: {exc}")
    return apps


def main():
    APPS.mkdir(parents=True, exist_ok=True)
    sources = json.loads(SOURCES.read_text(encoding="utf-8"))["sources"]
    repositories = json.loads(REPOSITORIES.read_text(encoding="utf-8"))["repositories"]
    apps = github_apps(sources)
    apps.extend(fdroid_apps(repositories))
    catalog = {
        "schemaVersion": 1,
        "generatedAt": datetime.now(timezone.utc).isoformat(),
        "apps": sorted(apps, key=lambda item: (item["name"].lower(), item["id"]))
    }
    CATALOG.write_text(json.dumps(catalog, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote catalog with {len(apps)} app(s)")


if __name__ == "__main__":
    main()
