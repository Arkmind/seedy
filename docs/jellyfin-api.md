# Jellyfin routes

Seedy runs on Jellyfin, so your libraries, watched state and playback come from Jellyfin's own API. These are the
routes the Seedy apps use most, all answered as you with an [API key](api-keys.md). Your server lists every route at
`/api-docs/swagger/index.html`.

The examples use two shell variables:

```bash
SEEDY=https://jellyfin.example.com
AUTH='Authorization: MediaBrowser Token="YOUR_KEY"'
```

## You and your libraries

**Who you are**: name, id, settings and what your profile may do (`Policy`).

```bash
curl "$SEEDY/Users/Me" -H "$AUTH"
```

**Your libraries**, as on the home screen: each has an `Id` to browse, a `Name` and a `CollectionType` (`movies`,
`tvshows`, `music`, `books`, `homevideos`, `livetv`…).

```bash
curl "$SEEDY/UserViews" -H "$AUTH"
```

```json
{ "Items": [ { "Name": "Movies", "Id": "f137a2dd21bbc1b99aa5c0f6bf02a805", "CollectionType": "movies", "…": "…" } ], "TotalRecordCount": 8 }
```

## Browsing

`/Items` lists what's in your libraries. Common parameters:

| Parameter | Example | Does |
| --- | --- | --- |
| `ParentId` | `f137a2dd21bbc1b99aa5c0f6bf02a805` | Only inside this library, folder, show or collection |
| `Recursive` | `true` | Look inside folders too (you almost always want it) |
| `IncludeItemTypes` | `Movie,Series` | `Movie`, `Series`, `Season`, `Episode`, `MusicAlbum`, `Audio`, `Book`, `BoxSet`… |
| `SortBy`, `SortOrder` | `DateCreated`, `Descending` | Also `SortName`, `PremiereDate`, `CommunityRating`, `DatePlayed`, `Random` |
| `Filters` | `IsUnplayed` | Also `IsPlayed`, `IsFavorite`, `IsResumable` |
| `Genres`, `Years` | `Comedy`, `2024` | Several values separated by `|` (genres) or `,` (years) |
| `SearchTerm` | `dune` | Titles matching the text |
| `Fields` | `Overview,Genres,People` | Extra fields to include; leave out what you don't show, it's faster |
| `Limit`, `StartIndex` | `50`, `100` | Paging; `TotalRecordCount` says how many there are |

The ten films added last:

```bash
curl "$SEEDY/Items?Recursive=true&IncludeItemTypes=Movie&SortBy=DateCreated&SortOrder=Descending&Limit=10" -H "$AUTH"
```

Your unwatched comedies:

```bash
curl "$SEEDY/Items?Recursive=true&IncludeItemTypes=Movie&Genres=Comedy&Filters=IsUnplayed" -H "$AUTH"
```

Other useful lists:

| Route | Gives |
| --- | --- |
| `GET /Items/{id}` | One item, with its details and your `UserData` (watched, position, favorite) |
| `GET /Items/Latest?ParentId={libraryId}&Limit=16` | What arrived last in a library (a list, not `{ Items }`) |
| `GET /Shows/{seriesId}/Seasons` | A show's seasons |
| `GET /Shows/{seriesId}/Episodes?SeasonId={seasonId}` | A season's episodes |
| `GET /Shows/NextUp?Limit=10` | The next episode of each show you're watching |
| `GET /Shows/Upcoming?Limit=20` | Episodes airing soon, in shows you have |
| `GET /UserItems/Resume?Limit=10` | What you're in the middle of |
| `GET /Items/{id}/Similar?Limit=12` | Titles like this one |
| `GET /Search/Hints?searchTerm=dune` | Quick search across everything, for a search box |

Seedy has its own Continue watching and Next up, which follow your **Settings › Home screen**: see
[Seedy routes](seedy-api.md#home).

## Images

Images don't need a key. Ask for the size you show, and add the item's image tag so caches keep it until it changes:

```text
/Items/{id}/Images/Primary?fillWidth=300&quality=90&tag={ImageTags.Primary}
```

Image types: `Primary` (poster or cover), `Backdrop`, `Thumb` (landscape), `Logo`. An episode without a picture of its
own can use its show's: `SeriesId` with `SeriesPrimaryImageTag`.

## Watched and favorites

```bash
# Mark watched, then unwatched
curl -X POST   "$SEEDY/UserPlayedItems/ff73fd53520d9b703eadbe03a7a86649" -H "$AUTH"
curl -X DELETE "$SEEDY/UserPlayedItems/ff73fd53520d9b703eadbe03a7a86649" -H "$AUTH"

# Favorite, then not
curl -X POST   "$SEEDY/UserFavoriteItems/ff73fd53520d9b703eadbe03a7a86649" -H "$AUTH"
curl -X DELETE "$SEEDY/UserFavoriteItems/ff73fd53520d9b703eadbe03a7a86649" -H "$AUTH"
```

Each answers with the item's new `UserData`. Marking a show or a season marks all its episodes.

## Playing and downloading

**The file as it is**, for a player that can read it (most can read MP4 and MKV with common codecs):

```text
/Videos/{id}/stream?static=true&ApiKey=YOUR_KEY
/Audio/{id}/stream?static=true&ApiKey=YOUR_KEY
```

Both take HTTP ranges, so players can seek.

**A download** keeps the file's name and needs your profile's download permission:

```bash
curl -OJ "$SEEDY/Items/ff73fd53520d9b703eadbe03a7a86649/Download" -H "$AUTH"
```

**Converted**, for a device that can't play the file: send what the device plays to
`POST /Items/{id}/PlaybackInfo` (a `DeviceProfile`, see the API browser), then play the `TranscodingUrl` it answers.

**Tell the server what you play**, so your place is saved, the end marks it watched and the play lands in your
history and in **Admin › Playing now**:

```bash
curl -X POST "$SEEDY/Sessions/Playing" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"ItemId": "ff73fd53520d9b703eadbe03a7a86649", "PositionTicks": 0}'

# Every 10 seconds or so while it plays, and when pausing
curl -X POST "$SEEDY/Sessions/Playing/Progress" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"ItemId": "ff73fd53520d9b703eadbe03a7a86649", "PositionTicks": 6000000000, "IsPaused": false}'

curl -X POST "$SEEDY/Sessions/Playing/Stopped" -H "$AUTH" -H 'Content-Type: application/json' \
  -d '{"ItemId": "ff73fd53520d9b703eadbe03a7a86649", "PositionTicks": 6300000000}'
```

**What's playing on your devices**: `GET /Sessions` lists your own sessions (a key never sees other people's), with
`NowPlayingItem` and `PlayState`.

## What a key is refused

Everything Jellyfin's dashboard does, whatever your profile: `/Users/New`, `/Users/{id}/Policy`, `/Library/…`
management and scans, `/Plugins`, `/ScheduledTasks`, `/System/Logs`, `/Devices`, `/Auth/Keys`, changing
`/System/Configuration`… Also acting for another profile (`?userId=`), changing your password or profile
(`POST /Users`), approving Quick Connect codes and the websocket. See [what a key can reach](api-keys.md#what-a-key-can-reach).
