# Build on Seedy

Everything the Seedy apps do goes through an HTTP API on your own server: Jellyfin's routes, plus Seedy's under
`/Seedy`. With a personal API key, your scripts and apps can use that API as you: your libraries, your watched state,
your watchlist and your requests.

Some things you can build with it:

- a Home Assistant card with what you're in the middle of, or the episodes that came out this week;
- a script that adds a film to your watchlist, or requests it through Seerr, from a chat bot or a shortcut;
- a dashboard of what you watched this year;
- your own player or client, for a device Seedy doesn't cover.

## Start in two minutes

1. In Seedy, open **Settings › API keys** and choose **New key**. Name it after what will use it, pick how long it
   lasts, and copy the key: it's shown in full only once.
2. Ask the server who you are:

   ```bash
   curl https://jellyfin.example.com/Users/Me \
     -H 'Authorization: MediaBrowser Token="YOUR_KEY"'
   ```

   ```json
   { "Name": "Robin", "Id": "43e72b1be0344c499d55732e6a52fc65", "HasPassword": true, "…": "…" }
   ```

3. Ask Seedy what's on your home screen:

   ```bash
   curl https://jellyfin.example.com/Seedy/Home/Continue?limit=5 \
     -H 'Authorization: MediaBrowser Token="YOUR_KEY"'
   ```

## The pages

| Page | What's in it |
| --- | --- |
| [API keys](api-keys.md) | Making a key, sending it, what it can and can't reach, expiry, errors |
| [Jellyfin routes](jellyfin-api.md) | Libraries, browsing, search, images, watched state, playing and downloading |
| [Seedy routes](seedy-api.md) | Home rows, history, watchlist, requests, books, Wrapped |
| [Examples](examples.md) | curl, Python, JavaScript and Home Assistant |

## Good to know

- **Server address.** Use the address you open Seedy at. If your server has a base URL (`https://example.com/jellyfin`),
  every route goes after it: `https://example.com/jellyfin/Users/Me`.
- **Every route, live.** Your server lists all of its routes, Seedy's included, at `/api-docs/swagger/index.html`
  (Jellyfin's API browser). Routes it marks as needing an administrator are refused to API keys.
- **Is it Seedy?** `GET /Seedy/Client` needs no key and answers `{"name": "Seedy", "version": "0.6.4", "api": 1, …}`.
  A 404 means the server runs plain Jellyfin. `api` is the version of Seedy's API that its own apps check.
- **JSON.** Jellyfin's routes answer in PascalCase (`Name`, `Id`); Seedy's in camelCase (`items`, `startedAt`). The
  Jellyfin items inside Seedy's answers keep their PascalCase.
- **Ids** are 32 hexadecimal characters; Jellyfin also takes them with dashes. Dates are ISO 8601, in UTC.
- **Times** in Jellyfin are in ticks: 10,000,000 ticks per second. `RunTimeTicks: 72000000000` is two hours.
- **Languages.** Titles and descriptions come in the library's language. Send `X-Seedy-Language: en` (or `fr`) to get
  them in that language where Seedy knows a translation, as its apps do; Seerr's titles follow it too.
