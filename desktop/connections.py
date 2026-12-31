"""Explicit, session-only connections. Keep media and listening history off the sync API."""

import base64
import hashlib
import json
import re
import secrets
import time
from typing import ClassVar
from urllib.parse import urlencode, urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener

from library import STREAM, Track, check_url, lookup


class DirectOnly(HTTPRedirectHandler):
    def redirect_request(self, *_):
        raise OSError("Unexpected redirect")


def api(url, method="GET", body=None):
    data = json.dumps(body).encode() if body is not None else None
    req = Request(
        check_url(url),
        method=method,
        data=data,
        headers={"Content-Type": "application/json"},
    )
    with build_opener(DirectOnly).open(req, timeout=12) as response:
        if method == "PUT":
            return {}
        return json.loads(response.read(12 * 1024 * 1024))


class Navidrome:
    def __init__(self, server, user, password):
        self.server = check_url(server.rstrip("/"))
        parts = urlsplit(server)
        if not user or not password or parts.query or parts.fragment or "\\" in server:
            raise ValueError("Invalid account")
        self.prefix = (
            "nd-"
            + hashlib.sha256((self.server + "\n" + user).encode()).hexdigest()[:16]
            + "-"
        )
        salt = secrets.token_hex(16)
        # The Subsonic API requires this specific token format.
        self.cover_ids = {}
        self.auth = {
            "u": user,
            "s": salt,
            "t": hashlib.md5((password + salt).encode()).hexdigest(),
            "v": "1.16.1",
            "c": "Blu",
            "f": "json",
        }

    def url(self, path, **args):
        return (
            self.server + "/rest/" + path + ".view?" + urlencode({**self.auth, **args})
        )

    def call(self, path, **args):
        data = api(self.url(path, **args))["subsonic-response"]
        if data["status"] != "ok":
            raise OSError("Server rejected request")
        return data

    def search(self, query):
        response = self.call(
            "search3", query=query, albumCount=0, songCount=60, artistCount=0
        )
        result = []
        for row in response.get("searchResult3", {}).get("song", []):
            key = base64.urlsafe_b64encode(str(row["id"]).encode()).decode().rstrip("=")
            if 0 < len(key) <= 170:
                if row.get("coverArt"):
                    self.cover_ids[self.prefix + key] = row["coverArt"]
                result.append(
                    Track(
                        self.prefix + key, row["title"], row.get("artist", "Navidrome")
                    )
                )
        return result

    def raw(self, t):
        if not t.key.startswith(self.prefix):
            raise ValueError("Connect to the original server")
        return base64.urlsafe_b64decode(t.key[len(self.prefix) :] + "==").decode()

    def stream(self, t):
        return self.url("stream", id=self.raw(t), format="raw")

    def lyrics(self, t):
        for group in (
            self.call("getLyricsBySongId", id=self.raw(t))
            .get("lyricsList", {})
            .get("structuredLyrics", [])
        ):
            if group.get("synced"):
                return sorted(
                    (int(row["start"]), row["value"])
                    for row in group["line"]
                    if "start" in row
                )
        return []


def timed_text(content):
    marker = re.compile(r"\[(\d{1,4}):([0-5]\d)(?:[.:](\d{1,3}))?\]")
    offset = re.search(r"\[offset:([+-]?\d{1,6})\]", content, re.IGNORECASE)
    shift = int(offset[1]) if offset else 0
    lines = []
    for line in content.splitlines():
        words = re.sub(r"<\d+:\d+(?:\.\d+)?>", "", marker.sub("", line)).strip()
        if not words:
            continue
        for minutes, seconds, fraction in marker.findall(line):
            ms = (
                60000 * int(minutes) + 1000 * int(seconds) + int(fraction.ljust(3, "0"))
            )
            lines.append((max(0, ms - shift), words))
    return sorted(lines, key=lambda x: x[0])


def video(t, server, stop):
    if len(t.key) != 11:
        raise ValueError("Not public")

    def parse(data):
        formats = data.get("formatStreams", []) + data.get("adaptiveFormats", [])
        options = [
            f
            for f in formats
            if f.get("type", "").startswith("video/")
            and f.get("url", "").startswith("https://")
        ]
        return check_url(
            min(options, key=lambda f: abs(int(f.get("height", 360)) - 720))["url"]
        )

    return lookup("/api/v1/videos/" + t.key, STREAM, server, parse, stop)


