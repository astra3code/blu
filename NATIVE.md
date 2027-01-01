# Blu native previews

Android 1.6 · Apple and Qt desktop 1.3

These are separate applications in the Blu repository. They use system media players or Qt Multimedia, without a browser or a WebView. The website continues to build independently. The applications use the same genre art, link format and Invidious search and streaming contract as the web client.

## Launch and artwork

Blu welcomes you with its rose waveform on charcoal. The launch screen does not wait for a network response. Choose a featured artist in Browse to see releases, track picks and matching audio on your device. Select a release or track pick to search. Photos come from Wikimedia Commons and are included with the apps. See **Settings → Photo credits** or [the credits file](public/artists/credits.txt) for photographers, sources and licenses.

On Android, Browse shows recently played covers when listening history is enabled. Browse defaults to Global Trending. Switch to Tanzania for the local chart. See all opens the full list. Blu reads public chart metadata from [Apple Music Top 100 Global](https://music.apple.com/us/playlist/top-100-global/pl.d25f5d1181894928af76c85c967f8f31) and the Tanzania most-played feed. Only titles, artists and cover addresses are cached for chart display. Blu refreshes them after six hours on the next visit and retains the previous list if a feed goes down. The global page format can change. Tapping a chart entry searches Blu for that artist and title. Blu starts a matching public result when the title and artist match, or shows the alternatives for review. The offline message opens Downloads. Android also supplies artwork to the media session for compatible lock screens and notifications.

Public track thumbnails use the corresponding video ID on the YouTube image CDN. Private tracks never use that CDN. Navidrome images come from the connected server, and compatible local files can supply embedded cover art. The desktop player reads embedded artwork as media loads. Thumbnails are cached separately from audio, so offline covers can disappear after cache cleanup. Items without an image retain the Blu waveform.

The six profiles use a snapshot of Apple Music catalog metadata in [catalog.json](public/artists/catalog.json). The picks are editorial selections. Cover images load from Apple’s image servers on demand, with the artist portrait as a fallback. The snapshot contains no audio. The availability of public search results depends on the search provider.

## For you

Blu ranks items from Favorites, Listen later and Downloads on the device. It favors unplayed items and familiar artists and skips the current track. Imported and private items are eligible only when saved. On Android, **Settings → Playback** lets you turn off recommendations, listening history or cover colors. Turning off history excludes past plays from the mix. When offline, Android recommends downloaded items only.

On Android, For you blends up to 24 distinct library items, recent plays, chart entries and featured artist picks. Tap the circular arrows to refresh or See all to browse the full list. The app fetches public charts without sending your library. Choosing a suggested recording sends its public artist and title to search. Private search keeps public charts and suggestions out of the mix.

## Android playback recovery

Blu checks the local file first. Public playback uses provider-hosted and regular audio options, remembering which public server last started playback for this session. A rejected or stalled source triggers another attempt with a fresh decoder. There are at most six decoder attempts and a 32-second startup deadline. Pausing, skipping and stopping invalidate earlier callbacks. A custom server stays exclusive. Navidrome and imported tracks never use the public resolver.

If all options fail, Retry starts a new selection. The alternate action opens Downloads, Settings or the original public YouTube page, depending on the source and connection. External playback requires an explicit tap. The availability of public streaming depends on third-party services.

## Android video

Open **Now playing → Video**. Rotate the phone or tap the full screen icon. Tap the picture in landscape to show or hide the controls. Fit shows the complete frame. Fill crops the edges to fill the screen. When you open video, Blu releases the audio decoder and holds the playback position. The Media3 video player starts sound after both tracks are selected and the first frame is rendered. The video clock drives phone media controls, the seek bar and the 10-second buttons. Close or **Back to audio** returns to the same point, preserving a pause.

- **Auto** prefers a compatible MP4 with sound in the 360p to 480p range on metered connections or up to 720p otherwise. When the source provides separate picture and audio tracks, Blu plays both in one synchronized player. The Auto badge displays the decoded height once a frame is rendered. The resolution menu shows candidates reported by the provider. Tap a specific resolution to keep that choice for this session or **Try Auto** to allow alternatives.
- Blu can reuse a track’s video links for three minutes after the audio lookup. The links are held in memory. Public video needs a connection even for saved audio. A local video file with audio plays from storage at its original resolution.
- Blu allows 5.5 seconds for initial progress and can renew that allowance once when the player selects both tracks. Startup allows up to five decoder attempts within 16 seconds. A stall lasting eight seconds after playback starts also triggers recovery. **Retry** requests fresh links. A provider can omit video, reject an expired address or return formats the device cannot play.

## Android player controls

- Use the track menu to choose Play next or Add to queue. Shuffle keeps the current track playing and restores the original order when switched off. Repeat cycles through all tracks, the current track and off.
- Swipe left or right on the cover or mini player to change tracks in a queue. Swipe down on the cover to minimize and up on the mini player to reopen it. On iPhone and iPad, swipe sideways on the audio cover.
- Open **Settings → Sound & sleep timer** or tap the equalizer or moon in Now playing. Choose Flat, Bass, Voice or Bright, or adjust the five frequency sliders. Changes are stored on this device. The equalizer starts off and applies only to Blu’s audio session. Available bands and gain limits depend on the output device. Unsupported devices retain the original audio.
- Choose 15, 30 or 60 minutes to pause playback automatically. Select Off to cancel. The timer follows the playback service across tracks and clears when the service stops.

## Try the player

1. Use **Import audio** to select an audio or video file you own. Videos need an audio track. Blu copies the file into its private application data folder. You can import a browser export by choosing it in the system file picker.
2. Open **Downloads** and play a saved track. On Android, use **History** inside Downloads to review attempts. On desktop use **History** in the sidebar. On Apple devices choose **Download history**.
3. Close Blu, disconnect from the network and reopen Downloads. Playback of saved tracks reads the local copy first. Removing a copy does not remove your original file.
4. Search by artist or title, or paste a Blu link with a track ID in the form `?s=abcdefgh123`. Android can also receive a link from the website using the system Share menu.
5. Use the track menu to save available audio, favorite an item, add it to Listen later, or add it to the queue. Only download media you have permission to keep.

A device has its own library, listening history and file storage. Browser storage is isolated from native applications. A browser export can be imported, but a browser-private offline cache cannot be read directly. Removing the application or clearing application data may remove local files.

## Player and connections

- **Video** starts from the current playback position. Open it from Now playing or the desktop playback controls. A local video with an audio track can play offline. Opening a public video uses a separate network stream even if its audio is saved. The format depends on the provider and device. Closing video returns to audio playback.
- **Lyrics** highlights the current line. Select a line to seek. Choose **Import LRC** for a UTF-8 timed text file up to 512 KiB. The file stays paired with that track on this device. Blu reads timestamps like `[01:23.45]`, multiple timestamps on one line, and the LRC offset. For connected Navidrome tracks, Blu can also request synchronized text from the server when you open Lyrics.
- **Settings → Navidrome** connects to an HTTPS server with a username and password. Use the search selector to switch between that server and public search. Blu keeps the login token in memory for this session. Saved tracks can still play offline after disconnecting. To stream a private track again, reconnect to its original server and account.
- **Settings → Sync with Blu web** looks for an existing Blu web library and previews how many public items would be added to Favorites and Listen later in each direction. Choose **Merge** to confirm. It can restore previously removed items. It skips imported and Navidrome tracks, download records, files, listening history and other playlists. Sync is manual. Each device needs its own review.
- The sync client derives the same account identifier locally as the website and sends it to the web service. Treat this identifier as a credential. Public track IDs, titles and authors can be added to the shared catalog. The client checks for changes after review, but the service has no atomic compare-and-swap for a collection. Avoid editing lists on another device during a merge. Retry after a failed transfer to review outstanding additions.

## Android

Android 8 or newer. Install the repository dependencies from the repository root with `bun install` to make the existing Remix Icon font available. Open `android` in Android Studio with JDK 17 or later, SDK 36 and Gradle 8.13. Run the app target or build with `gradle -p android :app:assembleDebug`. The debug package has a separate identifier ending in `.preview`. Configure your own signing identity for distribution.

The native services manage media notifications, lock-screen playback, audio focus and user-initiated background transfers. Files are copied through the system picker without a broad storage permission. The interface follows the system language for English and Kiswahili.

Run the native screen, player and sync tests with `gradle -p android :app:testDebugUnitTest`. The small JVM checks below can also run independently from the repository root.

```sh
javac -d android/build/check android/app/src/main/java/site/astrapanel/blu/Track.java android/checks/TrackCheck.java
java -ea -cp android/build/check site.astrapanel.blu.TrackCheck
```

## iPhone, iPad and Mac

Open `apple/Blu.xcodeproj` with Xcode 16 or later. Select the Blu target and an iOS 17+ simulator or macOS 14+ destination. For a physical iPhone, choose an Apple development team and an available application identifier. The target uses SwiftUI, AVPlayer, media commands, the system document importer and private Application Support storage. App Store branding, provisioning and release signing remain separate release tasks.

Run the portable link, timing, account, merge and persistence checks with Swift 6.

```sh
swiftc apple/Blu/Catalog.swift apple/Checks.swift -o /tmp/blu-checks
/tmp/blu-checks
```

## Windows and Linux

Use Python 3.12 in a virtual environment and install the pinned Qt for Python runtime. From the repository root, with the environment active, run the following commands.

```sh
python -m pip install -r desktop/requirements.txt
python desktop/blu.py
python desktop/test_blu.py
python desktop/blu.py --smoke-test
```

Use Ctrl+O for file import and Ctrl+F for search. The Linux preview was built for x86-64 on Debian 13. Extract it before launching Blu. The Windows x64 preview includes a Python runtime. Extract the full folder and use `Launch Blu.cmd`.

## Behavior and limits

- Streaming and online search require a working provider. Public providers receive search queries or track identifiers when requested. Choose a custom HTTPS Invidious origin in settings to use that origin for lookups. Media URLs returned by a provider may use another HTTPS host. Local playback does not need a provider.
- Only completed transfers enter the saved list. An interrupted attempt can be retried. File import retries require selecting the original again. Keep the app open while downloading on desktop and Apple devices. Android uses a foreground transfer service.
- Format support depends on the platform. The Apple client selects MPEG audio or MP4 audio and may be unable to play a WebM export. Use a compatible local file, such as AAC in M4A, MP3 or WAV.
- The Apple and desktop interfaces are currently in English. The preview includes no automatic cloud sync, public lyrics lookup or offline public video download. The website and each native application manage their own copies of files.
