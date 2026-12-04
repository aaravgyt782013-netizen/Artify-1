#!/usr/bin/env python3
"""Artify daily YouTube catalog ingest.

Runs yt-dlp (metadata only, never downloads media) against the sources listed
in sources.txt, extracts every song's info (id, title, artist, duration,
artwork) and merges the freshest finds into website/public/catalog/new-songs.json.

The Android app fetches that JSON and shows the tracks on the home feed's
"New on Artify" shelf, playable exactly like every other track (videoId).

Incremental: state.json remembers already-ingested videoIds so each run only
adds genuinely NEW uploads. The workflow commits the updated catalog when it
changed; Vercel then serves it at /catalog/new-songs.json.
"""

import json
import os
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCES_FILE = ROOT / ".github" / "ingest" / "sources.txt"
STATE_FILE = ROOT / ".github" / "ingest" / "state.json"
CATALOG_FILE = ROOT / "website" / "public" / "catalog" / "new-songs.json"

CATALOG_MAX = 150          # newest entries kept in the catalog
SEEN_MAX = 4000            # rolling memory of already-ingested videoIds
MIN_DURATION = 60          # skip obvious shorts / snippets
MAX_DURATION = 1800        # skip streams and full albums as single items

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


def read_sources() -> list[str]:
    sources = []
    for line in SOURCES_FILE.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if line and not line.startswith("#"):
            sources.append(line)
    return sources


def extract_rows(source: str) -> list[dict]:
    """Flat metadata extraction for one source; returns raw video entries."""
    cmd = [
        "yt-dlp",
        "--flat-playlist",
        "--ignore-no-formats-error",
        "--quiet",
        "--no-warnings",
        "--sleep-requests", "1",
        "--print", FIELDS,
        "--",
        source,
    ]
    try:
        output = subprocess.run(
            cmd, capture_output=True, text=True, timeout=600, check=False
        )
    except subprocess.TimeoutExpired:
        print(f"timeout: {source}", file=sys.stderr)
        return []
    if output.returncode != 0 and not output.stdout.strip():
        print(f"yt-dlp warning for {source}: {output.stderr.strip()[:200]}", file=sys.stderr)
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
    return rows


def split_artist(title: str, channel: str) -> tuple[str, str]:
    """'Artist - Song Title' is YouTube's dominant music convention."""
    if " - " in title:
        artist, song = title.split(" - ", 1)
        artist, song = artist.strip(), song.strip()
        if artist and song:
            return artist[:120], song[:200]
    return (channel or "Unknown artist")[:120], title[:200]


def main() -> int:
    sources = read_sources()
    if not sources:
        print("no sources configured; nothing to do")
        return 0

    state = load_json(STATE_FILE, {"seen": []})
    seen = set(state.get("seen", []))
    catalog = load_json(CATALOG_FILE, {"generated_at": None, "items": []})
    existing_items = {item.get("id"): item for item in catalog.get("items", [])}
    items = list(catalog.get("items", []))

    fresh_count = 0
    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    for source in sources:
        for row in extract_rows(source):
            video_id = row["id"]
            if not video_id or video_id in seen or not row["title"]:
                continue
            duration = row["duration"]
            if duration is None or duration < MIN_DURATION or duration > MAX_DURATION:
                seen.add(video_id)  # permanently skip non-song uploads
                continue
            artist, song = split_artist(row["title"], row["channel"])
            seen.add(video_id)
            if video_id in existing_items:
                continue  # already in the catalog, keep its original position
            items.insert(0, {
                "id": video_id,
                "title": song,
                "artist": artist,
                "duration_seconds": duration,
                "artwork": f"https://i.ytimg.com/vi/{video_id}/hqdefault.jpg",
                "source": source,
                "added_at": now,
            })
            fresh_count += 1

    items = items[:CATALOG_MAX]
    new_catalog = {"generated_at": now, "items": items}
    state["seen"] = list(seen)[-SEEN_MAX:]

    before = json.dumps(catalog.get("items", []), sort_keys=True)
    after = json.dumps(items, sort_keys=True)
    if before == after:
        print(f"catalog unchanged ({len(items)} items, 0 new)")
        return 0

    save_json(CATALOG_FILE, new_catalog)
    save_json(STATE_FILE, state)
    print(f"catalog updated: {len(items)} items (+{fresh_count} new)")
    return 0


if __name__ == "__main__":
    sys.exit(main())
