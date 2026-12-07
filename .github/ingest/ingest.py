#!/usr/bin/env python3
"""Artify daily YouTube catalog ingest (yt-dlp).

Runs yt-dlp (metadata only, never downloads media) against the sources listed
in sources.txt and refreshes the catalogs under website/public/catalog/:

  new-songs.json        newest finds across all sources (the app's "New on
                        Artify" shelf reads this)
  all-songs.json        rolling archive of everything ever tracked
  artists.json          ARTIST ROSTER - every artist the tracker has seen,
                        with avatar + song count (the app's Discover screen
                        lists new artists from this)
  artists/<slug>.json   FULL per-artist archive - each and every song by that
                        artist (the app's artist page playlist reads this)

When a song is uploaded the tracker records id/title/artist/duration/artwork
and files it under its artist automatically; when a NEW artist uploads, a new
entry appears in artists.json and a new artists/<slug>.json archive is born -
the app then shows the artist with all its info and a playlist of all songs.

Incremental: state.json remembers already-ingested videoIds so each run only
adds genuinely NEW uploads. The workflow commits the catalogs when they
changed; Vercel serves them from /catalog/....

Reliability rules (v3):
  - A missing duration NEVER permanently skips a video (flat search/channel
    entries often carry no duration). Unknown-duration items are kept and
    re-checked later.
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
ARTISTS_ROSTER_FILE = CATALOG_DIR / "artists.json"
ARTISTS_DIR = CATALOG_DIR / "artists"

CATALOG_MAX = 150            # newest entries kept in the "New on Artify" shelf
ALL_SONGS_MAX = 5000         # rolling archive of everything tracked
ARTIST_ARCHIVE_MAX = 20000   # full per-artist archive ("every song")
ROSTER_MAX = 2000            # artists listed in artists.json
SEEN_MAX = 100000            # rolling memory of already-ingested videoIds
MIN_DURATION = 60            # skip obvious shorts / snippets (when known)
MAX_DURATION = 1800          # skip streams and full albums as single items
PER_SOURCE_NEW_CAP = 50      # max fresh items one source may add to new-songs
PER_SOURCE_ALL_CAP = 500     # max fresh items one source may add to all-songs
CHANNEL_DEFAULT_BOUND = 5000 # default --playlist-items bound for channel URLs
SOURCE_TIMEOUT = 1200        # seconds per source (big channels need minutes)
AVATAR_TIMEOUT = 240         # seconds per channel-avatar metadata call

# yt-dlp template syntax is %(...)s — the old {id} form was never supported
# and printed literally, which is why the tracker ingested nothing for weeks.
FIELDS = "%(id)s\t%(title)s\t%(duration)s\t%(channel)s"

VALID_VIDEO_ID = re.compile(r"^[A-Za-z0-9_-]{11}$")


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


def norm_name(name: str) -> str:
    return re.sub(r"\s+", " ", name.strip()).casefold()


def slugify(name: str) -> str:
    base = re.sub(r"[^A-Za-z0-9]+", "-", name).strip("-").lower()
    base = base[:48].strip("-") or "artist"
    digest = hashlib.sha1(name.strip().encode("utf-8")).hexdigest()[:8]
    return f"{base}-{digest}"


def source_kind(source: str) -> str:
    if "/@" in source or "/channel/" in source or "/c/" in source or "/user/" in source:
        return "channel"
    if "playlist?list=" in source or source.startswith("PL") or source.startswith("UU"):
        return "playlist"
    return "search"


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


def channel_avatar(url: str) -> tuple[str | None, str | None]:
    """(channel_name, avatar_url) from a channel page's playlist metadata."""
    cmd = [
        "yt-dlp", "--flat-playlist", "--playlist-items", "0",
        "--no-warnings", "--quiet", "--skip-download", "-J", "--", url,
    ]
    try:
        output = subprocess.run(cmd, capture_output=True, text=True, timeout=AVATAR_TIMEOUT, check=False)
    except subprocess.TimeoutExpired:
        return None, None
    if not output.stdout.strip():
        return None, None
    try:
        doc = json.loads(output.stdout.strip().splitlines()[-1])
    except (ValueError, IndexError):
        return None, None
    if not isinstance(doc, dict):
        return None, None
    name = doc.get("title") or doc.get("channel") or doc.get("uploader")
    thumbs = doc.get("thumbnails") or []
    avatar = None
    if thumbs and isinstance(thumbs[-1], dict):
        avatar = thumbs[-1].get("url")
    return (name.strip() if isinstance(name, str) else None), avatar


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