class Cloud:
    fields: ClassVar = {
        "favorites": ("Favorites", "favorite"),
        "listenLater": ("Listen later", "later"),
    }
    base = "https://api.ytify.workers.dev/"

    def __init__(self, db, email, password):
        self.account = hashlib.sha256(
            (email.strip().lower() + "|" + password).encode()
        ).hexdigest()
        self.local = {
            name: {t.key: t for t in db.items(label) if len(t.key) == 11}
            for name, (label, _) in self.fields.items()
        }
        self.additions = {}
        self.changes = {}
        self.upload = {}
        self.upload_count = 0

    def read(self):
        data = api(self.base + "library/" + self.account)
        if data["meta"]["version"] != 5 or not (
            data["meta"].get("tracks") or "trackIds" in data
        ):
            raise ValueError("No matching library")
        self.original = {k: data.get(k, []) for k in self.fields}
        info = data.get("tracks") or {}
        missing = set()
        for name, here in self.local.items():
            there = self.original[name]
            if not isinstance(there, list) or not all(
                isinstance(i, str) for i in there
            ):
                raise ValueError("Unsupported collection")
            self.additions[name] = [
                key
                for key in there
                if key not in here and re.fullmatch(r"[\w-]{11}", key, re.ASCII)
            ]
            missing.update(key for key in self.additions[name] if key not in info)
            new = [key for key in here if key not in there]
            if new:
                self.changes[name] = there + new
                self.upload_count += len(new)
                self.upload.update(
                    {
                        key: {
                            "id": key,
                            "title": here[key].title,
                            "author": here[key].artist,
                            "modified": time.time_ns() // 1000000,
                        }
                        for key in new
                    }
                )
        keys = list(missing)
        for i in range(0, len(keys), 100):
            info.update(
                api(self.base + "tracks/batch", "POST", {"ids": keys[i : i + 100]})[
                    "tracks"
                ]
            )
        self.info = {
            k: v
            for k, v in info.items()
            if isinstance(v, dict)
            and all(isinstance(v.get(attr, ""), str) for attr in ("title", "author"))
        }
        return sum(map(len, self.additions.values())), self.upload_count

    def push(self):
        latest = api(self.base + "library/" + self.account)
        if latest.get("meta", {}).get("version") != 5 or any(
            latest.get(k, []) != v for k, v in self.original.items()
        ):
            raise ValueError("Collection changed since review")
        keys = list(self.upload)
        for i in range(0, len(keys), 100):
            batch = keys[i : i + 100]
            changes = self.changes if i + 100 >= len(keys) else {}
            delta = {
                "meta": {
                    "version": 5,
                    **{k: time.time_ns() // 1000000 for k in changes},
                },
                "addedOrUpdatedTracks": {k: self.upload[k] for k in batch},
                "addedTrackIds": batch,
                "updatedCollections": changes,
                "deletedTrackIds": [],
                "deletedCollectionNames": [],
            }
            api(self.base + "sync/" + self.account, "PUT", delta)

    def apply(self, db):
        for name, ids in self.additions.items():
            for key in ids:
                data = self.info.get(key) or {}
                item = Track(key, data.get("title") or key, data.get("author") or "Blu")
                db.set(item, **{self.fields[name][1]: time.time_ns()})


def cover_url(track, account):
    if len(track.key) == 11:
        return f"https://i.ytimg.com/vi/{track.key}/hqdefault.jpg"
    if track.key.startswith("nd-") and account:
        song = account.raw(track)
        key = account.cover_ids.get(track.key)
        if not key:
            key = account.call("getSong", id=song).get("song", {}).get("coverArt", song)
        return account.url("getCoverArt", id=key, size=480)
    return None


def cover_bytes(track, account):
    url = cover_url(track, account)
    if not url:
        return None
    return image_bytes(url)


def image_bytes(url):
    with build_opener(DirectOnly).open(check_url(url), timeout=6) as response:
        data = response.read(4194305)
        return data if len(data) <= 4194304 else None
