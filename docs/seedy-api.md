# Seedy routes

Seedy's own routes live under `/Seedy` and answer in camelCase JSON; the Jellyfin items inside them keep Jellyfin's
PascalCase (`Name`, `Id`, `UserData`…), as in [Jellyfin routes](jellyfin-api.md). They all act as the person the
[API key](api-keys.md) belongs to. The examples use:

```bash
SEEDY=https://jellyfin.example.com
AUTH='Authorization: MediaBrowser Token="YOUR_KEY"'
```

## The server

`GET /Seedy/Client` needs no key. It says whether a server runs Seedy (plain Jellyfin answers 404), and gives its
name and accent colour:

```json
{ "name": "Seedy", "accent": "#ff9fff", "hasLogo": false, "version": "0.6.4", "api": 1 }
```

`GET /Seedy/Client/Logo` is the uploaded logo, when `hasLogo` is true.

## You

`GET /Seedy/Me` is everything the apps need to know about you: your Seedy preferences (`prefs`), the home rows you
turned on, whether requests are connected and what you may ask for, and which features the server has on.

```json
{
  "isAdmin": false,
  "prefs": { "playback": { "skipIntro": "button", "autoPlayNext": true, "maxQuality": "auto", "…": "…" }, "…": "…" },
  "requests": { "connected": true, "canRequest": true, "allow4k": true, "…": "…" },
  "media": { "music": true, "books": true, "…": "…" },
  "historyEnabled": true,
  "watchlist": true
}
```

`isAdmin` is always false with an API key, even for an administrator's.

| Route | Does |
| --- | --- |
| `POST /Seedy/Me/Prefs` | Saves preferences: send only the fields to change, shaped as in `prefs` |
| `DELETE /Seedy/Me/RowOrder` | Forgets the row order Seedy learned from your plays |

## Home

`GET /Seedy/Home` lists your home rows, in order. Each row says what it shows, and the apps fill it:

```json
{ "rows": [
  { "id": "continue", "kind": "continue" },
  { "id": "because:6a15177389354131876a46b50499fc27", "kind": "because", "seedId": "6a15177389354131876a46b50499fc27", "seedName": "Caminandes: Llamigos" },
  { "id": "genre:Comedy", "kind": "genres", "title": "Comedies", "genre": "Comedy" },
  { "id": "latest:f137a2dd21bbc1b99aa5c0f6bf02a805", "kind": "latest", "libraryId": "f137a2dd21bbc1b99aa5c0f6bf02a805", "libraryName": "Movies", "collectionType": "movies" }
] }
```

| `kind` | Filled from |
| --- | --- |
| `featured` | `GET /Seedy/Home/Featured` |
| `continue` | `GET /Seedy/Home/Continue` (or `/Seedy/Home/Watching` when you show Next up in it) |
| `nextup` | `GET /Seedy/Home/NextUp` (also listed, even switched off, when you show Next up in Continue watching: skip it then) |
| `top10` | `GET /Seedy/Home/Top10` |
| `because` | `GET /Items/{seedId}/Similar` |
| `genres` | `GET /Items?Genres={genre}&IncludeItemTypes=Movie,Series&Recursive=true` |
| `latest` | `GET /Items/Latest?ParentId={libraryId}` |
| `collections` | `GET /Items?ParentId={collectionId}` |
| `mymedia` | `GET /UserViews` |
| `discover` | `GET /Seedy/Requests/Discover` |
| `upcomingMovies` | `GET /Seedy/Requests/Upcoming` |
| `upcomingShows` | `GET /Shows/Upcoming` |

| Route | Gives |
| --- | --- |
| `GET /Seedy/Home/Continue?limit=16` | What you're in the middle of, most recent first, as `{ Items }` like Jellyfin's `/UserItems/Resume` |
| `GET /Seedy/Home/NextUp?limit=16` | Next up as you set it in **Settings › Home screen**, rewatches included |
| `GET /Seedy/Home/Watching?limit=16` | Continue watching and Next up in one list, the title watched last first |
| `DELETE /Seedy/Home/Continue/{itemId}` | Takes a title out of Continue watching without marking it watched |
| `GET /Seedy/Home/Featured` | The hero slides: the admin's picks and picks for you |
| `GET /Seedy/Home/Top10` | The server's Top 10 this period: `{ items: [{ item, profiles, plays }] }` |
| `GET /Seedy/Items/{itemId}/Picks?limit=3` | What to watch after a film: the next one of its collection first, then similar titles |
| `GET /Seedy/Items/{itemId}/Trailer` | A title's trailer: a local file or a YouTube video |

