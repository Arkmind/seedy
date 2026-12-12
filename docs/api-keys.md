# API keys

A personal API key lets a script or an app act as you, without your password. It works like the sign-in of a Seedy
app: same libraries, same parental limits, same watched state, same requests. Each profile makes its own keys in
**Settings › API keys**.

They aren't Jellyfin's API keys (**Admin › API keys**). Those belong to the server rather than to a person, and can do
everything; personal keys can do only what you can, as a regular profile.

## Make a key

1. Open **Settings › API keys** and choose **New key**.
2. Name it after what will use it ("Home Assistant", "Watchlist bot"), so you know which one to revoke later.
3. Choose how long it lasts: **30 days**, **1 month**, **6 months**, **1 year** or **Never**.
4. Copy the key. It's shown in full only this once; afterwards the list shows its last four characters.

A profile can hold up to 50 keys. Keys are made and revoked from a signed-in app only: a key can't make another one.

## Send it

In a header, the way Jellyfin's own apps send their sign-in:

```http
Authorization: MediaBrowser Token="YOUR_KEY"
```

You may name your app in the same header. Jellyfin then shows that name when it plays something, in **Playing now**
and in your history:

```http
Authorization: MediaBrowser Client="Kitchen display", Version="1.2", Device="Kitchen tablet", DeviceId="kitchen-display-1", Token="YOUR_KEY"
```

Or in the address, for links you hand to something that can't set headers, like a video player or an `<img>`:

```text
https://jellyfin.example.com/Videos/ff73fd53520d9b703eadbe03a7a86649/stream?static=true&ApiKey=YOUR_KEY
```

Prefer the header where you can: addresses end up in logs and browser history.

`X-Emby-Token` only works when the server's admin turns on Jellyfin's legacy authorization, which is off by default
in Jellyfin 12.

## What a key can reach

What a Seedy or Jellyfin app signed in as you can, as a regular profile:

- your libraries, and only yours, within your parental limits: browsing, search, details, images, trailers;
- your watched state, favorites, playlists, Continue watching and Next up;
- playing and downloading, as far as your profile may (downloads need the download permission);
- Seedy's home rows, your history, watchlist and Wrapped, your music and book requests;
- Seerr requests, within your Seerr permissions and quota.

What it never reaches, even when your profile is an administrator:

- **The server's administration.** Jellyfin's dashboard routes (users, libraries, plugins, scheduled tasks, logs,
  devices, settings, API keys) and Seedy's admin pages (`/Seedy/Admin/…`, statistics, backups). An administrator's key
  is a regular profile's key.
- **Other profiles.** It can't act for someone else (`?userId=` another profile), list other people's sessions, or
  add someone to a session. Managing everyone's music and book requests is for signed-in administrators.
- **Your account.** Your password, your profile, approving a Quick Connect code, **Settings › Devices** and
  **Settings › API keys**. That keeps a key from turning itself into a longer-lived sign-in.
- **The websocket** (`/socket`). Ask for what you need instead: `/Sessions` for what's playing, `/Seedy/Home/Continue`
  for what you're in the middle of.

A key refused somewhere gets `403 Forbidden`; nothing else changes.

## Expiry and revoking

- A key stops at the exact time it expires. The list says when, and turns orange in its last week.
- **Revoke** in **Settings › API keys** cuts a key off at once.
- **Changing your password revokes all your keys**, as it signs out every other device.
- An administrator can sign a key out from **Admin › Devices**, where it shows under its name with the app
  "Seedy API key". Disabling or deleting a profile stops its keys too.
- **Last used** is updated every few minutes, not on every request.

An expired or revoked key answers `401 Unauthorized`. Make a new one: an old key never comes back.

## Errors

| Status | Means |
| --- | --- |
| `401 Unauthorized` | No key, a mistyped one, or one that expired or was revoked. |
| `403 Forbidden` | The key works, but not there: server administration, another profile, your account or the websocket. |
| `404 Not Found` | No such route, or something that isn't in your libraries. |
| `503 Service Unavailable` | A Seedy route whose service isn't set up on this server, such as music requests without Lidarr. |

When an error has a body, it's a short English sentence, meant for logs rather than for showing to people.

## Keep it safe

A key isn't read-only. It can mark things watched, change your watchlist and requests, and delete files if your
profile may delete them. Treat it like a password:

- one key per app, so revoking one doesn't break the others;
- the shortest lifetime that works for you;
- revoke keys you no longer use: the list shows when each was last used.
