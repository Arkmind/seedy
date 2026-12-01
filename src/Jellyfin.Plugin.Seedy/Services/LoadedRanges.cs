using System;
using System.Collections.Concurrent;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using MediaBrowser.Controller.Library;
using MediaBrowser.Controller.MediaEncoding;
using MediaBrowser.Controller.Session;
using MediaBrowser.Model.Session;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Microsoft.Extensions.DependencyInjection;
using Microsoft.Extensions.Hosting;

namespace Jellyfin.Plugin.Seedy.Services;

/// <summary>
/// How far into a title each device playing it has what it needs, for the admin's Playing now. A direct play: Jellyfin
/// only knows the position, so Seedy counts the bytes it sends for the file (/Videos/{id}/stream, /Audio/{id}/stream and
/// /universal) and gives the stretch being loaded as a share of the file, roughly a share of the running time. A
/// conversion: how far ffmpeg got, which Jellyfin's session forgets once ffmpeg exits, even when it reached the end.
/// </summary>
public sealed class LoadedRanges : IHostedService
{
    private static readonly TimeSpan KeepFor = TimeSpan.FromHours(6);
    private const int MaxDone = 256;
    private readonly ConcurrentDictionary<(string Device, string Item), Download> _downloads = new();
    private readonly ConcurrentDictionary<string, string> _playSessions = new(StringComparer.Ordinal);
    private readonly ISessionManager _sessions;

    /// <summary>
    /// Initializes a new instance of the <see cref="LoadedRanges"/> class.
    /// </summary>
    /// <param name="sessions">Session manager.</param>
    public LoadedRanges(ISessionManager sessions)
    {
        _sessions = sessions;
    }

    /// <inheritdoc />
    public Task StartAsync(CancellationToken cancellationToken)
    {
        _sessions.PlaybackStart += OnPlayback;
        _sessions.PlaybackProgress += OnPlayback;
        _sessions.PlaybackStopped += OnStopped;
        return Task.CompletedTask;
    }

    /// <inheritdoc />
    public Task StopAsync(CancellationToken cancellationToken)
    {
        _sessions.PlaybackStart -= OnPlayback;
        _sessions.PlaybackProgress -= OnPlayback;
        _sessions.PlaybackStopped -= OnStopped;
        return Task.CompletedTask;
    }

    /// <summary>Lists how far each conversion has got, as a share of the title (0–1).</summary>
    /// <param name="transcodes">Transcode manager.</param>
    /// <returns>Device id, item id and the share converted.</returns>
    public IReadOnlyList<(string Device, string ItemId, double End)> Converted(ITranscodeManager transcodes)
    {
        var list = new List<(string, string, double)>();
        foreach (var session in _sessions.Sessions)
        {
            if (session.NowPlayingItem is not { } item || session.DeviceId is not { } device
                || session.PlayState?.PlayMethod is not (PlayMethod.Transcode or PlayMethod.DirectStream)
                || !_playSessions.TryGetValue(device, out var playSession)
                || transcodes.GetTranscodingJob(playSession) is not { } job)
            {
                continue;
            }

            // Exiting clears the percentage; a clean exit means ffmpeg reached the end. A job stopped for a seek is
            // gone from the list before it exits, and the new one carries on under the same play session.
            double? end = job.HasExited ? (job.ExitCode == 0 ? 1 : null) : job.CompletionPercentage / 100;
            if (end is double e)
            {
                list.Add((device, item.Id.ToString("N"), Math.Clamp(e, 0, 1)));
            }
        }

        return list;
    }

    private void OnPlayback(object? sender, PlaybackProgressEventArgs e)
    {
        if (!string.IsNullOrEmpty(e.DeviceId) && !string.IsNullOrEmpty(e.PlaySessionId))
        {
            _playSessions[e.DeviceId] = e.PlaySessionId;
        }
    }

    private void OnStopped(object? sender, PlaybackStopEventArgs e)
    {
        if (!string.IsNullOrEmpty(e.DeviceId))
        {
            _playSessions.TryRemove(e.DeviceId, out _);
        }
    }

    /// <summary>Starts counting a response that sends the file from <paramref name="start"/>.</summary>
    /// <param name="device">Device id, or "ip:" and the address when the request names no device.</param>
    /// <param name="itemId">Item id ("N").</param>
    /// <param name="start">First byte sent.</param>
    /// <param name="total">The file's size.</param>
    /// <returns>The response's span, to move with <see cref="Span.Reached"/> and end with <see cref="Close"/>.</returns>
    public Span Open(string device, string itemId, long start, long total)
    {
        var download = _downloads.GetOrAdd((device, itemId), _ => new Download());
        var span = new Span(download, start);
        lock (download)
        {
            // Another version of the title (a different file) starts over.
            if (download.Total != total)
            {
                download.Total = total;
                download.Done.Clear();
                download.Active.Clear();
            }

            download.Active.Add(span);
            download.Touch(start);
        }

        var stale = DateTime.UtcNow.Ticks - KeepFor.Ticks;
        foreach (var key in _downloads.Where(d => d.Value.At < stale).Select(d => d.Key).ToList())
        {
            _downloads.TryRemove(key, out _);
        }

        return span;
    }