The three lists take `fields` like Jellyfin's `Fields`, and Continue watching takes `parentId` to keep to one library.

## History

`GET /Seedy/Plays` is your viewing history: each film or episode once, as its last play left it.

| Parameter | Values |
| --- | --- |
| `type` | `all` (default), `movies` or `shows` |
| `state` | `finished` or `inprogress`; both when left out |
| `search` | Text in the title |
| `from`, `to` | Plays from, and before, these times (ISO 8601) |
| `devices` | Device names, separated by `|` (see `/Seedy/Plays/Filters`) |
| `sort`, `order` | `date` (default, newest first) or `title`; `asc` or `desc` |
| `startIndex`, `limit` | Paging, 30 at a time by default; `limit=0` gives only the `total` |
| `includeHidden` | `true` to include titles you hid |

```json
{ "items": [ {
    "id": "6c2723758f4f46f9aa32d73c86bb5029",
    "itemId": "6a15177389354131876a46b50499fc27",
    "titleId": "6a15177389354131876a46b50499fc27",
    "titleName": "Caminandes: Llamigos",
    "itemName": "Caminandes: Llamigos",
    "itemType": "Movie",
    "item": { "Name": "Caminandes: Llamigos", "Id": "6a15177389354131876a46b50499fc27", "…": "…" },
    "startedAt": "2026-10-20T00:48:10.761Z",
    "stoppedAt": "2026-10-20T00:48:11.583Z",
    "positionTicks": 400210000,
    "runtimeTicks": 400210000,
    "finished": true,
    "deviceName": "Living room TV",
    "client": "Seedy for Android TV"
  } ], "total": 87 }
```

`titleId` is the show for an episode and the film itself otherwise.

| Route | Does |
| --- | --- |
| `GET /Seedy/Plays/Filters?type=all` | The years with plays and the devices played on, for filters |
| `DELETE /Seedy/Plays/{id}` | Removes a film or episode from your history (all its plays) |
| `DELETE /Seedy/Plays` | Clears your history |
| `POST /Seedy/Plays/Titles/{titleId}/Hidden` | `{ "hidden": true }` hides a title from history, picks and the Top 10 |

The history is there when the admin turned on Seedy's play log (`historyEnabled` in `/Seedy/Me`).

## Watchlist

| Route | Does |
| --- | --- |
| `GET /Seedy/Me/Watchlist` | The watchlist, newest first: `{ items: [{ key, addedAt, item or title }] }` |
| `GET /Seedy/Me/Watchlist/Keys` | Only the keys, to light bookmarks |
| `POST /Seedy/Me/Watchlist/Items/{itemId}` | Adds a film or show from your libraries (a season or episode adds its show) |
| `DELETE /Seedy/Me/Watchlist/Items/{itemId}` | Takes it off |
| `POST /Seedy/Me/Watchlist/Titles/{movie or tv}/{tmdbId}` | Adds a title that isn't on the server yet; body `{ "title", "year", "posterPath" }` is optional |
| `DELETE /Seedy/Me/Watchlist/Titles/{movie or tv}/{tmdbId}` | Takes it off, whether it arrived since or not |

An entry has `item` (a Jellyfin item) once it's on the server, and `title` (a Seerr title) until then. Seedy takes
titles off by itself once you've watched them.

## Requests

When the server has Seerr connected (`requests.connected` in `/Seedy/Me`), Seedy asks it as you: Seerr applies your
permissions, quota and auto-approval.

