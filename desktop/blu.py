"""Blu desktop. Native Qt widgets, media playback and file dialogs."""

import json
import sys
import time
from bisect import bisect_right
from concurrent.futures import ThreadPoolExecutor
from datetime import datetime
from pathlib import Path
from threading import Event

from PySide6.QtCore import (
    QPropertyAnimation,
    QSettings,
    QSize,
    QStandardPaths,
    Qt,
    QTimer,
    QUrl,
    Signal,
)
from PySide6.QtGui import (
    QIcon,
    QImage,
    QKeySequence,
    QPainter,
    QPainterPath,
    QPixmap,
    QShortcut,
)
from PySide6.QtMultimedia import QAudioOutput, QMediaMetaData, QMediaPlayer
from PySide6.QtMultimediaWidgets import QVideoWidget
from PySide6.QtWidgets import (
    QApplication,
    QComboBox,
    QDialog,
    QFileDialog,
    QFormLayout,
    QGraphicsOpacityEffect,
    QGridLayout,
    QHBoxLayout,
    QInputDialog,
    QLabel,
    QLineEdit,
    QListWidget,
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
from shiboken6 import isValid

from connections import Cloud, Navidrome, cover_bytes, image_bytes, timed_text, video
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


PORTRAITS = [
    ("diamond", "Diamond Platnumz"),
    ("tems", "Tems"),
    ("alikiba", "Alikiba"),
    ("ayra", "Ayra Starr"),
    ("nandy", "Nandy"),
    ("burna", "Burna Boy"),
]


def crop(pixmap, side, portrait=False):
    result = QPixmap(side, side)
    result.fill(Qt.transparent)
    if pixmap.isNull():
        return result
    painter = QPainter(result)
    painter.setRenderHint(QPainter.Antialiasing)
    path = QPainterPath()
    if portrait:
        path.addEllipse(0, 0, side, side)
    else:
        path.addRoundedRect(0, 0, side, side, 10, 10)
    painter.setClipPath(path)
    scaled = pixmap.scaled(
        side, side, Qt.KeepAspectRatioByExpanding, Qt.SmoothTransformation
    )
    painter.drawPixmap(
        (side - scaled.width()) // 2,
        int((side - scaled.height()) * (0.28 if portrait else 0.5)),
        scaled,
    )
    painter.end()
    return result


class Cover(QLabel):
    def __init__(self, window, side):
        super().__init__()
        self.window = window
        self.side = side
        self.setFixedSize(side, side)
        self.set_track(None)

    def set_track(self, track):
        self.track = track
        self.loaded = False
        self.setPixmap(crop(self.window.windowIcon().pixmap(96, 96), self.side))

    def paintEvent(self, event):
        super().paintEvent(event)
        if self.track and not self.loaded:
            self.loaded = True
            self.window.cover(self.track)


class Blu(QMainWindow):
    result = Signal(object, object, object)
    progress = Signal(str, object, object)

    def __init__(self, folder):
        super().__init__()
        self.settings = QSettings("Blu", "Desktop")
        self.db = Library(folder)
        self.account = None
        self.merging = False
        self.server = self.settings.value("server", "")
        self.pool = ThreadPoolExecutor(4)
        self.art_pool = ThreadPoolExecutor(3)
        self.requests = set()
        self.catalog_images = {}
        try:
            self.profiles = {
                a["key"]: a
                for a in json.loads(
                    (ROOT / "public/artists/catalog.json").read_text(encoding="utf-8")
                )
            }
        except (OSError, ValueError, KeyError):
            self.profiles = {}
        self.art_root = self.db.root / "covers"
        self.art_root.mkdir(exist_ok=True)
        self.splash = None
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
        self.restore_position = False
        self.audio = QMediaPlayer(self)
        self.output = QAudioOutput(self)
        self.audio.setAudioOutput(self.output)
        self.audio.metaDataChanged.connect(self.embedded_art)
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
        brand.parentWidget().setStyleSheet("background:transparent;")
        mark = label("")
        mark.setStyleSheet("border-radius:18px;")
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
        top = panel(center, True)
        top.addWidget(self.search, 1)
        self.sources = QComboBox()
        self.sources.addItems(["Public search", "Navidrome"])
        self.sources.hide()
        self.sources.currentIndexChanged.connect(self.switch_source)
        top.addWidget(self.sources)
        self.lyrics_button = button("Lyrics", lambda: self.extras(False))
        self.video_button = button("Video", lambda: self.extras(True))
        top.addWidget(self.lyrics_button)
        top.addWidget(self.video_button)
        self.notice = label("", "dim")
        self.notice.setWordWrap(True)
        center.addWidget(self.notice)
        self.scroll = QScrollArea()
        self.scroll.setWidgetResizable(True)
        center.addWidget(self.scroll, 1)
        player = panel(box, True, "player")
        player.setContentsMargins(20, 14, 20, 14)
        self.bottom = player.parentWidget()
        self.playback_controls()
        self.artwork = Cover(self, 48)
        player.addWidget(self.artwork)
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
        self.portraits = []
        self.show_page("Browse")

    def playback_controls(self):
        self.bottom.setVisible(self.current is not None)
        self.lyrics_button.setVisible(self.current is not None)
        self.video_button.setVisible(
            self.current is not None
            and (len(self.current.key) == 11 or self.current.key.startswith("local-"))
        )

    def launch(self):
        self.splash = QWidget(self)
        self.splash.setAttribute(Qt.WA_TransparentForMouseEvents)
        self.splash.setGeometry(self.rect())
        self.splash.setStyleSheet("background:#1c1c1d;")
        column = QVBoxLayout(self.splash)
        column.addStretch()
        logo = label("")
        logo.setPixmap(self.windowIcon().pixmap(84, 84))
        column.addWidget(logo, 0, Qt.AlignCenter)
        column.addWidget(label("Blu", "title"), 0, Qt.AlignCenter)
        column.addStretch()
        effect = QGraphicsOpacityEffect(self.splash)
        self.splash.setGraphicsEffect(effect)
        self.fade = QPropertyAnimation(effect, b"opacity", self.splash)
        self.fade.setDuration(550)
        self.fade.setStartValue(1.0)
        self.fade.setKeyValueAt(0.48, 1.0)
        self.fade.setEndValue(0.0)

        def finish():
            self.splash.deleteLater()
            self.splash = None

        self.fade.finished.connect(finish)
        self.splash.show()
        self.fade.start()

    def embedded_art(self):
        if (
            not self.current
            or len(self.current.key) == 11
            or self.audio.source().isEmpty()
        ):
            return
        meta = self.audio.metaData()
        for key in [QMediaMetaData.CoverArtImage, QMediaMetaData.ThumbnailImage]:
            image = meta.value(key)
            if isinstance(image, QImage) and not image.isNull():
                self.store_cover(self.current, image)
                break

    def store_cover(self, track, image):
        pixels = image.scaled(480, 480, Qt.KeepAspectRatio, Qt.SmoothTransformation)
        try:
            pixels.save(str(self.art_root / (track.key + ".jpg")), "JPEG", 90)
            files = list(self.art_root.glob("*.jpg"))
            if len(files) > 300:
                for old in sorted(files, key=lambda f: f.stat().st_mtime)[:-280]:
                    old.unlink(missing_ok=True)
        except OSError:
            pass
        self.present_cover(track, QPixmap.fromImage(pixels))

    def present_cover(self, track, picture):
        if track == self.current and not picture.isNull():
            shade = (
                picture.toImage()
                .scaled(1, 1, Qt.IgnoreAspectRatio, Qt.SmoothTransformation)
                .pixelColor(0, 0)
            )
            hue = shade.hsvHue()
            if 180 <= hue <= 260 or shade.hsvSaturation() < 28:
                hue = 338
            shade.setHsv(hue, 91, 82)
            self.bottom.setStyleSheet(
                "QWidget#player{background:qlineargradient(x1:0,y1:0,x2:1,y2:0,stop:0 "
                + shade.name()
                + ",stop:0.8 #242326);}"
            )
        for label in self.findChildren(Cover):
            if label.track == track:
                label.setPixmap(crop(picture, label.side))

    def cover(self, track):
        if track.key in self.requests:
            return
        file = self.art_root / (track.key + ".jpg")
        if file.exists():
            cached = QPixmap(str(file))
            if not cached.isNull():
                self.present_cover(track, cached)
                return
        account = self.account
        if len(track.key) != 11 and not (
            account and track.key.startswith(account.prefix)
        ):
            return
        self.requests.add(track.key)

        def fetch(_):
            data = cover_bytes(track, account)
            if not data:
                return None
            image = QImage.fromData(data)
            if len(track.key) == 11:
                if image.size() == QSize(120, 90):
                    return None
                if image.width() * 3 == image.height() * 4:
                    size = image.width() * 9 // 16
                    image = image.copy(
                        (image.width() - size) // 2,
                        (image.height() - size) // 2,
                        size,
                        size,
                    )
            return image

        def ready(image, error):
            self.requests.discard(track.key)
            if not error and image is not None and not image.isNull():
                self.store_cover(track, image)

        self.run(fetch, ready, self.art_pool)

    def artist_profile(self, key, name):
        profile = self.profiles.get(key)
        if not profile or self.sources.currentIndex() != 0:
            self.find(name)
            return
        dialog = QDialog(self)
        dialog.setWindowTitle(name)
        dialog.setAttribute(Qt.WA_DeleteOnClose)
        dialog.resize(585, 655)
        outer = QVBoxLayout(dialog)
        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        outer.addWidget(scroll)
        body = QWidget()
        scroll.setWidget(body)
        content = QVBoxLayout(body)
        content.setContentsMargins(16, 16, 16, 16)
        head = panel(content, True)
        photo = QPixmap(str(ROOT / "public/artists" / (key + ".jpg")))
        face = label("")
        face.setPixmap(crop(photo, 86, True))
        head.addWidget(face)
        identity = panel(head, stretch=1)
        identity.addWidget(label(name, "section"))

        def search_for(title):
            dialog.accept()
            self.find((name + " " + title).strip())

        identity.addWidget(button("Search artist", lambda: search_for(""), "cta"))

        def choose(n):
            dialog.accept()
            self.start(matches, n)

        matches = [
            t
            for t in self.db.items("Downloads")
            if t.artist.casefold().removesuffix(" - topic") == name.casefold()
        ]
        if matches:
            content.addWidget(label("On device", "section"))
            for index, t in enumerate(matches[:5]):
                content.addWidget(
                    button("Play   ·   " + t.title[:48], lambda n=index: choose(n))
                )

        def release(row, album):
            b = QToolButton()
            b.setToolButtonStyle(
                Qt.ToolButtonTextUnderIcon if album else Qt.ToolButtonTextBesideIcon
            )
            b.setCursor(Qt.PointingHandCursor)
            b.setStyleSheet("QToolButton{padding:5px;font-size:13px;}")
            title = row["title"]
            b.setToolTip(title)
            b.setText(
                (
                    b.fontMetrics().elidedText(
                        title, Qt.ElideRight, 142 if album else 345
                    )
                    + ("\n" if album else "   ·   ")
                    + row["year"]
                ).replace("&", "&&")
            )
            size = 126 if album else 44
            b.setIconSize(QSize(size, size))
            b.clicked.connect(lambda checked=False: search_for(title))
            url = row["art"]

            def present(picture):
                if isValid(b):
                    b.setIcon(QIcon(crop(picture, 2 * size)))

            if url in self.catalog_images:
                present(self.catalog_images[url])
            else:
                present(photo)

                def ready(image, error):
                    if not error and image is not None and not image.isNull():
                        self.catalog_images[url] = QPixmap.fromImage(image)
                        present(self.catalog_images[url])

                if url.startswith("https://is1-ssl.mzstatic.com/image/thumb/"):
                    self.run(
                        lambda stop: QImage.fromData(image_bytes(url) or b""),
                        ready,
                        self.art_pool,
                    )
            return b

        content.addSpacing(12)
        content.addWidget(label("Albums & EPs", "section"))
        albums = panel(content, True)
        for row in profile["albums"]:
            albums.addWidget(release(row, True))
        content.addSpacing(12)
        content.addWidget(label("Track picks", "section"))
        content.addWidget(
            label("Apple Music catalog · Select a title to search Blu", "dim")
        )
        for row in profile["tracks"]:
            content.addWidget(release(row, False))
        content.addStretch()
        outer.addWidget(button("Close", dialog.reject))
        dialog.open()

    def featured(self, layout):
        layout.addWidget(label("Featured artists", "section"))
        self.grid = QGridLayout()
        layout.addLayout(self.grid)
        self.last_columns = 0
        for key, artist in PORTRAITS:
            b = QToolButton()
            b.setText(artist)
            b.setToolButtonStyle(Qt.ToolButtonTextUnderIcon)
            b.setToolTip(artist)
            b.setCursor(Qt.PointingHandCursor)
            b.setStyleSheet("QToolButton{padding:3px;font-size:13px;}")
            b.setIcon(
                QIcon(
                    crop(
                        QPixmap(str(ROOT / "public/artists" / (key + ".jpg"))),
                        180,
                        True,
                    )
                )
            )
            b.clicked.connect(
                lambda checked=False, k=key, q=artist: self.artist_profile(k, q)
            )
            self.portraits.append(b)

    def run(self, fn, done, executor=None):
        event = Event()

        def work():
            try:
                value = fn(event)
                error = None
            except Exception as exc:  # noqa: BLE001 - Qt workers report all failures on the UI thread
                value, error = None, exc
            self.result.emit(done, value, error)

        (executor or self.pool).submit(work)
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

        account = self.account if self.sources.currentIndex() == 1 else None
        event = self.run(
            lambda cancel: (
                account.search(query) if account else search(query, self.server, cancel)
            ),
            done,
        )
        self.search_task = event

    def resizeEvent(self, event):
        super().resizeEvent(event)
        if getattr(self, "splash", None):
            self.splash.setGeometry(self.rect())
        if hasattr(self, "cards"):
            self.size_cards()

    def size_cards(self):
        side = min(220, max(92, (self.width() - 382) // 4))
        for b in self.cards:
            b.setIconSize(QSize(side, side))
        if not self.portraits:
            return
        columns = 6 if self.width() >= 1020 else 3
        avatar = min(104, max(78, (self.width() - 400) // 7))
        for i, b in enumerate(self.portraits):
            b.setIconSize(QSize(avatar, avatar))
            if self.last_columns != columns:
                self.grid.addWidget(b, i // columns, i % columns, Qt.AlignHCenter)
        self.last_columns = columns

    def show_page(self, page):
        self.cards = []
        self.portraits = []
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
            layout.addSpacing(14)
            self.featured(layout)
            self.size_cards()
            layout.addSpacing(16)
            picks = self.db.picks(self.current)
            if picks:
                heading = panel(layout, True)
                heading.addWidget(label("For you", "section"), 1)
                heading.addWidget(
                    button("Play mix", lambda: self.start(picks, 0), "topic")
                )
                for i, item in enumerate(picks[:3]):
                    choice = panel(layout, True)
                    thumb = Cover(self, 42)
                    thumb.set_track(item)
                    choice.addWidget(thumb)
                    entry = button(item.title[:42], lambda n=i: self.start(picks, n))
                    entry.setToolTip(item.title)
                    entry.setMinimumWidth(16)
                    choice.addWidget(entry, 1)
                    choice.addWidget(label(item.artist[:24], "dim"))
                layout.addSpacing(12)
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
            cover = Cover(self, 46)
            cover.set_track(t)
            row.addWidget(cover)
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

    def switch_source(self):
        if self.search_task:
            self.search_task.set()
        self.results = []
        self.search.clear()
        self.search.setPlaceholderText(
            "Search Navidrome"
            if self.sources.currentIndex()
            else "Search audio or paste a Blu link"
        )
        if self.page == "Search":
            self.show_page("Browse")
        self.search.setFocus()

    def preferences(self):
        menu = QMenu(self)
        menu.addAction("Invidious server", self.provider)
        menu.addAction(
            "Photo credits",
            lambda: QMessageBox.information(
                self,
                "Photo credits",
                (ROOT / "public/artists/credits.txt").read_text(encoding="utf8"),
            ),
        )
        menu.addAction("Sync with Blu web", lambda: self.credentials(False))
        if self.account:
            menu.addAction("Disconnect Navidrome", self.disconnect_server)
        else:
            menu.addAction("Connect Navidrome", lambda: self.credentials(True))
        menu.exec(self.cursor().pos())

    def disconnect_server(self):
        self.sources.setCurrentIndex(0)
        self.sources.hide()
        self.account = None
        if (
            self.current
            and len(self.current.key) > 11
            and self.current.key.startswith("nd-")
        ):
            if self.play_task:
                self.play_task.set()
            self.audio.setSource(QUrl())
        self.notice.setText("Navidrome disconnected.")

    def credentials(self, personal):
        if self.merging:
            return
        dialog = QDialog(self)
        dialog.setWindowTitle("Navidrome" if personal else "Sync with Blu web")
        form = QFormLayout(dialog)
        address, user, password = QLineEdit(), QLineEdit(), QLineEdit()
        password.setEchoMode(QLineEdit.Password)
        if personal:
            form.addRow("HTTPS server", address)
        form.addRow("Username" if personal else "Account email", user)
        form.addRow("Password", password)
        form.addRow(
            label(
                "Sign in for this session."
                if personal
                else "Review Favorites and Listen later additions. Files and history stay here.",
                "dim",
            )
        )
        form.addRow(
            button("Connect" if personal else "Review additions", dialog.accept, "cta")
        )
        if not dialog.exec():
            password.clear()
            dialog.deleteLater()
            return
        try:
            if not user.text().strip() or not password.text():
                raise ValueError
            if personal:
                account = Navidrome(
                    address.text().strip(), user.text().strip(), password.text()
                )

                def connected(_, error):
                    if error:
                        self.notice.setText(
                            "Connection failed. Check your server and account."
                        )
                        return
                    self.account = account
                    self.sources.show()
                    self.sources.setCurrentIndex(1)
                    self.notice.setText("Connected to Navidrome")

                self.notice.setText("Connecting…")
                self.run(lambda _: account.call("ping"), connected)
            else:
                plan = Cloud(self.db, user.text(), password.text())
                self.merging = True

                def finish(_, error):
                    self.merging = False
                    if error:
                        self.notice.setText(
                            "Sync failed. Check your web account and review again."
                        )
                        return
                    plan.apply(self.db)
                    self.show_page(self.page)
                    self.notice.setText("Collections merged.")

                def review(counts, error):
                    if error:
                        finish(None, error)
                        return
                    if counts == (0, 0):
                        self.notice.setText("Collections are up to date.")
                        self.merging = False
                        return
                    if (
                        QMessageBox.question(
                            self,
                            "Merge collections",
                            f"Add {counts[0]} here and {counts[1]} to the web library? This can restore removed items.",
                        )
                        != QMessageBox.Yes
                    ):
                        self.merging = False
                        self.notice.clear()
                        return
                    self.run(lambda _: plan.push(), finish)

                self.notice.setText("Checking collections…")
                self.run(lambda _: plan.read(), review)
        except ValueError:
            self.notice.setText("Check your account and server details.")
        finally:
            password.clear()
            dialog.deleteLater()

    def extras(self, watch):
        t = self.current
        if not t:
            self.notice.setText("Choose a track first.")
            return
        dialog = QDialog(self)
        dialog.setWindowTitle(t.title)
        dialog.resize(690, 460)
        layout = QVBoxLayout(dialog)
        heading = label(t.title, "section")
        heading.setWordWrap(True)
        layout.addWidget(heading)
        hint = label("Preparing…", "dim")
        layout.addWidget(hint)
        timer = QTimer(dialog)
        timer.setInterval(220)
        local = self.db.file(t)
        task = None
        if watch:
            movie = QMediaPlayer(dialog)
            display = QVideoWidget()
            movie.setVideoOutput(display)
            layout.addWidget(display, 1)

            def ready(url, error):
                if task and task.is_set() or not dialog.isVisible():
                    return
                if error:
                    hint.setText("No playable video. Your audio is still available.")
                    return
                movie.setSource(url)
                movie.play()

            def status(value):
                if value in [QMediaPlayer.LoadedMedia, QMediaPlayer.BufferedMedia]:
                    hint.setText(
                        "" if movie.hasVideo() else "This file has no video track."
                    )
                elif value == QMediaPlayer.InvalidMedia:
                    hint.setText("Video could not be loaded.")

            movie.mediaStatusChanged.connect(status)
            if t.key.startswith("local-") and len(t.key) > 11 and local.is_file():
                QTimer.singleShot(
                    0, lambda: ready(QUrl.fromLocalFile(str(local)), None)
                )
            else:
                task = self.run(lambda stop: QUrl(video(t, self.server, stop)), ready)
        else:
            view = QListWidget()
            view.setStyleSheet(
                "QListWidget{border:0;font-size:19px;} QListWidget::item{padding:12px;} QListWidget::item:selected{background:#412e35;color:#f6b3c6;}"
            )
            view.setWordWrap(True)
            layout.addWidget(view, 1)
            times = []
            path = self.db.root / (t.key + ".lrc")

            def populate(lines, error=None):
                if not lines or error:
                    hint.setText("Import a timed .lrc file for this track.")
                    return
                hint.setText("Click a line to jump to it.")
                times[:] = [at for at, _ in lines]
                view.clear()
                view.addItems([words for _, words in lines])

            def load_words():
                file, _ = QFileDialog.getOpenFileName(
                    dialog, "Import lyrics", "", "Timed lyrics (*.lrc)"
                )
                if not file:
                    return
                try:
                    if Path(file).stat().st_size > 524288:
                        raise ValueError
                    content = Path(file).read_text(encoding="utf-8-sig")
                    words = timed_text(content)
                    if not words:
                        raise ValueError
                    path.write_text(content, encoding="utf-8")
                    populate(words)
                except (ValueError, OSError):
                    hint.setText(
                        "Select a UTF-8 LRC file under 512 KB with timestamps."
                    )

            if path.exists():
                populate(timed_text(path.read_text(encoding="utf-8")))
            elif self.account and t.key.startswith("nd-") and len(t.key) > 11:
                account = self.account
                task = self.run(
                    lambda _: account.lyrics(t),
                    lambda rows, err: (
                        populate(rows, err)
                        if not task.is_set() and dialog.isVisible() and not times
                        else None
                    ),
                )
            else:
                populate([])
            view.itemClicked.connect(
                lambda selected: self.audio.setPosition(times[view.row(selected)])
            )
            layout.addWidget(button("Import LRC", load_words))
        controls = panel(layout, True)
        controls.addWidget(button("Play / pause", self.toggle))
        slider = QSlider(Qt.Horizontal)
        slider.sliderReleased.connect(lambda: self.audio.setPosition(slider.value()))
        controls.addWidget(slider, 1)
        controls.addWidget(button("Close", dialog.reject))

        def follow():
            if self.current != t:
                dialog.reject()
                return
            now = self.audio.position()
            if not slider.isSliderDown():
                slider.setRange(0, self.audio.duration())
                slider.setValue(now)
            if watch:
                if (
                    movie.source().isEmpty()
                    or movie.mediaStatus() == QMediaPlayer.InvalidMedia
                ):
                    return
                if abs(movie.position() - now) > 600:
                    movie.setPosition(now)
                if movie.isPlaying() != self.audio.isPlaying():
                    movie.play() if self.audio.isPlaying() else movie.pause()
            else:
                i = bisect_right(times, now) - 1
                if i != view.currentRow():
                    view.setCurrentRow(i)
                    if i >= 0:
                        view.scrollToItem(view.item(i), QListWidget.PositionAtCenter)

        timer.timeout.connect(follow)
        timer.start()
        dialog.exec()
        timer.stop()
        if task:
            task.set()
        if watch:
            movie.stop()
        dialog.deleteLater()

    def provider(self):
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
            "Media (*.mp4 *.mov *.mp3 *.flac *.m4a *.aac *.ogg *.wav *.opus *.webm)",
        )
        for file in files:
            self.save(Track.imported(file), file)

    def save(self, t, source=None):
        if t.key in self.jobs or self.db.file(t).exists():
            return
        if len(t.key) > 11 and t.key.startswith("local-") and not source:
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
                self.account,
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
            self.artwork.set_track(None)
            self.playback_controls()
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
        self.bottom.setStyleSheet("")
        self.artwork.set_track(t)
        self.playback_controls()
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

            event = self.run(
                lambda cancel: stream(t, self.server, cancel, self.account), resolved
            )
            self.play_task = event

    def load(self, url):
        self.notice.clear()
        self.restore_position = True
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
        if status == QMediaPlayer.LoadedMedia and self.restore_position:
            self.restore_position = False
            resume = self.db.get(self.current, "position")
            if resume:
                self.audio.setPosition(resume)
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
        self.art_pool.shutdown(wait=False, cancel_futures=True)
        self.pool.shutdown(wait=False, cancel_futures=True)
        self.audio.stop()
        super().closeEvent(event)


if __name__ == "__main__":
    app = QApplication(sys.argv)
    app.setApplicationName("Blu")
    window = Blu(QStandardPaths.writableLocation(QStandardPaths.AppLocalDataLocation))
    window.show()
    if "--smoke-test" not in sys.argv:
        window.launch()
    if "--smoke-test" in sys.argv:

        def check():
            ok = not window.sheet.isNull() and not window.windowIcon().isNull()
            for name in window.nav:
                window.show_page(name)
            print("Blu screens loaded" if ok else "Missing resources")
            app.exit(0 if ok else 1)

        QTimer.singleShot(200, check)
    sys.exit(app.exec())
