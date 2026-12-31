"""Blu desktop. Native Qt widgets, media playback and file dialogs."""

import sys
import time
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from pathlib import Path
from threading import Event

from PySide6.QtCore import QSettings, QSize, QStandardPaths, Qt, QTimer, QUrl, Signal
from PySide6.QtGui import (
    QIcon,
    QKeySequence,
    QPainter,
    QPainterPath,
    QPixmap,
    QShortcut,
)
from PySide6.QtMultimedia import QAudioOutput, QMediaPlayer
from PySide6.QtWidgets import (
    QApplication,
    QFileDialog,
    QHBoxLayout,
    QInputDialog,
    QLabel,
    QLineEdit,
    QMainWindow,
    QMenu,
    QMessageBox,
    QPushButton,
    QScrollArea,
    QSlider,
    QToolButton,
    QVBoxLayout,
    QWidget,
)

from library import Library, Track, check_url, search, stream, transfer

ROOT = Path(getattr(sys, "_MEIPASS", Path(__file__).resolve().parent.parent))
STYLE = """
QWidget {background:#1c1c1d; color:#faf7f8; font:15px "Segoe UI","DejaVu Sans";}
QWidget#rail,QWidget#player {background:#242326;}
QLabel {background:transparent;}
QLabel#title {font-size:32px; font-weight:700;}
QLabel#section {font-size:19px; font-weight:600;}
QLabel#dim {color:#bdb8bc; font-size:13px;}
QPushButton, QToolButton {background:transparent;border:0;border-radius:10px;padding:10px;text-align:left;}
QToolButton {font-weight:600;}
QPushButton#topic {background:#302b2f;color:#ffd9e5;padding:15px;}
QPushButton:hover, QToolButton:hover, QMenu::item:selected {background:#393437;}
QPushButton:checked {background:#48353c;color:#f6b3c6;}
QPushButton#cta {color:#21191c;background:#f6b3c6;border-radius:19px;text-align:center;font-weight:600;}
QPushButton#cta:hover {background:#ffcede;}
QLineEdit,QMenu {background:#302d31;border:1px solid #433e42;border-radius:12px;padding:10px;}
QMenu::item {padding:10px;}
QScrollArea {border:0;}
QSlider::groove:horizontal {height:4px;background:#565055;border-radius:2px;}
QSlider::sub-page:horizontal {background:#f6b3c6;}
QSlider::handle:horizontal {background:#fff;width:12px;border-radius:6px;margin:-4px 0;}
QScrollBar:vertical {width:7px;background:transparent;}
QScrollBar::handle:vertical {background:#51494e;border-radius:3px;}
"""


def button(title, fn, style=""):
    b = QPushButton(title.replace("&", "&&"))
    b.setObjectName(style)
    b.clicked.connect(lambda _=False: fn())
    b.setCursor(Qt.PointingHandCursor)
    return b


def label(title, style=""):
    v = QLabel(title)
    v.setTextFormat(Qt.PlainText)
    v.setObjectName(style)
    return v


def clock(ms):
    return f"{ms // 60000}:{ms // 1000 % 60:02d}"


def panel(parent, horizontal=False, name="", stretch=0):
    view = QWidget()
    view.setObjectName(name)
    layout = QHBoxLayout(view) if horizontal else QVBoxLayout(view)
    layout.setContentsMargins(0, 0, 0, 0)
    parent.addWidget(view, stretch)
    return layout