| Route | Does |
| --- | --- |
| `GET /Seedy/Requests/Discover?page=1` | Popular titles that aren't on the server |
| `GET /Seedy/Requests/Search?query=dune&page=1` | Searches films and shows to request |
| `GET /Seedy/Requests/Titles/{kind}?page=1` | A row: `trending`, `popular-movies`, `popular-shows`, `upcoming-movies` or `upcoming-shows` |
| `GET /Seedy/Requests/Browse` | Browsing with filters: `view`, `type`, `sort`, `genres`, `from`, `to`… (see the API browser) |
| `GET /Seedy/Requests/Media/{movie or tv}/{tmdbId}` | A title's details and status, with each season's for a show |
| `GET /Seedy/Requests/Options/{movie or tv}` | What you may ask for: quota, approval, 4K |
| `POST /Seedy/Requests` | Requests a title (below) |
| `GET /Seedy/Requests/Mine` | Your requests and how many are open |
| `GET /Seedy/Requests/List?scope=mine&filter=all&sort=added` | A page of requests; `scope=all` if Seerr lets you see everyone's |
| `GET /Seedy/Requests/Summary` | The counts and actions of the Requests page |
| `GET /Seedy/Requests/Upcoming` | Requested films that aren't out yet |
| `DELETE /Seedy/Requests/{requestId}` | Withdraws your request while it waits |
| `POST /Seedy/Requests/{requestId}/Approve`, `/Decline`, `/Retry` | For people Seerr lets manage requests |

Request a film, or two seasons of a show:

```bash
curl -X POST "$SEEDY/Seedy/Requests" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"mediaType": "movie", "tmdbId": 438631}'

curl -X POST "$SEEDY/Seedy/Requests" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"mediaType": "tv", "tmdbId": 93405, "seasons": [1, 2]}'
```

Add `"is4k": true` for the 4K version, when `/Seedy/Requests/Options` says you may.

### Music and books

When the admin set up music or book requests (`media` in `/Seedy/Me`), they work the same way:

| Route | Does |
| --- | --- |
| `GET /Seedy/MediaRequests/Music/Search?query=…` | Searches artists and albums |
| `GET /Seedy/MediaRequests/Books/Search?query=…` | Searches books, authors and series |
| `GET /Seedy/MediaRequests/Options/{music or book}` | Your allowance and the formats you can ask for |
| `POST /Seedy/MediaRequests` | Asks for an album, an artist or a book, as found by the searches |
| `GET /Seedy/MediaRequests?scope=mine&kind=music` | Your requests |
| `DELETE /Seedy/MediaRequests/{id}` | Withdraws one of yours |

## Books

| Route | Does |
| --- | --- |
| `GET /Seedy/Books/{id}/Info` | A book's format, length, reading time and chapters |
| `GET /Seedy/Books/{id}/File` | The file (EPUB, PDF, CBZ…) |
| `GET /Seedy/Books/{id}/Pages/{index}` | One page of a comic, from 0 |
| `GET /Seedy/Reading?limit=20` | The books you're reading, most recent first |
| `GET /Seedy/Reading/{id}` | Your place in a book |
| `POST /Seedy/Reading/{id}` | Saves your place; marks the book read when `finished` is true |
| `DELETE /Seedy/Reading/{id}` | Forgets your place and marks it unread |
| `GET /Seedy/Audiobooks?parentId=…` | Audiobooks made of several files, one entry each |

## Wrapped

| Route | Gives |
| --- | --- |
| `GET /Seedy/Me/Wrapped?tz=Europe/Paris` | The years you can open, and this year's in December |
| `GET /Seedy/Me/Wrapped/{year}?tz=Europe/Paris` | Your Wrapped for a year: its stories and numbers |

`tz` is your time zone, which says when December starts for you.

## Not for keys

These answer `403` to an API key:

- `/Seedy/Admin/…`: settings, statistics, the play log, backups and every other admin page;
- `/Seedy/Me/Devices` and `/Seedy/Me/ApiKeys`, which need a real sign-in.

These are for Seedy's own apps and may change without notice: `/Seedy/Plays/Origin`, `/Seedy/Plays/Decoder`,
`/Seedy/Me/Moments`, `/Seedy/Me/Push`, `/Seedy/Me/Token`, `/Seedy/Remote/…` and `/Seedy/Me/Wrapped/{year}/Seen`.
