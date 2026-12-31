import os

os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
import tempfile
import time
import unittest
import wave
from pathlib import Path
from threading import Event

from PySide6.QtWidgets import QApplication

from blu import Blu
from library import Library, Track, search, transfer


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
        self.wait(lambda: window.audio.duration() == 10000)
        window.audio.setPosition(3200)
        self.wait(lambda: window.audio.position() >= 3000)
        window.toggle()
        window.close()
        self.assertEqual(Library(self.root).items("History"), [self.t])
        self.assertTrue(self.audio.exists())


if __name__ == "__main__":
    unittest.main()
