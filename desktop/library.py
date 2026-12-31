"""Device-only library and interruptible I/O for Blu Desktop."""

import json
import os
import re
import sqlite3
import time
import uuid
from dataclasses import dataclass
from http.client import HTTPException
from pathlib import Path
from urllib.parse import urlencode, urlsplit
from urllib.request import Request, urlopen

SEARCH = [
    "y.com.sb",
    "yt.chocolatemoo53.com",
    "invi.susurrando.com",
    "yt.omada.cafe",
    "watch.privacy.com.de",
]
STREAM = [
    "invidious.f5.si",
    "yt.chocolatemoo53.com",
    "invi.susurrando.com",
    "eu.yt.chocolatemoo53.com",
    "invidious.darkness.services",
]
LINK = re.compile(
    r"(?:[?&](?:s|v)=|youtu\.be/|/s/)([a-zA-Z0-9_-]{11})(?![a-zA-Z0-9_-])"
)


@dataclass(frozen=True)
class Track:
    key: str
    title: str
    artist: str

    def __post_init__(self):
        if not re.fullmatch(
            r"[a-zA-Z0-9_-]{11}|local-[a-f0-9]{32}|nd-[a-f0-9]{16}-[A-Za-z0-9_-]{1,170}",
            self.key,
        ):
            raise ValueError("Invalid track ID")

    @classmethod
    def imported(cls, path):
        return cls("local-" + uuid.uuid4().hex, Path(path).stem, "Imported audio")


class Library:
    def __init__(self, root):
        self.root = Path(root)
        self.root.mkdir(parents=True, exist_ok=True)
        self.db = sqlite3.connect(self.root / "library.db")
        self.db.row_factory = sqlite3.Row
        self.db.execute("""CREATE TABLE IF NOT EXISTS audio (
            key TEXT PRIMARY KEY, title TEXT, artist TEXT, favorite INTEGER DEFAULT 0,
            later INTEGER DEFAULT 0, played INTEGER DEFAULT 0, position INTEGER DEFAULT 0,
            state TEXT DEFAULT '', attempt INTEGER DEFAULT 0)""")
        for item in self.items("History"):
            if self.get(item, "state") == "saving":
                self.record(
                    item, "saved" if self.file(item).is_file() else "interrupted"
                )
        for partial in self.root.glob("*.part"):
            partial.unlink(missing_ok=True)

    def file(self, item):
        return self.root / (item.key + ".audio")

    def items(self, kind):
        order = {
            "Favorites": "favorite",
            "Listen later": "later",
            "Recent": "played",
            "Downloads": "attempt",
            "History": "attempt",
        }[kind]
        where = "state='saved'" if kind == "Downloads" else f"{order}>0"
        rows = self.db.execute(
            f"SELECT key,title,artist FROM audio WHERE {where} ORDER BY {order} DESC"
        )
        return [
            t
            for t in (Track(*row) for row in rows)
            if kind != "Downloads" or self.file(t).is_file()
        ]

    def picks(self, current=None):
        recent = self.items("Recent")
        played = {item.key for item in recent}
        saved = {item.key: item for item in self.items("Downloads")}
        favorites = {item.key: item for item in self.items("Favorites")}
        affinity = {}
        for item in [*recent[:24], *favorites.values()]:
            key = item.artist.casefold().removesuffix(" - topic")
            affinity[key] = affinity.get(key, 0) + 1
        pool = {**saved, **favorites, **{t.key: t for t in self.items("Listen later")}}

        def score(t):
            artist = t.artist.casefold().removesuffix(" - topic")
            return (
                t.key not in played,
                affinity.get(artist, 0),
                t.key in saved,
                t.key in favorites,
            )

        candidates = [
            t
            for t in pool.values()
            if t != current and (t.key in saved or len(t.key) == 11)
        ]
        return sorted(candidates, key=score, reverse=True)[:6]

    def get(self, t, field):
        row = self.db.execute("SELECT * FROM audio WHERE key=?", (t.key,)).fetchone()
        return row[field] if row else 0

    def set(self, t, **fields):
        if not fields.keys() <= {
            "favorite",
            "later",
            "state",
            "attempt",
            "played",
            "position",
        }:
            raise ValueError("Unknown field")
        with self.db:
            self.db.execute(
                "INSERT OR IGNORE INTO audio(key,title,artist) VALUES(?,?,?)",
                (t.key, t.title, t.artist),
            )
            for key, value in fields.items():
                self.db.execute(f"UPDATE audio SET {key}=? WHERE key=?", (value, t.key))

    def record(self, item, state):
        self.set(item, state=state, attempt=time.time_ns())

    def remove(self, item):
        self.file(item).unlink(missing_ok=True)
        self.record(item, "removed")
        if len(item.key) > 11 and item.key.startswith("local-"):
            self.set(item, played=0, favorite=0, later=0)


