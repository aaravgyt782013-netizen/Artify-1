#!/usr/bin/env python3
"""Artify daily YouTube catalog ingest (yt-dlp).

Runs yt-dlp (metadata only, never downloads media) against the sources listed
in sources.txt, extracts every song's metadata (id, title, artist, duration,
artwork) and merges it into the catalogs under website/public/catalog/:

  new-songs.json               newest finds across all sources (the app's
                               "New on Artify" shelf reads this)
  all-songs.json               rolling archive of everything ever tracked
  channels/<slug>.json         FULL per-source archive - this is how Artify
                               ends up with each and every song of a channel

Incremental: state.json remembers already-ingested videoIds so each run only
adds genuinely NEW uploads. The workflow commits the updated catalogs when
they changed; Vercel serves them from /catalog/....

Reliability rules (v2):
  - A missing duration NEVER permanently skips a video (the old behavior made
    the catalog fill with nothing: flat search/channel entries often carry no
    duration). Unknown-duration items are kept and simply re-checked later.
  - Every source is retried once on empty results.
  - A run that collects ZERO rows exits with code 2 so CI fails loudly
    instead of silently "succeeding" with an empty catalog forever.
  - last-run.json records per-source row counts and yt-dlp errors.
"""

import hashlib
import json
import os
import re
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCES_FILE = ROOT / ".github" / "ingest" / "sources.txt"
STATE_FILE = ROOT / ".github" / "ingest" / "state.json"
LAST_RUN_FILE = ROOT / ".github" / "ingest" / "last-run.json"
CATALOG_DIR = ROOT / "website" / "public" / "catalog"
NEW_SONGS_FILE = CATALOG_DIR / "new-songs.json"
ALL_SONGS_FILE = CATALOG_DIR / "all-songs.json"
CHANNELS_DIR = CATALOG_DIR / "channels"

CATALOG_MAX = 150            # newest entries kept in the "New on Artify" shelf
ALL_SONGS_MAX = 5000         # rolling archive of everything tracked
CHANNEL_ARCHIVE_MAX = 20000  # full per-channel archive ("every song")
SEEN_MAX = 100000            # rolling memory of already-ingested videoIds
MIN_DURATION = 60            # skip obvious shorts / snippets (when known)
MAX_DURATION = 1800          # skip streams and full albums as single items
PER_SOURCE_NEW_CAP = 50      # max fresh items one source may add to new-songs
PER_SOURCE_ALL_CAP = 500     # max fresh items one source may add to all-songs
CHANNEL_DEFAULT_BOUND = 5000 # default --playlist-items bound for channel URLs
SOURCE_TIMEOUT = 1200        # seconds per source (big channels need minutes)

FIELDS = "{id}\t{title}\t{duration}\t{channel}"


def load_json(path: Path, default):
    try:
        with open(path, encoding="utf-8") as fh:
            return json.load(fh)
    except (OSError, ValueError):
        return default


def save_json(path: Path, data) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    with open(path, "w", encoding="utf-8") as fh:
        json.dump(data, fh, ensure_ascii=False, indent=2, sort_keys=True)
        fh.write("\n")


def source_kind(source: str) -> str:
    if "/@" in source or "/channel/" in source or "/c/" in source or "/user/" in source:
        return "channel"
    if "playlist?list=" in source or source.startswith("PL") or source.startswith("UU"):
        return "playlist"
    return "search"


def source_slug(source: str) -> str:
    """Stable filesystem-safe slug for a source line."""
    base = re.sub(r"[^A-Za-z0-9]+", "-", source).strip("-").lower()
    base = base[:48].strip("-") or "source"
    digest = hashlib.sha1(source.encode("utf-8")).hexdigest()[:8]
    return f"{base}-{digest}"


def parse_source(line: str) -> tuple[str, str | None]:
    """'url | 1-2000' -> (url, '1-2000'); bare url -> (url, None)."""
    if "|" in line:
        url, bound = line.split("|", 1)
        bound = bound.strip()
        return url.strip(), bound or None
    return line, None


def read_sources() -> list[dict]:
    sources = []
    for line in SOURCES_FILE.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            url, bound = parse_source(line)
            kind = source_kind(url)
            if kind == "channel" and bound is None:
                bound = f"1-{CHANNEL_DEFAULT_BOUND}"
            sources.append({"url": url, "bound": bound, "kind": kind})
    return sources


