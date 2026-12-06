#!/usr/bin/env python3
"""Artify daily YouTube Music tracker.

Runs once a day (GitHub Actions cron) and publishes YouTube's MUSIC SECTION
to the Artify catalog:

  1. Primary source - YouTube's music chart: the Data API's
     `videos?chart=mostPopular&videoCategoryId=10` per region. Category 10 IS
     the music section: every video on it is music, not normal videos.
  2. yt-dlp enrichment - resolves each charted video's music metadata
     (track / artist / album when YouTube knows the song) without downloading.
  3. yt-dlp-only fallback - when no API key is configured, yt-dlp searches
     YouTube for new music uploads (sorted by date) and keeps only
     music-catalog channels ("VEVO", artist "- Topic" channels), which are the
     music-section uploads.

The batch is POSTed to the auth API (`/api/tracker/ingest`, ADMIN_TOKEN).
Songs are stored as metadata + the video id; the app streams them through its
normal YouTube Music engine and caches audio offline on demand (hybrid mode).
"""

import json
import os
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

API_BASE = os.environ.get("API_BASE", "https://artify-auth-api.onrender.com/api/").rstrip("/")
TOKEN = os.environ.get("TRACKER_TOKEN") or os.environ.get("ADMIN_TOKEN") or ""
YOUTUBE_API_KEY = os.environ.get("YOUTUBE_API_KEY", "").strip()
REGIONS = [r.strip().upper() for r in os.environ.get("REGIONS", "US,IN,GB").split(",") if r.strip()]
ENRICH_LIMIT = int(os.environ.get("ENRICH_LIMIT", "30"))  # yt-dlp calls per region (CI time bound)
SEARCH_FALLBACK_SIZE = int(os.environ.get("SEARCH_FALLBACK_SIZE", "40"))


def http_json(url, headers=None, timeout=45):
    request = urllib.request.Request(url, headers={"User-Agent": "ArtifyTracker/1.0", **(headers or {})})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return json.loads(response.read().decode("utf-8"))


def ytdlp_json_lines(urls):
    """yt-dlp metadata dump (no download) for a batch of video URLs."""
    if not urls:
        return []
    cmd = [
        sys.executable, "-m", "yt_dlp",
        "--skip-download", "--no-warnings", "--quiet",
        "--dump-json", "--no-playlist",
        *[f"https://www.youtube.com/watch?v={v}" for v in urls],
    ]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=600)
    except subprocess.TimeoutExpired:
        return []
    rows = []
    for line in (proc.stdout or "").splitlines():
        line = line.strip()
        if not line:
            continue
        try:
            rows.append(json.loads(line))
        except json.JSONDecodeError:
            continue
    return rows


def chart_via_api(region):
    """YouTube music-section chart (category 10) for one region."""
    query = urllib.parse.urlencode({
        "part": "snippet,contentDetails",
        "chart": "mostPopular",
        "videoCategoryId": "10",
        "regionCode": region,
        "maxResults": "50",
        "key": YOUTUBE_API_KEY,
    })
    data = http_json(f"https://www.googleapis.com/youtube/v3/videos?{query}")
    items = []
    for rank, item in enumerate(data.get("items", []), start=1):
        snippet = item.get("snippet", {})
        content = item.get("contentDetails", {})
        videos = content.get("duration") or ""
        items.append({
            "videoId": item.get("id", ""),
            "title": snippet.get("title", ""),
            "artist": snippet.get("channelTitle", ""),
            "thumbnailUrl": ((snippet.get("thumbnails") or {}).get("high") or {}).get("url"),
            "chartRank": rank,
            "region": region,
            "source": "yt_music_chart",
            "publishedAt": snippet.get("publishedAt"),
            "_raw_duration": videos,
        })
    return [i for i in items if i["videoId"] and i["title"]]


def parse_iso8601_duration(value):
    """PT3M42S -> milliseconds (yt-dlp/API fallback)."""
    if not value:
        return None
    import re
    match = re.fullmatch(r"PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?", value)
    if not match:
        return None
    hours, minutes, seconds = (int(g or 0) for g in match.groups())
    return (hours * 3600 + minutes * 60 + seconds) * 1000