def sanitize_items(items: list) -> list:
    """Drops entries that are not real YouTube videos (e.g. junk from old runs)."""
    return [i for i in items if VALID_VIDEO_ID.match(str(i.get("id", "")))]


def rebuild_roster(now: str, avatars: dict[str, str]) -> list[dict]:
    """artists.json from every artist archive on disk (newest activity first).

    Also backfills each archive's avatar from the freshly fetched channel
    metadata (an avatar discovered in a later run still reaches artists whose
    files were created earlier).
    """
    roster = []
    if ARTISTS_DIR.is_dir():
        for path in sorted(ARTISTS_DIR.glob("*.json")):
            doc = load_json(path, {})
            items = sanitize_items(doc.get("items", []))
            if not items:
                # Archive with no valid songs (e.g. junk from a broken run):
                # remove it so no ghost artist stays in the roster.
                try:
                    path.unlink()
                except OSError:
                    pass
                continue
            name = doc.get("name") or items[0].get("artist") or "Unknown artist"
            fresh_avatar = avatars.get(norm_name(name))
            if fresh_avatar and fresh_avatar != doc.get("avatar"):
                doc["avatar"] = fresh_avatar
                save_json(path, doc)
            roster.append({
                "slug": doc.get("slug") or path.stem,
                "name": name,
                "avatar": doc.get("avatar"),
                "song_count": len(items),
                "last_added": items[0].get("added_at") or now,
            })
    roster.sort(key=lambda e: (e["last_added"], e["song_count"]), reverse=True)
    return roster[:ROSTER_MAX]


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

    state = load_json(STATE_FILE, {"seen": [], "avatars": {}})
    seen = {v for v in state.get("seen", []) if VALID_VIDEO_ID.match(str(v))}
    avatars: dict[str, str] = dict(state.get("avatars", {}))

    new_catalog = load_json(NEW_SONGS_FILE, {"generated_at": None, "items": []})
    new_items = sanitize_items(new_catalog.get("items", []))
    new_existing = {item.get("id") for item in new_items}

    all_catalog = load_json(ALL_SONGS_FILE, {"generated_at": None, "items": []})
    all_items = sanitize_items(all_catalog.get("items", []))
    all_existing = {item.get("id") for item in all_items}

    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")

    # Fresh avatar metadata for followed channels (cached in state.json).
    # Also yields the channel NAME for each followed source — flat playlist
    # entries often carry channel=NA, so the source's own channel name is the
    # reliable artist for those rows.
    avatar_updates = {}
    source_channel_names: dict[str, str] = {}
    for source in sources:
        if source["kind"] != "channel":
            continue
        name, avatar = channel_avatar(source["url"])
        if name:
            source_channel_names[source["url"]] = name[:120]
            if avatar:
                avatar_updates[norm_name(name)] = avatar
        else:
            handle = re.search(r"/@([A-Za-z0-9._-]+)", source["url"])
            if handle:
                source_channel_names[source["url"]] = handle.group(1)[:120]
    if avatar_updates:
        avatars.update(avatar_updates)
        print(f"avatars refreshed: {len(avatar_updates)}")

    # Per-artist archives touched this run (loaded once, saved once).
    artist_cache: dict[str, dict] = {}  # norm_name -> archive doc
    archive_ids: dict[str, set] = {}    # norm_name -> set of video ids in doc

    def artist_for(name: str) -> dict:
        key = norm_name(name or "Unknown artist")
        if key not in artist_cache:
            display = (name or "Unknown artist").strip()[:120]
            slug = slugify(display)
            doc = load_json(ARTISTS_DIR / f"{slug}.json", {})
            doc.setdefault("slug", slug)
            doc["name"] = display
            doc.setdefault("items", [])
            artist_cache[key] = doc
            archive_ids[key] = {i.get("id") for i in doc["items"]}
        return artist_cache[key]

    def artist_add(name: str, item: dict) -> None:
        doc = artist_for(name)
        key = norm_name(name or "Unknown artist")
        if item["id"] not in archive_ids[key]:
            doc["items"].insert(0, item)
            archive_ids[key].add(item["id"])
            if avatars.get(key) and not doc.get("avatar"):
                doc["avatar"] = avatars[key]

    # Migrate legacy dumps where channel=NA rows were filed under an unknown
    # artist ("NA" / "Unknown artist"): reassign each song to the channel of
    # the source it came from; drop the dump when nothing is left.
    if ARTISTS_DIR.is_dir():
        for path in sorted(ARTISTS_DIR.glob("*.json")):
            doc = load_json(path, {})
            if doc.get("name") not in ("NA", "Unknown artist"):
                continue
            kept = []
            for item in sanitize_items(doc.get("items", [])):
                target = item.get("artist")
                if target in ("NA", "", "Unknown artist", None):
                    target = source_channel_names.get(item.get("source", ""), "Unknown artist")
                if target in ("NA", "", "Unknown artist", None):
                    kept.append(item)
                    continue
                item["artist"] = target
                artist_add(target, item)
            if kept:
                doc["items"] = kept
                save_json(path, doc)
            else:
                try:
                    path.unlink()
                except OSError:
                    pass

    for source in sources:
        rows, error_excerpt = extract_rows(source)
        added_new_here = 0
        added_all_here = 0
        skipped_duration = 0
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
            # Flat channel entries often carry channel=NA: fall back to the
            # source's own channel name, then to the title-derived artist.
            raw_channel = row["channel"] if row["channel"] and row["channel"] != "NA" else ""
            effective_channel = raw_channel or source_channel_names.get(source["url"], "")
            item = make_item(video_id, row["title"], duration, effective_channel, source["url"], now)
            if video_id not in new_existing and added_new_here < PER_SOURCE_NEW_CAP:
                new_items.insert(0, item)
                new_existing.add(video_id)
                added_new_here += 1
            if video_id not in all_existing and added_all_here < PER_SOURCE_ALL_CAP:
                all_items.insert(0, item)
                all_existing.add(video_id)
                added_all_here += 1
            artist_name = item["artist"]
            if artist_name in ("NA", "", "Unknown artist"):
                artist_name = source_channel_names.get(source["url"], "Unknown artist")
                item["artist"] = artist_name
            artist_add(artist_name, item)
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

    # Flush per-artist archives (dedupe + cap).
    for doc in artist_cache.values():
        seen_artist_ids = set()
        unique_items = []
        for item in doc["items"]:
            if item.get("id") and item["id"] not in seen_artist_ids:
                seen_artist_ids.add(item["id"])
                unique_items.append(item)
        doc["items"] = unique_items[:ARTIST_ARCHIVE_MAX]
        save_json(ARTISTS_DIR / f"{doc['slug']}.json", doc)

    roster = rebuild_roster(now, avatars)
    diagnostics["totals"]["catalog_sizes"] = {
        "new_songs": len(new_items[:CATALOG_MAX]),
        "all_songs": len(all_items[:ALL_SONGS_MAX]),
        "artists": len(roster),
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
    state["avatars"] = avatars
    if new_changed or all_changed:
        save_json(NEW_SONGS_FILE, {"generated_at": now, "items": new_items[:CATALOG_MAX]})
        save_json(ALL_SONGS_FILE, {"generated_at": now, "items": all_items[:ALL_SONGS_MAX]})
        save_json(ARTISTS_ROSTER_FILE, {"generated_at": now, "artists": roster})
        save_json(STATE_FILE, state)
        print(f"catalog updated: +{diagnostics['totals']['added']} new songs, {len(roster)} artists")
    else:
        print(f"catalog unchanged ({len(new_items)} items, 0 new)")
        save_json(STATE_FILE, state)
        save_json(ARTISTS_ROSTER_FILE, {"generated_at": now, "artists": roster})
    return 0


if __name__ == "__main__":
    sys.exit(main())