def extract_rows(source: dict) -> tuple[list[dict], str]:
    """Flat metadata extraction for one source; returns (rows, error_excerpt)."""
    cmd = [
        "yt-dlp",
        "--flat-playlist",
        "--ignore-no-formats-error",
        "--quiet",
        "--no-warnings",
        "--sleep-requests", "1",
        "--retries", "3",
        "--print", FIELDS,
    ]
    if source["bound"]:
        cmd += ["--playlist-items", source["bound"]]
    if os.environ.get("YTDLP_COOKIES", "").strip():
        cookie_file = "/tmp/artify-ytdlp-cookies.txt"
        try:
            with open(cookie_file, "w", encoding="utf-8", newline="\n") as fh:
                fh.write(os.environ["YTDLP_COOKIES"])
            cmd += ["--cookies", cookie_file]
        except OSError:
            pass
    cmd += ["--", source["url"]]
    error_excerpt = ""
    for attempt in (1, 2):  # one retry on empty results
        try:
            output = subprocess.run(
                cmd, capture_output=True, text=True, timeout=SOURCE_TIMEOUT, check=False
            )
        except subprocess.TimeoutExpired:
            return [], f"timeout after {SOURCE_TIMEOUT}s"
        if output.returncode != 0 and output.stderr.strip():
            error_excerpt = output.stderr.strip().splitlines()[-1][:300]
        rows = []
        for line in output.stdout.splitlines():
            parts = line.split("\t")
            if len(parts) != 4:
                continue
            video_id, title, duration, channel = parts
            try:
                duration_seconds = int(float(duration)) if duration not in ("NA", "") else None
            except ValueError:
                duration_seconds = None
            rows.append({
                "id": video_id.strip(),
                "title": title.strip(),
                "duration": duration_seconds,
                "channel": channel.strip(),
            })
        if rows or output.returncode == 0:
            return rows, error_excerpt
        print(f"attempt {attempt}: {source['url']} returned nothing ({error_excerpt})", file=sys.stderr)
    return [], error_excerpt


def split_artist(title: str, channel: str) -> tuple[str, str]:
    """'Artist - Song Title' is YouTube's dominant music convention."""
    if " - " in title:
        artist, song = title.split(" - ", 1)
        artist, song = artist.strip(), song.strip()
        if artist and song:
            return artist[:120], song[:200]
    return (channel or "Unknown artist")[:120], title[:200]


def make_item(video_id: str, title: str, duration, channel: str, source_url: str, now: str) -> dict:
    artist, song = split_artist(title, channel)
    return {
        "id": video_id,
        "title": song,
        "artist": artist,
        "duration_seconds": duration,
        "artwork": f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg",
        "source": source_url,
        "added_at": now,
    }


