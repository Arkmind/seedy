# Examples

Each example needs your server's address and a key from **Settings › API keys** (see [API keys](api-keys.md)).
Replace `https://jellyfin.example.com` and `YOUR_KEY`.

## curl

What you're in the middle of, as "Show · S1E3 · 42%" lines (with [jq](https://jqlang.org)):

```bash
SEEDY=https://jellyfin.example.com
AUTH='Authorization: MediaBrowser Token="YOUR_KEY"'

curl -s "$SEEDY/Seedy/Home/Continue?limit=10" -H "$AUTH" | jq -r '.Items[] |
  [ (.SeriesName // .Name),
    (if .Type == "Episode" then "S\(.ParentIndexNumber)E\(.IndexNumber)" else empty end),
    "\(.UserData.PlayedPercentage // 0 | floor)%" ] | join(" · ")'
```

Put a film on your watchlist by its name:

```bash
ID=$(curl -s "$SEEDY/Items?Recursive=true&IncludeItemTypes=Movie&SearchTerm=sintel&Limit=1" -H "$AUTH" | jq -r '.Items[0].Id')
curl -s -X POST "$SEEDY/Seedy/Me/Watchlist/Items/$ID" -H "$AUTH"
```

## Python

With [requests](https://requests.readthedocs.io) (`pip install requests`): the films that arrived this week and that
you haven't seen.

```python
from datetime import datetime, timedelta, timezone
import requests

SEEDY = "https://jellyfin.example.com"
session = requests.Session()
session.headers["Authorization"] = 'MediaBrowser Client="New films", Version="1.0", Token="YOUR_KEY"'

week_ago = datetime.now(timezone.utc) - timedelta(days=7)
films = session.get(f"{SEEDY}/Items", params={
    "Recursive": "true",
    "IncludeItemTypes": "Movie",
    "Filters": "IsUnplayed",
    "SortBy": "DateCreated",
    "SortOrder": "Descending",
    "Fields": "DateCreated",
    "Limit": 50,
}).json()["Items"]

for film in films:
    added = datetime.fromisoformat(film["DateCreated"].replace("Z", "+00:00"))
    if added < week_ago:
        break
    print(f'{film["Name"]} ({film.get("ProductionYear", "?")})')
```

Your history for a month, as a CSV file:

```python
import csv

history = session.get(f"{SEEDY}/Seedy/Plays", params={
    "from": "2026-11-01T00:00:00Z",
    "to": "2026-12-01T00:00:00Z",
    "limit": 500,
}).json()["items"]

with open("november.csv", "w", newline="") as f:
    out = csv.writer(f)
    out.writerow(["watched", "title", "episode", "device", "finished"])
    for play in history:
        episode = play["itemName"] if play["itemType"] == "Episode" else ""
        out.writerow([play["startedAt"], play["titleName"], episode, play.get("deviceName", ""), play["finished"]])
```

## JavaScript

In Node 18 or later, or a page served from the same server (`fetch` is built in): your Next up, with poster
addresses.

```js
const SEEDY = 'https://jellyfin.example.com';
const headers = { Authorization: 'MediaBrowser Token="YOUR_KEY"' };

const res = await fetch(`${SEEDY}/Seedy/Home/NextUp?limit=5`, { headers });
if (!res.ok) throw new Error(`Seedy answered ${res.status}`);
const { Items } = await res.json();

for (const ep of Items) {
  // Episodes without a picture of their own use their show's.
  const poster = `${SEEDY}/Items/${ep.SeriesId}/Images/Primary?fillWidth=300&tag=${ep.SeriesPrimaryImageTag ?? ''}`;
  console.log(`${ep.SeriesName} · S${ep.ParentIndexNumber}E${ep.IndexNumber} · ${ep.Name}`, poster);
}
```

Jellyfin answers pages from other sites too, but anyone who opens a page can read the key in it: keep keys out of
pages other people can open, and call the API from a server, a script or an app instead.

## Home Assistant

A sensor with how many titles you're in the middle of, and their names as an attribute, in `configuration.yaml`:

```yaml
rest:
  - resource: https://jellyfin.example.com/Seedy/Home/Continue?limit=10
    headers:
      Authorization: !secret seedy_auth
    scan_interval: 300
    sensor:
      - name: "Seedy continue watching"
        unique_id: seedy_continue_watching
        value_template: "{{ value_json.Items | length }}"
        json_attributes:
          - Items
```

With, in `secrets.yaml`:

```yaml
seedy_auth: 'MediaBrowser Client="Home Assistant", Token="YOUR_KEY"'
```