    /// <summary>Ends a response: what it sent joins the device's loaded stretches.</summary>
    /// <param name="span">The response's span.</param>
    public static void Close(Span span)
    {
        var download = span.Download;
        lock (download)
        {
            if (!download.Active.Remove(span))
            {
                return;
            }

            if (span.End > span.Start)
            {
                download.Done.Add((span.Start, span.End));
                download.Done = Merge(download.Done);
                if (download.Done.Count > MaxDone)
                {
                    download.Done.RemoveAt(0);
                }
            }
        }
    }

    /// <summary>Lists, for each device and title, the stretch it is loading or loaded last.</summary>
    /// <returns>Device (or "ip:" address), item id, and the stretch's start and end as shares of the file (0–1).</returns>
    public IReadOnlyList<(string Device, string ItemId, double Start, double End)> List()
    {
        var list = new List<(string, string, double, double)>();
        foreach (var (key, download) in _downloads)
        {
            lock (download)
            {
                if (download.Total <= 0)
                {
                    continue;
                }

                var last = download.Last;
                var stretches = Merge(download.Done.Concat(download.Active.Select(s => (s.Start, s.End))).ToList());
                foreach (var (start, end) in stretches)
                {
                    if (start <= last && last <= end && end > start)
                    {
                        list.Add((key.Device, key.Item, Math.Min(1, (double)start / download.Total), Math.Min(1, (double)end / download.Total)));
                        break;
                    }
                }
            }
        }

        return list;
    }

    /* Sorted, with touching or overlapping stretches joined. */
    private static List<(long Start, long End)> Merge(List<(long Start, long End)> stretches)
    {
        var merged = new List<(long Start, long End)>();
        foreach (var s in stretches.Where(s => s.End > s.Start).OrderBy(s => s.Start))
        {
            if (merged.Count > 0 && s.Start <= merged[^1].End)
            {
                merged[^1] = (merged[^1].Start, Math.Max(merged[^1].End, s.End));
            }
            else
            {
                merged.Add(s);
            }
        }

        return merged;
    }

    /// <summary>One device's downloads of one title.</summary>
    internal sealed class Download
    {
        private long _last;
        private long _at = DateTime.UtcNow.Ticks;

        public long Total { get; set; }

        public List<(long Start, long End)> Done { get; set; } = new();

        public List<Span> Active { get; } = new();

        /// <summary>Gets the byte the device received last, which places it in the file.</summary>
        public long Last => Interlocked.Read(ref _last);

        public long At => Interlocked.Read(ref _at);

        public void Touch(long position)
        {
            Interlocked.Exchange(ref _last, position);
            Interlocked.Exchange(ref _at, DateTime.UtcNow.Ticks);
        }
    }

    /// <summary>One response: where it started in the file and how far it got.</summary>
    public sealed class Span
    {
        private long _end;

        internal Span(Download download, long start)
        {
            Download = download;
            Start = start;
            _end = start;
        }

        /// <summary>Gets the first byte sent.</summary>
        public long Start { get; }

        /// <summary>Gets the byte after the last one sent.</summary>
        public long End => Interlocked.Read(ref _end);

        internal Download Download { get; }

        /// <summary>Moves the end after a write.</summary>
        /// <param name="end">The byte after the last one sent.</param>
        public void Reached(long end)
        {
            Interlocked.Exchange(ref _end, end);
            Download.Touch(end);
        }
    }
}

/// <summary>Counts what Jellyfin sends for files played directly (see <see cref="LoadedRanges"/>).</summary>
public sealed class LoadedRangesStartupFilter : IStartupFilter
{
    private static readonly Regex StreamPath = new(
        @"/(?:videos|audio)/([0-9a-f]{32}|[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12})/(?:stream(?:\.[a-z0-9]+)?|universal)$",
        RegexOptions.IgnoreCase | RegexOptions.CultureInvariant | RegexOptions.Compiled);

    /// <inheritdoc />
    public Action<IApplicationBuilder> Configure(Action<IApplicationBuilder> next)
    {
        return app =>
        {
            var ranges = app.ApplicationServices.GetRequiredService<LoadedRanges>();
            app.Use((context, inner) => Count(context, inner, ranges));
            next(app);
        };
    }