def main() -> int:
    sources = read_sources()
    diagnostics = {
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "yt_dlp_version": "",
        "cookies_used": bool(os.environ.get("YTDLP_COOKIES", "").strip()),
        "sources": [],
        "totals": {"rows": 0, "added": 0},
    }
    try:
        version = subprocess.run(
            ["yt-dlp", "--version"], capture_output=True, text=True, timeout=60
        )
        diagnostics["yt_dlp_version"] = version.stdout.strip()
    except (OSError, subprocess.TimeoutExpired):
        pass

    if not sources:
        print("no sources configured; nothing to do")
        save_json(LAST_RUN_FILE, diagnostics)
        return 2

    state = load_json(STATE_FILE, {"seen": []})
    seen = set(state.get("seen", []))

    new_catalog = load_json(NEW_SONGS_FILE, {"generated_at": None, "items": []})
    new_items = list(new_catalog.get("items", []))
    new_existing = {item.get("id") for item in new_items}

    all_catalog = load_json(ALL_SONGS_FILE, {"generated_at": None, "items": []})
    all_items = list(all_catalog.get("items", []))
    all_existing = {item.get("id") for item in all_items}

    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    added_new_by_source = {}
    added_all_by_source = {}
    archive_cache: dict[str, dict] = {}  # slug -> archive doc (loaded once, saved once)

    def archive_for(slug: str, url: str) -> dict:
        if slug not in archive_cache:
            archive_cache[slug] = load_json(
                CHANNELS_DIR / f"{slug}.json", {"source": url, "items": []}
            )
            archive_cache[slug]["source"] = url
        return archive_cache[slug]

    for source in sources:
        rows, error_excerpt = extract_rows(source)
        added_new_here = 0
        added_all_here = 0
        skipped_duration = 0
        archive = archive_for(source_slug(source["url"]), source["url"])
        archive_ids = {i.get("id") for i in archive.get("items", [])}
        for row in rows:
            video_id = row["id"]
            if not video_id or not row["title"] or video_id in seen:
                continue
            duration = row["duration"]
            if duration is not None and (duration < MIN_DURATION or duration > MAX_DURATION):
                seen.add(video_id)  # definitely not a song (known duration)
                skipped_duration += 1
                continue
            seen.add(video_id)
            item = make_item(video_id, row["title"], duration, row["channel"], source["url"], now)
            if video_id not in new_existing and added_new_here < PER_SOURCE_NEW_CAP:
                new_items.insert(0, item)
                new_existing.add(video_id)
                added_new_here += 1
            if video_id not in all_existing and added_all_here < PER_SOURCE_ALL_CAP:
                all_items.insert(0, item)
                all_existing.add(video_id)
                added_all_here += 1
            if video_id not in archive_ids:
                archive.setdefault("items", []).insert(0, item)
                archive_ids.add(video_id)
        slug = source_slug(source["url"])
        archive_cache[slug]["items"] = archive["items"][:CHANNEL_ARCHIVE_MAX]
        added_new_by_source[source["url"]] = added_new_here
        added_all_by_source[source["url"]] = added_all_here
        diagnostics["sources"].append({
            "source": source["url"],
            "kind": source["kind"],
            "bound": source["bound"],
            "rows": len(rows),
            "added": added_new_here,
            "added_all": added_all_here,
            "skipped_duration": skipped_duration,
            "error": error_excerpt,
        })
        diagnostics["totals"]["rows"] += len(rows)
        diagnostics["totals"]["added"] += added_new_here
        print(f"{source['url']}: {len(rows)} rows, {added_new_here} new (shelf), {added_all_here} archived")

    for slug, archive in archive_cache.items():
        save_json(CHANNELS_DIR / f"{slug}.json", archive)

    diagnostics["totals"]["catalog_sizes"] = {
        "new_songs": len(new_items[:CATALOG_MAX]),
        "all_songs": len(all_items[:ALL_SONGS_MAX]),
        "seen": len(seen),
    }

    new_changed = json.dumps(new_items[:CATALOG_MAX], sort_keys=True) != json.dumps(
        new_catalog.get("items", [])[:CATALOG_MAX], sort_keys=True
    )
    all_changed = json.dumps(all_items[:ALL_SONGS_MAX], sort_keys=True) != json.dumps(
        all_catalog.get("items", [])[:ALL_SONGS_MAX], sort_keys=True
    )

    diagnostics["changed"] = {"new_songs": new_changed, "all_songs": all_changed}
    save_json(LAST_RUN_FILE, diagnostics)

    if diagnostics["totals"]["rows"] == 0:
        print(
            "FATAL: yt-dlp returned 0 rows for every source. YouTube may be "
            "blocking the runner (bot check) or every source URL is dead. "
            "See .github/ingest/last-run.json for per-source errors.",
            file=sys.stderr,
        )
        return 2

    state["seen"] = list(seen)[-SEEN_MAX:]
    if new_changed or all_changed:
        new_catalog = {"generated_at": now, "items": new_items[:CATALOG_MAX]}
        all_catalog = {"generated_at": now, "items": all_items[:ALL_SONGS_MAX]}
        save_json(NEW_SONGS_FILE, new_catalog)
        save_json(ALL_SONGS_FILE, all_catalog)
        save_json(STATE_FILE, state)
        print(f"catalog updated: +{diagnostics['totals']['added']} new songs")
    else:
        print(f"catalog unchanged ({len(new_items)} items, 0 new)")
        save_json(STATE_FILE, state)
    return 0


if __name__ == "__main__":
    sys.exit(main())
