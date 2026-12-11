#!/usr/bin/env python3
"""Non-commercial Embeat REST smoke test. Python 3 standard library only.

Run on a machine with access to an authorized Embeat/FastAPI deployment:
  python tools/embeat_probe.py --url http://127.0.0.1:8765
No playback, downloads, account credentials, or listening history are used.
The upstream backend may record these test searches/recommendations.
"""
import argparse
import json
import re
import sys
import time
import unicodedata
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen

SEEDS = [
    ("Llorarás Por Mi", "Chapa C"),
    ("(I Just) Died In Your Arms", "Cutting Crew"),
    ("Hilito", "Romeo Santos"),
]

def key(value):
    text = unicodedata.normalize("NFKD", str(value)).casefold()
    return "".join(c for c in text if c.isalnum())

def identify(tracks, title, artist):
    exact = [t for t in tracks if key(t.get("track_name", "")) == key(title)
             and key(t.get("artist_name", "")) == key(artist)
             and t.get("track_id")]
    if not exact:
        raise ValueError("No exact title/artist match; refusing to pick a different recording")
    return max(exact, key=lambda t: float(t.get("popularity") or 0))

def request(base, path, body=None):
    data = json.dumps(body).encode("utf-8") if body is not None else None
    req = Request(base + path, data=data, headers={
        "Accept": "application/json", "Content-Type": "application/json",
        "User-Agent": "BitChord-DJ-Embeat-Probe/1.0"
    })
    with urlopen(req, timeout=45) as response:
        raw = response.read(4 * 1024 * 1024 + 1)
    if len(raw) > 4 * 1024 * 1024:
        raise ValueError("Response exceeds 4 MiB")
    result = json.loads(raw)
    if not isinstance(result, dict):
        raise ValueError("Expected a JSON object")
    return result

def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--url", required=True, help="Authorized Embeat FastAPI base URL")
    parser.add_argument("--limit", type=int, default=20, choices=range(1, 51), metavar="1-50")
    args = parser.parse_args()
    base = args.url.rstrip("/")
    parsed = urlsplit(base)
    if (parsed.scheme != "https" and not
        (parsed.scheme == "http" and parsed.hostname in {"localhost", "127.0.0.1", "::1"})) or not parsed.hostname or parsed.username or parsed.password or parsed.query or parsed.fragment:
        parser.error("Use HTTPS or a local loopback HTTP endpoint without credentials")
    try:
        health = request(base, "/api/health")
        if not health.get("ready") or int(health.get("points", 0)) <= 0:
            raise ValueError("Embeat/Qdrant not ready or collection empty")
    except Exception as exc:
        print(f"Health check failed: {exc}", file=sys.stderr)
        return 1
    print(json.dumps({"health": health}, ensure_ascii=False))
    failed = 0
    for title, artist in SEEDS:
        start = time.monotonic()
        try:
            search = request(base, "/api/search?" + urlencode({"name": title, "artist": artist, "limit": 30}))
            seed = identify(search["tracks"], title, artist)
            result = request(base, "/api/recommend", {"track_id": seed["track_id"], "limit": args.limit})
            returned_seed = result.get("seed") or {}
            if key(returned_seed.get("track_name")) != key(title) or key(returned_seed.get("artist_name")) != key(artist):
                raise ValueError("Recommendation endpoint returned a different seed")
            tracks = result["tracks"]
            if not isinstance(tracks, list) or not tracks:
                raise ValueError("No recommendations")
            ids = [str(t.get("track_id") or "") for t in tracks]
            if not all(ids) or len(ids) != len(set(ids)):
                raise ValueError("Empty or duplicate track IDs")
            if seed["track_id"] in ids:
                raise ValueError("Seed repeated in recommendations")
            print(json.dumps({
                "seed": returned_seed, "count": len(tracks),
                "elapsed_ms": round((time.monotonic()-start)*1000),
                "engine_elapsed_ms": result.get("elapsed_ms"),
                "missing_genre": sum(not t.get("artist_genres") for t in tracks),
                "tracks": tracks,
                "note": "Transport and identity checks only. Review genre relevance and edition accuracy manually."
            }, ensure_ascii=False))
        except Exception as exc:
            failed += 1
            print(json.dumps({"title": title, "artist": artist, "error": str(exc)}, ensure_ascii=False))
    return 1 if failed else 0

if __name__ == "__main__":
    sys.exit(main())