    private static async Task Count(HttpContext context, Func<Task> next, LoadedRanges ranges)
    {
        var match = HttpMethods.IsGet(context.Request.Method) ? StreamPath.Match(context.Request.Path.Value ?? string.Empty) : Match.Empty;
        if (!match.Success)
        {
            await next().ConfigureAwait(false);
            return;
        }

        var body = context.Response.Body;
        var counting = new CountingStream(body, context, ranges, Guid.Parse(match.Groups[1].Value).ToString("N"));
        context.Response.Body = counting;
        try
        {
            await next().ConfigureAwait(false);
        }
        finally
        {
            context.Response.Body = body;
            counting.Finish();
        }
    }

    /* The response body, counting bytes as they go out. Jellyfin sends a file with ranges, so the response says where
       in the file it starts (Content-Range) and the file's size; a whole-file 200 starts at 0. Transcoded streams have
       no size and aren't counted (Jellyfin reports their progress itself). */
    private sealed class CountingStream : Stream
    {
        private readonly Stream _inner;
        private readonly HttpContext _context;
        private readonly LoadedRanges _ranges;
        private readonly string _itemId;
        private bool _begun;
        private LoadedRanges.Span? _span;
        private long _written;

        public CountingStream(Stream inner, HttpContext context, LoadedRanges ranges, string itemId)
        {
            _inner = inner;
            _context = context;
            _ranges = ranges;
            _itemId = itemId;
        }

        public override bool CanRead => false;

        public override bool CanSeek => false;

        public override bool CanWrite => true;

        public override long Length => throw new NotSupportedException();

        public override long Position
        {
            get => throw new NotSupportedException();
            set => throw new NotSupportedException();
        }

        public void Finish()
        {
            if (_span is not null)
            {
                LoadedRanges.Close(_span);
                _span = null;
            }
        }

        public override void Write(byte[] buffer, int offset, int count)
        {
            _inner.Write(buffer, offset, count);
            Sent(count);
        }

        public override void Write(ReadOnlySpan<byte> buffer)
        {
            _inner.Write(buffer);
            Sent(buffer.Length);
        }

        public override async Task WriteAsync(byte[] buffer, int offset, int count, CancellationToken cancellationToken)
        {
            await _inner.WriteAsync(buffer.AsMemory(offset, count), cancellationToken).ConfigureAwait(false);
            Sent(count);
        }

        public override async ValueTask WriteAsync(ReadOnlyMemory<byte> buffer, CancellationToken cancellationToken = default)
        {
            await _inner.WriteAsync(buffer, cancellationToken).ConfigureAwait(false);
            Sent(buffer.Length);
        }

        public override void Flush() => _inner.Flush();

        public override Task FlushAsync(CancellationToken cancellationToken) => _inner.FlushAsync(cancellationToken);

        public override int Read(byte[] buffer, int offset, int count) => throw new NotSupportedException();

        public override long Seek(long offset, SeekOrigin origin) => throw new NotSupportedException();

        public override void SetLength(long value) => throw new NotSupportedException();

        private void Sent(int count)
        {
            if (!_begun)
            {
                _begun = true;
                Begin();
            }

            if (_span is not null && count > 0)
            {
                _written += count;
                _span.Reached(_span.Start + _written);
            }
        }

        private void Begin()
        {
            var response = _context.Response;
            long start, total;
            var range = response.GetTypedHeaders().ContentRange;
            if (response.StatusCode == StatusCodes.Status206PartialContent && range?.From is long from && range.Length is long length)
            {
                (start, total) = (from, length);
            }
            else if (response.StatusCode == StatusCodes.Status200OK && response.ContentLength is long size)
            {
                (start, total) = (0, size);
            }
            else
            {
                return;
            }

            var device = Device();
            if (total > 0 && device.Length > 0)
            {
                _span = _ranges.Open(device, _itemId, start, total);
            }
        }

        /* By the first write Jellyfin has signed the request in, so the token's device is known. Without a token, the
           device id in the address, then the client's address (as Jellyfin keeps it on the session). */
        private string Device()
        {
            var device = _context.User.FindFirst("Jellyfin-DeviceId")?.Value;
            if (string.IsNullOrEmpty(device))
            {
                device = _context.Request.Query["deviceId"].ToString();
            }

            if (string.IsNullOrEmpty(device) && _context.Connection.RemoteIpAddress is { } ip)
            {
                device = "ip:" + (ip.IsIPv4MappedToIPv6 ? ip.MapToIPv4() : ip);
            }

            return device ?? string.Empty;
        }
    }
}