def check_url(url):
    parts = urlsplit(url)
    if parts.scheme != "https" or not parts.hostname or parts.username is not None:
        raise ValueError("Expected HTTPS")
    return url


def response(url):
    handle = urlopen(
        Request(check_url(url), headers={"Accept-Encoding": "identity"}), timeout=8
    )
    if handle.status != 200 or not handle.url.startswith("https://"):
        handle.close()
        raise OSError("Invalid response")
    return handle


def lookup(route, servers, custom, parse, cancel):
    for host in [custom] if custom else ["https://" + s for s in servers]:
        if cancel.is_set():
            raise InterruptedError
        try:
            with response(host + route) as reply:
                return parse(json.loads(reply.read(2 * 1024 * 1024)))
        except (
            OSError,
            HTTPException,
            ValueError,
            KeyError,
            TypeError,
            AttributeError,
        ):
            continue
    raise OSError("Provider unavailable")


def search(query, custom, cancel):
    match = LINK.search(query)
    if match:
        return [
            Track(
                match[1], re.sub(r"https?://\S+", "", query).strip() or match[1], "Blu"
            )
        ]

    def parse(data):
        if not isinstance(data, list):
            raise TypeError
        return [
            Track(row["videoId"], row["title"], row.get("author") or "")
            for row in data
            if row.get("title")
            and not row.get("liveNow")
            and re.fullmatch(r"[a-zA-Z0-9_-]{11}", row.get("videoId", ""))
        ][:50]

    return lookup(
        "/api/v1/search?" + urlencode({"type": "video", "q": query}),
        SEARCH,
        custom,
        parse,
        cancel,
    )


def stream(item, custom, cancel, account=None):
    if len(item.key) > 11 and item.key.startswith("nd-"):
        if not account:
            raise ValueError("Connect to Navidrome")
        return account.stream(item)
    if len(item.key) > 11 and item.key.startswith("local-"):
        raise FileNotFoundError

    def parse(data):
        audio = [
            f
            for f in data["adaptiveFormats"]
            if f.get("type", "").startswith("audio/")
            and f.get("url", "").startswith("https://")
        ]
        return check_url(max(audio, key=lambda f: int(f.get("bitrate", 0)))["url"])

    return lookup("/api/v1/videos/" + item.key, STREAM, custom, parse, cancel)


def transfer(item, custom, destination, source, cancel, progress, account=None):
    partial = destination.with_suffix(".part")
    try:
        with (
            open(source, "rb")
            if source
            else response(stream(item, custom, cancel, account))
        ) as src:
            total = (
                os.fstat(src.fileno()).st_size
                if source
                else int(src.headers.get("Content-Length", "0"))
            )
            if not source and src.headers.get_content_type().startswith(
                ("text/", "image/", "application/json")
            ):
                raise OSError
            received = 0
            notified = -1
            with partial.open("wb") as dst:
                while block := src.read(65536):
                    if cancel.is_set():
                        raise InterruptedError
                    dst.write(block)
                    received += len(block)
                    if time.monotonic() - notified >= 0.2:
                        progress(received, total)
                        notified = time.monotonic()
            if received == 0 or (total and total != received):
                raise OSError("Incomplete file")
        if cancel.is_set():
            raise InterruptedError
        partial.replace(destination)
    finally:
        partial.unlink(missing_ok=True)
