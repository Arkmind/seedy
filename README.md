<h1 align="center">Seedy</h1>

<p align="center">
  A Jellyfin client for your browser, your Android phone and your Android TV.
</p>

<p align="center">
  <a href="https://github.com/Arkmind/seedy/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/Arkmind/seedy?include_prereleases&label=release"></a>
  <a href="https://jellyfin.org"><img alt="Jellyfin 12" src="https://img.shields.io/badge/Jellyfin-12-00a4dc"></a>
  <a href="LICENSE"><img alt="GPL-3.0 license" src="https://img.shields.io/github/license/Arkmind/seedy"></a>
</p>

Seedy comes in two parts. The web app replaces Jellyfin's own and installs as a plugin, so there's nothing else to
host: add the plugin, restart, and your server address opens Seedy. The Android app runs on phones and on Android TV
(one APK for both), and works with any Jellyfin 12 server, with or without the plugin.

Both are built around the same few ideas. The home screen learns what each person actually watches. Requests through
[Seerr](https://github.com/seerr-team/seerr) sit right next to your library instead of in another tab. And the player
tries hard not to make your server convert anything it doesn't have to.

![Seedy's home screen in a browser, with Cosmos Laundromat featured and the Continue watching row below](assets/screenshots/web/home.webp)

<p align="center">
  <img src="assets/screenshots/phone/home.webp" width="22%" alt="Phone: the home screen with Cosmos Laundromat featured and the Continue watching row">
  &nbsp;
  <img src="assets/screenshots/phone/details.webp" width="22%" alt="Phone: Spring's page with Play, Trailer, Watched and Favorite, and More like this">
  &nbsp;
  <img src="assets/screenshots/phone/library.webp" width="22%" alt="Phone: the Movies library in a two-column grid, sorted by title">
  &nbsp;
  <img src="assets/screenshots/phone/search.webp" width="22%" alt="Phone: search results for cami, with Caminandes as the top hit">
</p>

## Features

### Everywhere

- **A home screen that learns.** Featured titles, Continue watching, Next up, Top 10 this week, Because you
  watched…, genre rows, Latest in each library, Discover, upcoming movies and shows, collections. Each profile's rows
  get reordered over time around the ones they actually play from.
- **Search as you type**, with a best match you can play straight away, results grouped by kind, recent searches and
  genres to browse. Typos are fine.
- **Requests through Seerr** (Jellyseerr and Overseerr work too). Trending, popular and upcoming titles, your own
  requests with their download progress, and everyone's requests for the people allowed to approve them. Requests
  are made as the signed-in person, so their Seerr limits and auto-approval apply. The API key never leaves the
  server. When something you asked for is approved or arrives, your browser tells you, even with Seedy closed
  (browsers allow this on an https address).
- **Music and book requests**, straight to [Lidarr](https://lidarr.audio) for artists and albums, and to
  [Shelfarr](https://github.com/Pedro-Revez-Silva/shelfarr) or [Librarr](https://github.com/JeremiahM37/librarr) (or
  an app speaking Readarr's API) for ebooks, audiobooks and comics. New releases from artists you play, trending
  albums and books, the next book in a series you're reading. Seedy handles approvals and per-profile limits itself,
  and My requests follows everything you asked for, from every app, from asked to ready.
- **Live TV**: what's on now, a guide grid, channels and recordings. Works with M3U (IPTV) and HDHomeRun tuners and
  XMLTV guides.
- **Playlists and your library, managed from the title.** Add a title to a playlist or collection, make playlists
  for yourself, the people you pick (who can edit or only watch) or everyone. Admins can edit metadata, fix a wrong
  match, change posters, backdrops and logos, refresh, and delete with a clear view of what leaves the disk (and clear
  the title in Seerr so it can be requested again). Pick several titles in a library to act on them at once.
- **Stream URLs for other players.** A movie's or episode's ⋯ menu copies its stream URL for VLC, mpv or Kodi, as
  Jellyfin's Copy stream URL does; on a show it also copies the season or the whole show as an M3U8 playlist, episodes
  in order and each season as a group (in the browser and on phones, for profiles allowed to download).
- **Skip intro, recap and credits** from Jellyfin's media segments (the [Intro Skipper](https://github.com/intro-skipper/intro-skipper)
  plugin makes them). Each profile picks "Show button", "Skip automatically" or "Off" for each kind.
- **Seedy Wrapped.** Every December, each profile gets its year on Seedy in a few stories: hours watched, top genres
  and shows, the movie they couldn't stop rewatching, their biggest binge, when they watch and their watch
  personality, with a card to share. It shows up on Home during December and stays in Settings afterwards. It's built
  from the play log (1 January to 30 November) and kept for good: trimming or clearing the play log doesn't remove a
  past year's Wrapped.
- **English and French.** "Auto" follows the device, and each profile can choose. Movie, show and episode titles and
  descriptions follow too: Seedy gets them from TMDB in the other language (Jellyfin keeps one per library), and search
  finds a title by its name in either.

### In the browser

- **Music**: a library home with Jump back in, instant mixes, playlists and the artists you play most; album and
  artist pages; a player bar that stays at the bottom while you browse; and Now playing with synced lyrics and a queue
  you can reorder. Lossless files play as they are when the browser can.
- **Books**: books, audiobooks and comics in one library, series kept together, and a reader for EPUB (themes, fonts,
  text size, spacing, one or two pages or scrolling, contents, search, bookmarks), comics (CBZ) and PDF. Your place
  is saved on the server, so it follows you from device to device. Audiobooks have chapters, speed, a sleep timer, and
  open the matching EPUB at the same point. A folder of MP3s (one per chapter or per CD) is one audiobook, played
  file after file with your place kept across them.
- **Photos**: a timeline by month and day with "On this day" memories and a rail to jump to a year or month, folders,
  videos, favorites and photos by camera. A full-screen viewer with zoom, swipe, a slideshow, the date, camera,
  exposure and place each photo was taken, and downloads of the originals (a folder comes down as one zip).
- **The player**: chapters and seek previews on the scrubber, audio and subtitle tracks (styled ASS/SSA in the fonts
  the file brings, animated ones by libass, and PGS are drawn in the browser), Up next, a pause screen, picks at the
  end of a movie, Watch together (SyncPlay), and casting to a Chromecast, a Google TV or another Jellyfin app.
- **Repackaging in the browser** (Settings › Playback › Advanced, on by default): MKV files the browser won't take as
  they are, and Dolby, DTS or TrueHD sound it can't play, are repackaged and converted in the browser by
  [Lumen](https://github.com/LK59/lumen), so the server only sends the file. The browser still decodes the picture
  itself, HDR included. When a file can't be played that way, the server takes over where it stopped.
- **An experimental player** (Settings › Playback › Advanced) that decodes HEVC and other formats the browser can't
  play on its own, instead of the server converting them. It is on by default for videos up to 1080p. When the device
  can't keep up, it hands the video back to the server, and after the second time it turns itself off on that device.
- **A play log** behind the Top 10, the viewing history page, row order, genre rows and the admin Statistics. Jellyfin
  itself only keeps the last play of each title. The "Seedy: import Jellyfin play history" task adds the plays from
  before Seedy that Jellyfin's activity log remembers (when and what, not pauses or how it played).
- **Personal settings** at `/settings`: profile and sign-in, the devices you're signed in on (sign out one or all the
  others; new devices from outside your home network are flagged), personal API keys (tokens that act as you for
  scripts and apps, each expiring after 30 days, 1 month, 6 months, 1 year or never, and revocable), home screen,
  playback, subtitles, display (accent, language, dates, screensaver, TV layout, custom CSS) and controls.
- **An API to build on**: with a personal API key, scripts and apps reach Jellyfin's routes and Seedy's as you, the way
  a client app does (never the server's administration). See [Build on Seedy](https://arkmind.github.io/seedy/docs/),
  also in [docs/](docs/README.md).
- **A full admin dashboard** at `/admin` that replaces Jellyfin's: branding, home screen, requests, the play log and
  statistics (watch time per day, who watches what and when, devices, how often the server transcodes and why, and a
  timeline of any single day), plus the server itself (settings, users, libraries, playback, networking, Live TV,
  devices, activity, plugins, scheduled tasks, backups with a weekly automatic one, logs and API keys), and the space
  left on each disk with a warning when one fills up.

### On Android phones and TVs

- **A real TV app**, not the phone app stretched out: a side rail, focus that goes where you expect on a remote, an
  on-screen keyboard grid for search, and voice search when the TV has a speech recognizer.
- **Continue watching on the TV's home screen.** What you're watching and the next episode of your shows appear in
  Google TV's Continue watching row (Play Next on Android TV), and a card picks up where you left off. It can be
  turned off in Settings › Home screen.
- **Direct play first.** The app reads what the device can decode, what the screen can show (HDR10, HLG, Dolby
  Vision) and, on TVs, what the receiver can take over HDMI, and asks Jellyfin for exactly that.
- **The player** (AndroidX Media3): chapters, audio and subtitle tracks, subtitle timing, skip buttons and the next
  episode.
- **Music and books on the phone**: the same music home, album and artist pages as the web, a mini player over every
  page, Now playing with synced lyrics and a queue you can reorder, and music that keeps playing with the screen off,
  with its controls in the notification shade and on the lock screen. Books, audiobooks and comics, with a reader for
  EPUB, comics and PDF that picks up where you left off on the web, and an audiobook player with chapters, speed, a
  sleep timer and bookmarks. Music and book requests are on the Requests tab.
- **Photos on the phone**: the timeline, folders, videos, favorites and cameras, and a viewer with pinch zoom, swipe,
  a slideshow and each photo's details.
- **"Who's watching?"** profiles, several servers, servers found on your network, and Quick Connect, both to sign in
  and to approve another device from the app.
- **Works without the plugin.** On a plain Jellyfin server you get your libraries, search, Live TV and the player.
  When the server has Seedy, the app also shows its home rows and the Requests tab.
- **Settings** for playback, subtitles and the home screen, some per device and some per profile. With the plugin,
  the profile ones are the same as on the web, and Profile › Signed in on lists your devices and signs them out.
- **Server pages for admins** on the phone, under Settings › Server: what's playing (message or stop it), running
  tasks, disk space, users and their access, libraries and scans, transcoding, server settings, networking, Live TV, devices,
  the activity log, plugins, scheduled tasks, backups, logs and API keys. With the plugin, Seedy's own admin pages
  are there too.

## Screenshots

### Web

| | |
|---|---|
| ![Spring's page in the browser, with its details panel and cast & crew](assets/screenshots/web/details.webp) | ![Search as you type, with Caminandes as the best match](assets/screenshots/web/search.webp) |
| ![The Movies library in the browser, sorted by date added](assets/screenshots/web/library.webp) | ![The player paused on Sintel, with chapters on the scrubber](assets/screenshots/web/player.webp) |
| ![Admin: the home screen rows every new profile starts with](assets/screenshots/web/admin.webp) | ![Personal settings: when subtitles turn on and how they look](assets/screenshots/web/settings.webp) |

### Android TV

| | |
|---|---|
| ![Android TV: the home screen, with Big Buck Bunny in the hero and the Top 10 row](assets/screenshots/tv/home.webp) | ![Android TV: Sintel's page with Play, Trailer and Favorite](assets/screenshots/tv/details.webp) |
| ![Android TV: the player paused, with the scrubber and track buttons](assets/screenshots/tv/player.webp) | ![Android TV: search with the on-screen key grid and results for cami](assets/screenshots/tv/search.webp) |

The titles are [Blender Studio](https://studio.blender.org/films/) open movies (CC BY) and public-domain films and
shows, with artwork and details from [TMDB](https://www.themoviedb.org).

## Install

### The web app (Jellyfin plugin)

Requires **Jellyfin 12.0 or newer**.

1. In Jellyfin, open **Dashboard › Plugins › Repositories**, add a repository named `Seedy` with this URL, and save:

   ```
   https://arkmind.github.io/seedy/manifest.json
   ```

2. In the **Catalogue**, open **Seedy**, install it, and restart Jellyfin.
3. Open your server's address and sign in. Administrators find Seedy's settings at `/admin`.

New versions show up in Jellyfin's plugin catalogue as updates. Each release's `seedy_<version>.zip` is also on the
[Releases](https://github.com/Arkmind/seedy/releases) page, for installing by hand (see [Build](#build)).

To go back to Jellyfin's web app, uninstall Seedy under **Dashboard › Plugins** (Jellyfin's dashboard stays reachable
at `/old`) and restart Jellyfin.

### The Android app

<p>
  <a href="https://github.com/Arkmind/seedy/releases/latest"><img height="40" alt="Download the APK from GitHub" src="https://img.shields.io/badge/GitHub-Download_the_APK-24292f?style=for-the-badge&logo=github"></a>
</p>

Google Play is on its way. Until then, every [release](https://github.com/Arkmind/seedy/releases/latest) has a
signed `seedy-android-<version>.apk` (also there zipped). The same file installs on phones, tablets and Android TV /
Google TV. It needs Android 8.0 or newer.

- **On a phone:** open the APK from your downloads and allow your browser to install apps when Android asks.
- **On a TV:** allow the app you'll install it with to install unknown apps (on Google TV: Settings › Apps ›
  Security & restrictions › Unknown sources). Then download the APK with a browser app such as Downloader, copy it
  over with a file manager or "Send files to TV", or install it from a computer:

  ```bash
  adb install seedy-android-<version>.apk
  ```

The app finds Jellyfin servers on your network by itself; otherwise type the server's address. When a newer version
is out, Seedy shows what's new and installs it for you, on phones and TVs (the first time, Android asks you to allow
Seedy to install apps).

### Where the web app opens

- Seedy opens at the server address itself (`https://<server>/`, `/admin`, `/settings`…).
- Jellyfin's own web app moves to `/old`. Browser visits to `/web` are sent to Seedy; Jellyfin's Android, Android
  TV, webOS and desktop apps, which embed `/web`, keep working.
- To keep Jellyfin's app at the server address instead, choose **Admin › Branding & playback › Where Seedy opens ›
  Alongside Jellyfin**: Seedy then lives at `/seedy/`.
- Behind a Jellyfin base URL (e.g. `/jellyfin`), Seedy opens at `{base}/`, and `{base}/old` redirects to `{base}/web/`
  because Jellyfin's app can only find its server from a `/web` address.

## Setup

### Seerr

**Admin › Requests.** Enter Seerr's address *as the Jellyfin server reaches it* (for example `http://seerr:5055` on a
Docker network) and its API key (Seerr › Settings › General). Profiles are matched to Seerr accounts automatically when
Seerr uses Jellyfin sign-in. A profile that may request but has no Seerr account yet gets one, with Seerr's default
permissions, as soon as it opens Seedy, if Seerr lets new Jellyfin users in (Seerr › Settings › Users › Enable New
Jellyfin Sign-In). Admins can link the others by hand and switch requesting off per profile. Set Seerr's
**Application URL** (Seerr › Settings › General) to an address browsers can open, so the Requests links work.

The Android app goes through the plugin for requests, so there's nothing to set up on the phone or the TV.

### Music and book requests

**Admin › Music and book requests.** Enter Lidarr's address *as the Jellyfin server reaches it* and its API key
(Lidarr › Settings › General), then pick the quality profile, the release types and the root folder requests use.
For books, turn on the apps you run and choose one per format: Shelfarr takes a user API token with the requests
scopes (Shelfarr › Profile › API tokens), Librarr and Readarr-style apps an API key. Then set limits and
auto-approval per profile; profiles without auto-approval wait for an admin on the Requests page. Movie and show
requests stay in Seerr, and the Requests page shows a tab for each kind that's set up.

### Skip intro and credits

Seedy reads Jellyfin's media segments (`Intro`, `Recap`, `Outro`…). A segment provider such as the
[Intro Skipper](https://github.com/intro-skipper/intro-skipper) plugin creates them. Each profile chooses "Show button",
"Skip automatically" or "Off" per segment type; the admin sets the defaults.

### Live TV

Add a tuner and a guide under **Admin › Live TV** (an M3U playlist for IPTV, or an HDHomeRun), then **Refresh guide
data**. Live TV then appears in the Libraries menu, and in the Android app.

## Compatibility

- **Jellyfin:** the plugin needs 12.0 or newer. The Android app is built and tested against Jellyfin 12, and tells you
  when a server is too old for it.
- **Seerr:** tested with current Seerr releases. Jellyseerr and Overseerr speak the same API. Seerr works best
  when it signs people in with Jellyfin, so their accounts match up on their own.
- **Lidarr, Shelfarr, Librarr:** built against Lidarr 3.1, Shelfarr's `/api/v1` and Librarr 1.4.
- **Browsers:** any current browser. The experimental player decodes 4K only when the page can use WebAssembly
  threads; without them it stops at 1080p. Converting sound in the browser needs the page over HTTPS (or localhost).
  A Content Security Policy in front of Seedy must allow `worker-src blob:` and `script-src 'wasm-unsafe-eval'`.
- **Android:** 8.0 and newer, phones, tablets and Android TV / Google TV.

Something doesn't work on your setup? [Open an issue](https://github.com/Arkmind/seedy/issues) with your Jellyfin
version and the device or browser.

## Build

```bash
make build      # or ./build.sh
```

Needs [Bun](https://bun.sh), Python 3, and either the .NET 10 SDK or Docker (it then builds in
`mcr.microsoft.com/dotnet/sdk:10.0`). It typechecks and builds the web app into `src/Jellyfin.Plugin.Seedy/Web`
(embedded in the DLL), publishes the plugin, and writes `artifacts/seedy_<version>.zip` plus a single-release
`artifacts/manifest.json`. The first build downloads the experimental player's WebAssembly decoders from libmedia's
repository and Lumen's engine from its repository (both pinned and checked, see `web/vite/libmedia.ts` and
`web/vite/lumen.ts`).

To install a build by hand: stop Jellyfin, copy `Jellyfin.Plugin.Seedy.dll` and `meta.json` from
`artifacts/package/` into `<jellyfin config>/plugins/Seedy_<version>/`, then start Jellyfin again.

For the Android app you need JDK 21 and the Android SDK:

```bash
make android    # debug APK in android/app/build/outputs/apk/debug/
```

## Develop

```bash
make dev-up        # test Jellyfin 12.2 on :8096, Seerr on :5055, Sonarr :8989 (+ :8990 for 4K), Radarr :7878,
                   # Lidarr :8686, Shelfarr :5056, Librarr :5050
# open http://localhost:8096 and finish Jellyfin's setup wizard with an admin named Alex, password seedy
# (the dev scripts sign in with it)
make dev-media     # fill the library with open-licensed titles: Blender open movies and public-domain films, plus
                   # made-up music, books, audiobooks and comics generated on the spot, and public-domain NASA photos
make dev-libraries # add the Music, Books, Photos and Home videos libraries, with plays, playlists, reading
                   # positions and favourite photos for Alex
make dev-seerr     # connect the test Seerr to the test Jellyfin
make dev-arr       # give Seerr its Sonarr, 4K Sonarr and Radarr (quality profiles, folders, 4K requests)
make dev-media-requests  # set up Lidarr, Shelfarr and Librarr, connect Seedy to them and add sample requests
make dev-install   # build, install into the test server and restart it
make web           # Vite on http://127.0.0.1:5173/seedy/, proxied to the test server
make web-mock      # …or answer /Seedy/* from fixtures (web/dev/mock-plugin.ts)
```

On Android, `make android-test` runs the unit tests and compares every screen with its recorded screenshot
(`make android-shots` records them again). An emulator reaches the test server at `10.0.2.2:8096`. The app shares
the web app's colours, icons and French translations: after changing web French strings, run `make android-shared`
and commit what it changes in `android/`, or the Android CI fails.

`make` lists every target; each one is a short command you can also run by hand (see the [Makefile](Makefile)).
See [CONTRIBUTING.md](CONTRIBUTING.md) for conventions (translations, routes, Jellyfin 12 quirks).

## Layout

```
src/Jellyfin.Plugin.Seedy/
  Plugin.cs, PluginServiceRegistrator.cs
  Configuration/          admin settings (stored as Jellyfin plugin XML) and the dashboard page
  Api/WebController       serves the app's files at /seedy/ (index.html for app routes, immutable caching for assets)
  Api/SeedyController     /Seedy: branding, profile and preferences, home rows, Featured, Top 10, history (/Seedy/Plays)
  Api/RequestsController  /Seedy/Requests: Seerr discover, search, upcoming, details, requests and their approval
  Api/AdminController     /Seedy/Admin: config, status, logo, Seerr connection and accounts, play log
  Api/BackupsController   /Seedy/Admin/BackupFiles and /Seedy/Admin/BackupSchedule
  Api/TrailerController   /Seedy/Items/{id}/Trailer: local, TMDB (Jellyfin metadata) or Seerr trailers
  Api/StreamController    /Seedy/Items/{id}/Stream.m3u8: a season or a whole show as an M3U8 playlist of its files
  Api/BooksController     /Seedy/Books and /Seedy/Reading: book files, length and chapters, comic pages, reading places
  Api/MediaRequests…      /Seedy/MediaRequests and /Seedy/Admin/MediaRequests: music and book requests, their admin
  Services/               home rows and learned order, Seerr, play recorder, preferences, trailers, book files,
                          Media/ (Lidarr, Shelfarr, Librarr, MusicBrainz, Open Library, the request queue and its sync),
                          RootRedirect (Seedy's pages at the server address, Jellyfin's app at /old)
  Data/SeedyDatabase      SQLite (play log, hidden titles, preferences, learned row order, reading places, music and
                          book requests) in <data>/seedy/seedy.db
  Tasks/                  play log retention, weekly automatic backup, importing Jellyfin's play history
web/                      Preact + TypeScript + Vite
  src/api                 Jellyfin client, Seedy API contract (seedy.ts), Live TV, image helpers
  src/lib                 app state, router, store, translations, dates and numbers, casting
  src/ui                  design tokens and shared components; the navbar and its search
  src/screens/browse      Home, Details, Library, lists, Favorites, History, Search, Seerr titles
  src/screens/livetv      Live TV: On now, Guide, Channels, Recordings
  src/screens/music       the music library, album and artist pages
  src/screens/books       the books library, book details and the reader (EPUB, comics, PDF)
  src/screens/photos      photos libraries, photo folders and the photo viewer
  src/screens/requests    Requests: Discover, My requests, All requests (Seerr, Lidarr, Shelfarr, Librarr)
  src/screens/me          personal settings (/settings)
  src/screens/admin       Seedy's admin pages and the dashboard shell
  src/screens/server      the server dashboard; its Jellyfin API calls are in api.ts
  src/player              the player (on demand and live), repackaging in the browser (remux-*.ts) and the
                          experimental player (soft-*.ts)
  src/audio               the audio player: queue, player bar, Now playing, audiobooks
  vite/libmedia.ts        serves libmedia and its decoders for the experimental player
  vite/jassub.ts          serves JASSUB (libass) for animated styled subtitles
  vite/lumen.ts           builds and serves Lumen's engine for repackaging in the browser
  src/i18n/fr             French translations
android/                  Kotlin + Jetpack Compose
  core                    Jellyfin SDK, sessions and servers, Seedy API, shared view models, translations
  ui                      theme, text, icons and shared components
  player                  Media3 player, device capabilities and Jellyfin device profile
  mobile                  phone and tablet screens
  tv                      Android TV screens
  app                     the single APK (TV screens on devices with Leanback)
Makefile                  shortcuts for the build and the test server (`make` lists them)
scripts/                  release helper (plugin repository manifest), Android shared files
dev/                      local test server, media generators, Seerr and request apps setup
```

## Contributing

Issues and pull requests are welcome. For anything big, open an issue first so we can talk it through before you
spend a weekend on it. [CONTRIBUTING.md](CONTRIBUTING.md) has the conventions.

Seedy speaks English and French. The English text is the key, so on the web a new language is a folder under
`web/src/i18n/` plus one entry in `LANGS`, and titles in it need its code in `TitleLanguages.Languages` on the server.

## Credits

Seedy builds on [Jellyfin](https://jellyfin.org) and talks to [Seerr](https://github.com/seerr-team/seerr)
(Jellyseerr / Overseerr), and wouldn't exist without either.

The web app uses [Preact](https://preactjs.com) (MIT), [hls.js](https://github.com/video-dev/hls.js) (Apache-2.0),
[libmedia](https://github.com/zhaohappy/libmedia) (LGPL-3.0-or-later, with decoders from FFmpeg) for the experimental
player, [Lumen](https://github.com/LK59/lumen) (AGPL-3.0, with decoders from FFmpeg and libFLAC) for repackaging in
the browser, [JASSUB](https://github.com/ThaUnknown/jassub) (libass, FreeType, HarfBuzz and FriBidi; LGPL-2.1-or-later
and permissive licenses) for animated styled subtitles, and the [Noto Sans](https://fonts.google.com/noto) fonts (SIL
Open Font License).

The Android app uses the [Jellyfin Kotlin SDK](https://github.com/jellyfin/jellyfin-sdk-kotlin) (LGPL-3.0),
[Jetpack Compose](https://developer.android.com/compose) and Compose for TV,
[AndroidX Media3](https://github.com/androidx/media) and [Coil](https://github.com/coil-kt/coil) (all Apache-2.0).

## Disclaimer

Seedy doesn't come with any content. It plays what's on your own Jellyfin server and isn't meant for piracy. It's an
independent project, not affiliated with or endorsed by the Jellyfin project.

## Privacy

Seedy has no servers of its own and collects nothing for its developer: no analytics, ads or tracking. The apps talk
to your Jellyfin server. The [privacy policy](PRIVACY.md) lists what goes where.

## License

[GNU General Public License v3.0 or later](LICENSE). The plugin includes Lumen, which is under the GNU Affero General
Public License v3.0: as section 13 of both licenses allows, the plugin is combined with it, and the AGPL's terms about
interaction over a network apply to that combination. Its source is this repository.
