import os

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
import tempfile
import time
import unittest
import wave
from pathlib import Path
from threading import Event
from unittest.mock import patch

from PySide6.QtCore import QTimer
from PySide6.QtWidgets import QApplication, QDialog, QListWidget, QToolButton

from blu import Blu
from connections import Cloud, Navidrome, cover_url, timed_text
from library import Library, Track, search, stream, transfer


class Desktop(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.app = QApplication.instance() or QApplication([])

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.root = Path(self.tmp.name)
        self.audio = self.root / "Silent fixture.wav"
        with wave.open(str(self.audio), "wb") as w:
            w.setparams((1, 2, 8000, 0, "NONE", ""))
            w.writeframes(bytes(160000))
        self.t = Track.imported(self.audio)

    def tearDown(self):
        self.tmp.cleanup()

    def wait(self, test):
        for _ in range(300):
            self.app.processEvents()
            if test():
                return
            time.sleep(0.01)
        self.fail("Timed out")

    def test_cancel(self):
        flag = Event()
        flag.set()
        file = self.root / "item.audio"
        with self.assertRaises(InterruptedError):
            transfer(self.t, "", file, self.audio, flag, lambda *_: None)
        self.assertFalse(file.exists() or file.with_suffix(".part").exists())

    def test_share_validation(self):
        found = search("Demo https://example.com/?s=abcdefgh123", "", Event())
        self.assertEqual(found, [Track("abcdefgh123", "Demo", "Blu")])
        with self.assertRaises(ValueError):
            Track("../file.mp3", "", "")

    def test_nav(self):
        account = Navidrome("https://example.org/sub", "me", "example-password")
        with patch(
            "connections.api",
            return_value={
                "subsonic-response": {
                    "status": "ok",
                    "searchResult3": {"song": [{"id": "42", "title": "Private"}]},
                }
            },
        ):
            item = account.search("test")[0]
        self.assertEqual(account.raw(item), "42")
        self.assertNotIn("example-password", account.stream(item))
        with patch("library.lookup") as public:
            with self.assertRaises(ValueError):
                stream(item, "", Event())
            with self.assertRaises(ValueError):
                Navidrome("https://another.example", "me", "example-password").stream(
                    item
                )
            public.assert_not_called()

    def test_sync(self):
        db = Library(self.root)
        for t in [
            self.t,
            Track("nd-0123456789abcdef-NDI", "Private", "Test"),
            Track("abcdefgh123", "Public", "Test"),
        ]:
            db.set(t, favorite=1)
        db.set(Track("abcdefgh126", "History", "Test"), played=100)
        snapshot = {
            "meta": {"version": 5, "tracks": 1},
            "listenLater": ["abcdefgh124"],
            "tracks": {},
        }
        plan = Cloud(db, "test@example.org", "example")
        with patch(
            "connections.api",
            side_effect=[
                snapshot,
                {"tracks": {"abcdefgh124": {"title": "Remote", "author": "Test"}}},
                dict(snapshot, favorites=["abcdefgh125"]),
            ],
        ) as mock:
            self.assertEqual(plan.read(), (1, 1))
            with self.assertRaises(ValueError):
                plan.push()
            self.assertEqual(mock.call_count, 3)
        with patch("connections.api", side_effect=[snapshot, {}]) as mock:
            plan.push()
            payload = mock.call_args.args[2]
            self.assertEqual(payload["addedTrackIds"], ["abcdefgh123"])
            self.assertEqual(
                payload["updatedCollections"], {"favorites": ["abcdefgh123"]}
            )
            plan.apply(db)
            self.assertEqual(db.items("Listen later")[0].title, "Remote")

    def test_timing(self):
        self.assertEqual(
            timed_text("[offset:100]\n[00:01.2][00:03.045]A\n[00:02]B"),
            [(1100, "A"), (1900, "B"), (2945, "A")],
        )

    def test_portraits_and_artwork(self):
        self.assertIsNone(cover_url(self.t, None))
        self.assertIsNone(
            cover_url(Track("nd-0123456789abcdef-NDI", "Me", "Test"), None)
        )
        public = Track("abcdefgh123", "Test", "Artist")
        self.assertEqual(
            cover_url(public, None), "https://i.ytimg.com/vi/abcdefgh123/hqdefault.jpg"
        )
        w = Blu(self.root)
        w.resize(800, 620)
        w.show()
        self.app.processEvents()
        self.assertTrue(w.bottom.isHidden())
        self.assertTrue(all(b.isVisible() for b in w.portraits))
        self.assertEqual(len(w.portraits), 6)
        with patch(
            "blu.cover_bytes",
            return_value=(
                Path(__file__).parents[1] / "public/artists/tems.jpg"
            ).read_bytes(),
        ) as request:
            w.cover(public)
            w.cover(public)
            self.wait(lambda: not w.requests)
            w.cover(public)
            self.assertEqual(request.call_count, 1)
            self.assertTrue((w.art_root / (public.key + ".jpg")).exists())
        w.close()

    def test_profile_and_local_picks(self):
        window = Blu(self.root)
        self.assertEqual(len(window.profiles), 6)
        window.show()
        with (
            patch("blu.image_bytes", return_value=b""),
            patch.object(window, "find") as find,
        ):
            window.portraits[0].click()
            self.app.processEvents()
            view = window.findChild(QDialog)
            titles = view.findChildren(QToolButton)
            self.assertEqual(len(titles), 6)
            next(b for b in titles if b.text().startswith("Jeje")).click()
            find.assert_called_once_with("Diamond Platnumz Jeje")
        a = Track("abcdefgh123", "Favorite", "Artist")
        b = Track("abcdefgh124", "Later", "Artist")
        window.db.set(a, favorite=42, played=100)
        window.db.set(b, later=32, favorite=33)
        window.db.set(self.t, favorite=44)
        self.assertEqual(window.db.picks(), [b, a])
        self.assertEqual(window.db.picks(b), [a])
        window.close()

    def test_offline(self):
        window = Blu(self.root)
        window.show()
        window.save(self.t, self.audio)
        self.wait(lambda: not window.jobs)
        self.assertEqual(window.db.items("Downloads"), [self.t])
        window.mark(self.t, "favorite")
        window.close()
        window = Blu(self.root)
        window.show()
        for page in window.nav:
            window.show_page(page)
        self.assertEqual(window.db.items("Favorites"), [self.t])
        window.start(window.db.items("Downloads"), 0)
        self.wait(
            lambda: (
                window.audio.duration() == 10000
                and window.audio.isSeekable()
                and window.audio.isPlaying()
            )
        )
        window.toggle()
        window.audio.setPosition(3200)
        self.wait(lambda: window.audio.position() >= 3000)
        (self.root / (self.t.key + ".lrc")).write_text("[00:00]Test A\n[00:02]Test B")
        selections = []

        def dismiss():
            dialog = self.app.activeModalWidget()
            lines = dialog.findChild(QListWidget)
            if lines:
                selections.append(lines.currentRow())
            dialog.reject()

        for watch in (False, True):
            QTimer.singleShot(460, dismiss)
            window.extras(watch)
        self.assertEqual(selections, [1])
        window.close()
        self.assertEqual(Library(self.root).items("History"), [self.t])
        self.assertTrue(self.audio.exists())


if __name__ == "__main__":
    unittest.main()