class Blu(QMainWindow):
    result = Signal(object, object, object)
    progress = Signal(str, object, object)

    def __init__(self, folder):
        super().__init__()
        self.settings = QSettings("Blu", "Desktop")
        self.db = Library(folder)
        self.server = self.settings.value("server", "")
        self.pool = ThreadPoolExecutor(4)
        self.audio_clock = QTimer(self)
        self.jobs = {}
        self.counters = {}
        self.play_task = self.search_task = None
        self.current = None
        self.index = 0
        self.queue, self.results = [], []
        self.term = self.status = ""
        self.result.connect(self.completed)
        self.progress.connect(self.report)
        self.setWindowTitle("Blu")
        self.setWindowIcon(QIcon(str(ROOT / "public/logo/x192.png")))
        self.setMinimumSize(800, 560)
        self.resize(1120, 760)
        self.setStyleSheet(STYLE)
        self.sheet = QPixmap(str(ROOT / "src/features/Search/covers.webp"))
        self.audio = QMediaPlayer(self)
        self.output = QAudioOutput(self)
        self.audio.setAudioOutput(self.output)
        self.audio_clock.timeout.connect(self.bookmark)
        self.audio_clock.start(10000)
        self.audio.durationChanged.connect(self.duration)
        self.audio.positionChanged.connect(self.position)
        self.audio.playbackStateChanged.connect(self.state)
        self.audio.mediaStatusChanged.connect(self.media_status)
        self.audio.errorOccurred.connect(
            lambda *_: self.notice.setText(
                "Cannot play this audio. Try another source."
            )
        )
        root = QWidget()
        self.setCentralWidget(root)
        box = QVBoxLayout(root)
        box.setSpacing(0)
        box.setContentsMargins(0, 0, 0, 0)
        columns = panel(box, True, stretch=1)
        rail = panel(columns, name="rail")
        rail.parentWidget().setFixedWidth(194)
        rail.setContentsMargins(17, 24, 17, 22)
        brand = panel(rail, True)
        mark = label("")
        mark.setPixmap(
            QPixmap(str(ROOT / "public/logo/x192.png")).scaled(
                46, 46, Qt.KeepAspectRatio, Qt.SmoothTransformation
            )
        )
        brand.addWidget(mark)
        brand.addWidget(label("Blu", "title"), 1)
        rail.addSpacing(21)
        self.nav = {}
        for title in [
            "Browse",
            "Favorites",
            "Listen later",
            "Recent",
            "Downloads",
            "History",
            "Queue",
        ]:
            if title == "Favorites":
                rail.addSpacing(18)
                rail.addWidget(label("   LIBRARY", "dim"))
            b = button(title, lambda p=title: self.show_page(p))
            b.setCheckable(True)
            rail.addWidget(b)
            self.nav[title] = b
        rail.addStretch()
        rail.addWidget(button("Import audio", self.pick))
        rail.addWidget(button("Settings", self.preferences))
        center = panel(columns, stretch=1)
        center.setContentsMargins(26, 22, 26, 12)
        self.search = QLineEdit()
        self.search.setPlaceholderText("Search audio or paste a Blu link")
        self.search.returnPressed.connect(lambda: self.find(self.search.text()))
        center.addWidget(self.search)
        self.notice = label("", "dim")
        self.notice.setWordWrap(True)
        center.addWidget(self.notice)
        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        center.addWidget(self.scroll, 1)
        player = panel(box, True, "player")
        player.setContentsMargins(20, 14, 20, 14)
        self.now = label("Blu")
        self.now.setFixedWidth(175)
        player.addWidget(self.now)
        player.addWidget(button("❮", lambda: self.skip(-1)))
        self.play = button("Play", self.toggle, "cta")
        player.addWidget(self.play)
        player.addWidget(button("❯", lambda: self.skip(1)))
        self.elapsed = label("0:00", "dim")
        player.addWidget(self.elapsed)
        self.seek = QSlider(Qt.Horizontal)
        self.seek.sliderReleased.connect(
            lambda: self.audio.setPosition(self.seek.value())
        )
        player.addWidget(self.seek, 1)
        self.total = label("0:00", "dim")
        player.addWidget(self.total)
        vol = QSlider(Qt.Horizontal)
        vol.setRange(0, 100)
        vol.setValue(80)
        vol.setToolTip("Volume")
        vol.setFixedWidth(85)
        vol.valueChanged.connect(lambda value: self.output.setVolume(value / 100))
        self.output.setVolume(0.8)
        player.addWidget(vol)
        QShortcut(QKeySequence("Ctrl+F"), self, activated=self.search.setFocus)
        QShortcut(QKeySequence("Ctrl+O"), self, activated=self.pick)
        QShortcut(QKeySequence("Media Play"), self, activated=self.toggle)
        self.cards = []
        self.show_page("Browse")

    def run(self, fn, done):
        event = Event()

        def work():
            try:
                value = fn(event)
                error = None
            except Exception as exc:
                value, error = None, exc
            self.result.emit(done, value, error)

        self.pool.submit(work)
        return event

    def completed(self, done, value, error):
        done(value, error)

    def find(self, query):
        if not query.strip():
            return
        self.search.setText(query)
        if self.search_task:
            self.search_task.set()
        self.results = []
        self.term = query
        self.status = "Searching…"
        self.show_page("Search")

        def done(values, error):
            if event.is_set():
                return
            self.results = values or []
            self.status = (
                "Search unavailable. Check your connection or server." if error else ""
            )
            if self.page == "Search":
                self.show_page("Search")

        event = self.run(lambda cancel: search(query, self.server, cancel), done)
        self.search_task = event

    def resizeEvent(self, event):
        super().resizeEvent(event)
        if hasattr(self, "cards"):
            self.size_cards()

    def size_cards(self):
        side = min(220, max(92, (self.width() - 382) // 4))
        for b in self.cards:
            b.setIconSize(QSize(side, side))

    def show_page(self, page):
        self.cards = []
        self.page = page
        for name, b in self.nav.items():
            b.setChecked(name == page)
        self.counters.clear()
        view = QWidget()
        layout = QVBoxLayout(view)
        layout.setContentsMargins(0, 0, 6, 10)
        self.scroll.setWidget(view)
        header = panel(layout, True)
        header.addWidget(
            label("Download history" if page == "History" else page, "title"), 1
        )
        if page == "Browse":
            layout.addSpacing(10)
            shelf = panel(layout, True)
            for index, title in [
                (1, "Bongo Flava"),
                (0, "Afrobeats"),
                (2, "Amapiano"),
                (5, "Hip-hop"),
            ]:
                b = QToolButton()
                b.setText(title)
                b.setToolButtonStyle(Qt.ToolButtonTextUnderIcon)
                art = QPixmap(264, 264)
                art.fill(Qt.transparent)
                path = QPainterPath()
                path.addRoundedRect(0, 0, 264, 264, 22, 22)
                painter = QPainter(art)
                painter.setRenderHint(QPainter.Antialiasing)
                painter.setClipPath(path)
                painter.drawPixmap(
                    0, 0, self.sheet.copy(index % 3 * 264, index // 3 * 264, 264, 264)
                )
                painter.end()
                b.setIcon(QIcon(art))
                self.cards.append(b)
                b.setIconSize(QSize(116, 116))
                b.clicked.connect(
                    lambda checked=False, name=title: self.find(name + " hits")
                )
                shelf.addWidget(b)
            self.size_cards()
            layout.addSpacing(16)
            layout.addWidget(label("Explore", "section"))
            topics = panel(layout, True)
            for name in ["Tanzania spotlight", "Swahili podcasts", "Late night jazz"]:
                topics.addWidget(
                    button(name, lambda term=name: self.find(term), "topic")
                )
            layout.addSpacing(16)
            layout.addWidget(label("Recently played", "section"))
            items = self.db.items("Recent")[:8]
        elif page == "Search":
            items = self.results
        elif page == "Queue":
            items = list(self.queue)
        else:
            items = self.db.items(page)
        if page == "Downloads":
            header.addWidget(button("Import audio", self.pick))
        if page != "History" and items:
            header.addWidget(button("Play all", lambda: self.start(items, 0), "cta"))
        if not items:
            hint = (
                "Save audio from Search or import a file to play offline."
                if page in ("Browse", "Downloads")
                else "Nothing here yet."
            )
            layout.addWidget(
                label(
                    (self.status or "No results") if page == "Search" else hint, "dim"
                )
            )
        for i, t in enumerate(items):
            row = panel(layout, True)
            track = button(t.title[:56], lambda n=i: self.start(items, n))
            track.setToolTip(t.title)
            track.setMinimumWidth(20)
            row.addWidget(track, 2)
            if page == "History":
                date = datetime.fromtimestamp(self.db.get(t, "attempt") / 1e9).strftime(
                    "%d %b %H:%M"
                )
                sub = label(f"{self.db.get(t, 'state').capitalize()} · {date}", "dim")
                track.setEnabled(self.db.file(t).exists())
            else:
                sub = label(t.artist, "dim")
            sub.setMinimumWidth(10)
            row.addWidget(sub, 1)
            if t.key in self.jobs:
                self.counters[t.key] = sub
                row.addWidget(button("Cancel", self.jobs[t.key].set))
            elif page == "History" and not self.db.file(t).exists():
                row.addWidget(button("Retry", lambda t=t: self.save(t)))
            else:
                more = button("•••", lambda t=t: self.menu(t))
                more.setAccessibleName("More options")
                row.addWidget(more)
        layout.addStretch()

    def menu(self, t):
        menu = QMenu(self)
        if self.db.file(t).exists():
            menu.addAction("Remove offline copy", lambda: self.remove(t))
        else:
            menu.addAction("Save offline", lambda: self.save(t))
        for field, name in [("favorite", "Favorites"), ("later", "Listen later")]:
            menu.addAction(
                ("Remove from " if self.db.get(t, field) else "Add to ") + name,
                lambda checked=False, key=field: self.mark(t, key),
            )
        menu.addAction("Add to queue", lambda: self.queue.append(t))
        menu.exec(self.cursor().pos())

    def mark(self, item, flag):
        self.db.set(item, **{flag: 0 if self.db.get(item, flag) else time.time_ns()})
        self.show_page(self.page)

    def preferences(self):
        value, ok = QInputDialog.getText(
            self,
            "Settings",
            "HTTPS Invidious server · leave empty for public servers",
            text=self.server,
        )
        if not ok:
            return
        try:
            value = value.strip().rstrip("/")
            if value:
                check_url(value)
            self.server = value
            self.settings.setValue("server", value)
        except ValueError:
            self.notice.setText("Enter an HTTPS address.")

    def pick(self):
        files, _ = QFileDialog.getOpenFileNames(
            self,
            "Import audio",
            "",
            "Audio (*.mp3 *.flac *.m4a *.aac *.ogg *.wav *.opus *.webm)",
        )
        for file in files:
            self.save(Track.imported(file), file)

    def save(self, t, source=None):
        if t.key in self.jobs or self.db.file(t).exists():
            return
        if t.key.startswith("local-") and not source:
            self.pick()
            return
        self.db.record(t, "saving")
        path = self.db.file(t)

        def done(_, error):
            self.jobs.pop(t.key, None)
            state = (
                "cancelled"
                if isinstance(error, InterruptedError)
                else "failed"
                if error
                else "saved"
            )
            self.db.record(t, state)
            self.notice.setText(f"{state.capitalize()}  ·  {t.title}")
            self.show_page(self.page)

        self.jobs[t.key] = self.run(
            lambda stop: transfer(
                t,
                self.server,
                path,
                source,
                stop,
                lambda done, total: self.progress.emit(t.key, done, total),
            ),
            done,
        )
        self.show_page("History")

    def report(self, key, received, total):
        if key in self.counters:
            amount = f"{received / 1048576:.1f} MB"
            self.counters[key].setText(
                f"{min(99, received * 100 // total)}%  ·  {amount}" if total else amount
            )

    def remove(self, t):
        if (
            QMessageBox.question(self, "Blu", "Remove this offline copy?")
            != QMessageBox.Yes
        ):
            return
        if self.current == t:
            self.audio.setSource(QUrl())
            self.current = None
            self.now.setText("Blu")
        try:
            self.db.remove(t)
            self.show_page(self.page)
        except OSError:
            self.notice.setText("Could not remove file.")

    def start(self, items, index):
        if not items:
            return
        if self.current:
            self.bookmark()
        if self.play_task:
            self.play_task.set()
        self.queue = list(items)
        self.index = index % len(items)
        self.current = t = items[self.index]
        self.audio.stop()
        self.audio.setSource(QUrl())
        self.now.setText(self.now.fontMetrics().elidedText(t.title, Qt.ElideRight, 170))
        self.now.setToolTip(t.title + " · " + t.artist)
        self.notice.clear()
        file = self.db.file(t)
        if file.exists():
            self.load(QUrl.fromLocalFile(str(file)))
        else:
            self.notice.setText("Getting audio ready…")

            def resolved(url, error):
                if event.is_set():
                    return
                if error:
                    self.notice.setText(
                        "Audio unavailable. Check your server or play a download."
                    )
                else:
                    self.load(QUrl(url))

            event = self.run(lambda cancel: stream(t, self.server, cancel), resolved)
            self.play_task = event

    def load(self, url):
        self.notice.clear()
        self.audio.setSource(url)
        self.audio.play()

    def bookmark(self):
        if self.current and 0 < self.audio.position() < self.audio.duration() - 2000:
            self.db.set(self.current, position=self.audio.position())

    def skip(self, direction):
        if self.queue:
            self.start(self.queue, self.index + direction)

    def toggle(self):
        if self.audio.isPlaying():
            self.audio.pause()
        elif self.audio.source().isEmpty():
            self.skip(0)
        else:
            self.audio.play()

    def media_status(self, status):
        if not self.current:
            return
        if status == QMediaPlayer.LoadedMedia:
            self.audio.setPosition(self.db.get(self.current, "position"))
        elif status == QMediaPlayer.EndOfMedia:
            self.db.set(self.current, position=0)
            if self.index + 1 < len(self.queue):
                QTimer.singleShot(0, lambda: self.skip(1))

    def state(self, state):
        playing = state == QMediaPlayer.PlayingState
        self.play.setText("Pause" if playing else "Play")
        if playing and self.current:
            self.db.set(self.current, played=time.time_ns())
        if state == QMediaPlayer.PausedState:
            self.bookmark()

    def duration(self, ms):
        self.seek.setRange(0, ms)
        self.total.setText(clock(ms))

    def position(self, ms):
        self.elapsed.setText(clock(ms))
        if not self.seek.isSliderDown():
            self.seek.setValue(ms)

    def closeEvent(self, event):
        self.bookmark()
        for job in [self.search_task, self.play_task, *self.jobs.values()]:
            if job:
                job.set()
        self.pool.shutdown(wait=False, cancel_futures=True)
        self.audio.stop()
        super().closeEvent(event)


if __name__ == "__main__":
    app = QApplication(sys.argv)
    app.setApplicationName("Blu")
    window = Blu(QStandardPaths.writableLocation(QStandardPaths.AppLocalDataLocation))
    window.show()
    if "--smoke-test" in sys.argv:

        def check():
            ok = not window.sheet.isNull() and not window.windowIcon().isNull()
            for name in window.nav:
                window.show_page(name)
            print("Blu screens loaded" if ok else "Missing resources")
            app.exit(0 if ok else 1)

        QTimer.singleShot(200, check)
    sys.exit(app.exec())