def fallback_via_ytdlp():
    """No API key: yt-dlp search for fresh music-catalog uploads only."""
    cmd = [
        sys.executable, "-m", "yt_dlp",
        "--skip-download", "--no-warnings", "--quiet",
        "--flat-playlist", "--dump-json",
        f"ytsearchdate{SEARCH_FALLBACK_SIZE}:official music video OR official audio",
    ]
    try:
        proc = subprocess.run(cmd, capture_output=True, text=True, timeout=600)
    except subprocess.TimeoutExpired:
        return []
    rows = []
    for line in (proc.stdout or "").splitlines():
        try:
            entry = json.loads(line)
        except json.JSONDecodeError:
            continue
        uploader = (entry.get("uploader") or entry.get("channel") or "")
        # Music-section uploads: artist topic channels and VEVO channels.
        if not (uploader.endswith("- Topic") or "VEVO" in uploader.upper() or "Topic" in uploader):
            continue
        rows.append({
            "videoId": entry.get("id", ""),
            "title": entry.get("title", ""),
            "artist": uploader.removesuffix("- Topic").strip() or uploader,
            "thumbnailUrl": (entry.get("thumbnails") or [{}])[-1].get("url"),
            "chartRank": len(rows) + 1,
            "region": None,
            "source": "ytdlp_new_music",
            "publishedAt": None,
        })
    return [r for r in rows if r["videoId"] and r["title"]]


def enrich(items):
    """Merge yt-dlp music metadata (track/artist/album/duration) into items."""
    ids = [i["videoId"] for i in items[:ENRICH_LIMIT]]
    by_id = {}
    for row in ytdlp_json_lines(ids):
        video_id = row.get("id")
        if video_id:
            by_id[video_id] = row
    for item in items:
        row = by_id.get(item["videoId"])
        if not row:
            continue
        item["artist"] = row.get("artist") or row.get("uploader") or item.get("artist")
        item["album"] = row.get("album") or None
        if row.get("duration"):
            item["durationMs"] = int(row["duration"] * 1000)
        elif item.get("_raw_duration"):
            item["durationMs"] = parse_iso8601_duration(item["_raw_duration"])
        item.pop("_raw_duration", None)
    for item in items:
        item.pop("_raw_duration", None)
    return items


def post_batch(tracks):
    if not TOKEN:
        raise SystemExit("TRACKER_TOKEN or ADMIN_TOKEN secret is missing - cannot publish.")
    payload = json.dumps({"tracks": tracks}).encode("utf-8")
    request = urllib.request.Request(
        f"{API_BASE}/tracker/ingest",
        data=payload,
        method="POST",
        headers={
            "Content-Type": "application/json",
            "Authorization": f"Bearer {TOKEN}",
            "User-Agent": "ArtifyTracker/1.0",
        },
    )
    # Render free tier can be asleep: retry with backoff until it wakes.
    last_error = None
    for attempt in range(4):
        try:
            with urllib.request.urlopen(request, timeout=120) as response:
                result = json.loads(response.read().decode("utf-8"))
                print(f"published: {result}")
                return result
        except urllib.error.HTTPError as error:
            body = error.read().decode("utf-8", "replace")[:300]
            raise SystemExit(f"ingest failed HTTP {error.code}: {body}")
        except (urllib.error.URLError, TimeoutError, OSError) as error:
            last_error = error
            print(f"attempt {attempt + 1} failed ({error}); retrying in 20s...")
            time.sleep(20)
    raise SystemExit(f"ingest failed after retries: {last_error}")


def main():
    collected = {}
    if YOUTUBE_API_KEY:
        for region in REGIONS:
            try:
                region_items = chart_via_api(region)
                print(f"[{region}] music chart: {len(region_items)} items")
                enrich(region_items)
                for item in region_items:
                    collected[item["videoId"]] = item
            except (urllib.error.HTTPError, urllib.error.URLError, KeyError) as error:
                print(f"[{region}] chart fetch failed: {error}")
    else:
        print("YOUTUBE_API_KEY not set - using yt-dlp-only music-section fallback")
        fallback_items = fallback_via_ytdlp()
        print(f"yt-dlp music uploads: {len(fallback_items)} items")
        enrich(fallback_items)
        for item in fallback_items:
            collected[item["videoId"]] = item

    tracks = list(collected.values())
    if not tracks:
        raise SystemExit("no music items collected; nothing to publish")
    for track in tracks:
        track.pop("_raw_duration", None)
    print(f"publishing {len(tracks)} tracked songs to {API_BASE}")
    post_batch(tracks)


if __name__ == "__main__":
    main()
