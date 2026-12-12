using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Text;
using Jellyfin.Data;
using Jellyfin.Database.Implementations.Entities;
using Jellyfin.Database.Implementations.Enums;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Controller.Dto;
using MediaBrowser.Controller.Entities;
using MediaBrowser.Controller.Entities.TV;
using MediaBrowser.Controller.Library;
using Microsoft.AspNetCore.Authorization;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Mvc;

namespace Jellyfin.Plugin.Seedy.Api;

/// <summary>
/// Stream URLs for other players (VLC, mpv, Kodi…). Jellyfin's "Copy stream URL" gives one file,
/// /Items/{id}/Download?ApiKey=…; this gives a season or a whole show as one M3U8 playlist of those URLs, in the order
/// the apps list the episodes. Like Jellyfin's, the URLs carry the token they were asked with, so they work for as long
/// as that sign-in does.
/// </summary>
[ApiController]
[Route("Seedy/Items")]
[Authorize]
public class StreamController : ControllerBase
{
    private const string Mime = "audio/x-mpegurl";
    private readonly IUserManager _users;
    private readonly ILibraryManager _library;

    /// <summary>
    /// Initializes a new instance of the <see cref="StreamController"/> class.
    /// </summary>
    /// <param name="users">User manager.</param>
    /// <param name="library">Library manager.</param>
    public StreamController(IUserManager users, ILibraryManager library)
    {
        _users = users;
        _library = library;
    }

    /// <summary>
    /// A season's episodes, or a show's (season by season, specials last), as an extended M3U playlist: one
    /// #EXTINF line per file ("Show - S01E02 - Name", its length), and for a show each season as a group (group-title and
    /// #EXTGRP, which IPTV-style players list as folders). Only files this person may download, like Jellyfin's own.
    /// </summary>
    /// <param name="itemId">A season or a series.</param>
    /// <returns>The playlist (audio/x-mpegurl, not HLS's type, which players would read as one stream).</returns>
    [HttpGet("{itemId}/Stream.m3u8")]
    public ActionResult Playlist([FromRoute] Guid itemId)
    {
        var user = User.GetUser(_users);
        var token = User.GetClaim("Jellyfin-Token");
        if (user is null || string.IsNullOrEmpty(token))
        {
            return Unauthorized();
        }

        if (!user.HasPermission(PermissionKind.EnableContentDownloading))
        {
            return StatusCode(StatusCodes.Status403Forbidden, new { message = "Downloads are off for this profile." });
        }

        if (_library.GetItemById(itemId) is not { } item || !item.IsVisible(user) || item is not (Season or Series))
        {
            return NotFound();
        }

        var options = new DtoOptions(false);
        var groups = item switch
        {
            Series series => SeasonsInOrder(series, user, options),
            _ => [(Season)item]
        };

        // A special that airs within a season comes with that season, then not again with the specials (as in Jellyfin).
        var seen = new HashSet<Guid>();
        var entries = groups
            .Select(s => (Season: s, Episodes: s.GetEpisodes(user, options, false).OfType<Episode>()
                .Where(e => !e.IsVirtualItem && !e.IsMissingEpisode && e.CanDownload(user) && seen.Add(e.Id))
                .ToList()))
            .Where(g => g.Episodes.Count > 0)
            .ToList();
        if (entries.Count == 0)
        {
            return NotFound(new { message = "Nothing to stream here." });
        }

        var show = item is Series ? item.Name : ((Season)item).SeriesName;
        var title = item is Series ? show : $"{show} - {item.Name}";
        var server = ServerUrl();
        var text = new StringBuilder("#EXTM3U\n");
        text.Append("#PLAYLIST:").Append(Line(title)).Append('\n');
        foreach (var (season, episodes) in entries)
        {
            var group = item is Series ? Attribute(season.Name) : null;
            if (group is not null)
            {
                text.Append("#EXTGRP:").Append(group).Append('\n');
            }

            foreach (var ep in episodes)
            {
                var seconds = ep.RunTimeTicks is > 0 ? (long)Math.Round((double)ep.RunTimeTicks.Value / TimeSpan.TicksPerSecond) : -1;
                text.Append("#EXTINF:").Append(seconds.ToString(CultureInfo.InvariantCulture));
                if (group is not null)
                {
                    text.Append(" group-title=\"").Append(group).Append('"');
                }

                text.Append(',').Append(Line(EntryName(show, ep))).Append('\n');
                text.Append(server).Append("/Items/").Append(ep.Id.ToString("N")).Append("/Download?ApiKey=").Append(Uri.EscapeDataString(token)).Append('\n');
            }
        }

        Response.Headers.CacheControl = "no-store";
        return File(new UTF8Encoding(false).GetBytes(text.ToString()), Mime + "; charset=utf-8", FileName(title) + ".m3u8");
    }

    /* Regular seasons by number, then the specials and anything without a number. */
    private static List<Season> SeasonsInOrder(Series series, User user, DtoOptions options)
        => series.GetSeasons(user, options).OfType<Season>()
            .OrderBy(s => s.IndexNumber is > 0 ? 0 : 1)
            .ThenBy(s => s.IndexNumber ?? int.MaxValue)
            .ThenBy(s => s.SortName, StringComparer.OrdinalIgnoreCase)
            .ToList();

    /* "Show - S01E02 - Name". VLC reads what's before the first " - " as the artist, so the show goes first. */
    private static string EntryName(string? show, Episode ep)
    {
        var number = ep.IndexNumber is int n
            ? string.Create(CultureInfo.InvariantCulture, $"S{ep.ParentIndexNumber ?? 0:00}E{n:00}") + (ep.IndexNumberEnd is int end && end > n ? string.Create(CultureInfo.InvariantCulture, $"-E{end:00}") : string.Empty)
            : null;
        return string.Join(" - ", new[] { show, number, ep.Name }.Where(s => !string.IsNullOrWhiteSpace(s)));
    }

    /* The server as the player reached it: a reverse proxy's scheme and host when it says so (Jellyfin only applies
       them for known proxies), and Jellyfin's base URL. */
    private string ServerUrl()
    {
        static string? First(string? value) => value?.Split(',')[0].Trim() is { Length: > 0 } v ? v : null;
        var proto = First(Request.Headers["X-Forwarded-Proto"]);
        var scheme = proto is "http" or "https" ? proto : Request.Scheme;
        var host = First(Request.Headers["X-Forwarded-Host"]) ?? Request.Host.Value;
        return $"{scheme}://{host}{Request.PathBase}";
    }

    private static string Line(string? text) => (text ?? string.Empty).Replace('\r', ' ').Replace('\n', ' ').Trim();

    /* A group name inside group-title="…": VLC 3 and mpv end the attributes at the first comma. */
    private static string? Attribute(string? text)
        => Line(text).Replace(",", string.Empty, StringComparison.Ordinal).Replace('"', '\'') is { Length: > 0 } v ? v : null;

    private static string FileName(string? text)
    {
        var invalid = Path.GetInvalidFileNameChars().Concat(['/', '\\', ':', '*', '?', '"', '<', '>', '|']).ToHashSet();
        var name = new string(Line(text).Select(c => invalid.Contains(c) ? ' ' : c).ToArray()).Trim();
        return name.Length > 0 ? name : "Stream";
    }
}
