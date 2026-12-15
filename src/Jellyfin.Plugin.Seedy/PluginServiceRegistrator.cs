using Jellyfin.Plugin.Seedy.Data;
using Jellyfin.Plugin.Seedy.Services;
using MediaBrowser.Controller;
using MediaBrowser.Controller.Plugins;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Mvc;
using Microsoft.Extensions.DependencyInjection;

namespace Jellyfin.Plugin.Seedy;

/// <summary>Registers Seedy's services with the server.</summary>
public class PluginServiceRegistrator : IPluginServiceRegistrator
{
    /// <inheritdoc />
    public void RegisterServices(IServiceCollection serviceCollection, IServerApplicationHost applicationHost)
    {
        serviceCollection.AddSingleton<SeedyDatabase>();
        serviceCollection.AddSingleton<PrefsService>();
        serviceCollection.AddSingleton<SeerrService>();
        serviceCollection.AddSingleton<TrailerService>();
        serviceCollection.AddSingleton<BookFiles>();
        serviceCollection.AddSingleton<Audiobooks>();
        serviceCollection.AddSingleton<HomeService>();
        serviceCollection.AddSingleton<PlaybackRecorder>();
        serviceCollection.AddSingleton<Statistics>();
        serviceCollection.AddSingleton<Wrapped>();
        serviceCollection.AddSingleton<HistoryBackfill>();
        serviceCollection.AddSingleton<ContinueWatching>();
        serviceCollection.AddSingleton<WatchlistService>();
        serviceCollection.AddSingleton<MoviePicks>();
        serviceCollection.AddSingleton<DeviceTracker>();
        serviceCollection.AddSingleton<ApiKeys>();
        serviceCollection.AddSingleton<ApiKeyGuard>();
        serviceCollection.AddSingleton<TwoStep>();
        serviceCollection.AddSingleton<TwoStepGate>();
        // Jellyfin keeps ASP.NET's no-op transformation otherwise; this is the only one.
        serviceCollection.AddSingleton<Microsoft.AspNetCore.Authentication.IClaimsTransformation, ApiKeyClaims>();
        serviceCollection.AddSingleton<ClientDecoding>();
        serviceCollection.AddSingleton<LoadedRanges>();
        serviceCollection.AddSingleton<RemoteStates>();
        serviceCollection.AddSingleton<RemoteControlGuard>();
        serviceCollection.AddSingleton<WebPush>();
        serviceCollection.AddSingleton<RequestAlerts>();
        serviceCollection.AddSingleton<TitleLanguages>();
        serviceCollection.AddSingleton<TitleLanguagesFetch>();
        serviceCollection.AddSingleton<TitleLanguageFilter>();
        serviceCollection.Configure<MvcOptions>(o =>
        {
            o.Filters.AddService<ApiKeyGuard>();
            o.Filters.AddService<TwoStepGate>();
            o.Filters.AddService<RemoteControlGuard>();
            o.Filters.AddService<TitleLanguageFilter>();
        });
        serviceCollection.AddSingleton<Services.Media.ServiceHttp>();
        serviceCollection.AddSingleton<Services.Media.LidarrClient>();
        serviceCollection.AddSingleton<Services.Media.ShelfarrClient>();
        serviceCollection.AddSingleton<Services.Media.LibrarrClient>();
        serviceCollection.AddSingleton<Services.Media.ReadarrClient>();
        serviceCollection.AddSingleton<Services.Media.MusicBrainzClient>();
        serviceCollection.AddSingleton<Services.Media.OpenLibraryClient>();
        serviceCollection.AddSingleton<Services.Media.MediaLibrary>();
        serviceCollection.AddSingleton<Services.Media.MediaRequestService>();
        serviceCollection.AddSingleton<Services.Media.MediaDiscoverService>();
        serviceCollection.AddHostedService<Services.Media.MediaSyncService>();
        serviceCollection.AddHostedService(sp => sp.GetRequiredService<PlaybackRecorder>());
        serviceCollection.AddHostedService(sp => sp.GetRequiredService<ContinueWatching>());
        serviceCollection.AddHostedService(sp => sp.GetRequiredService<WatchlistService>());
        serviceCollection.AddHostedService(sp => sp.GetRequiredService<DeviceTracker>());
        serviceCollection.AddHostedService(sp => sp.GetRequiredService<ApiKeys>());
        serviceCollection.AddHostedService(sp => sp.GetRequiredService<LoadedRanges>());
        serviceCollection.AddHostedService(sp => sp.GetRequiredService<RequestAlerts>());
        serviceCollection.AddHostedService(sp => sp.GetRequiredService<TitleLanguagesFetch>());
        serviceCollection.AddTransient<IStartupFilter, ApiKeyStartupFilter>();
        serviceCollection.AddTransient<IStartupFilter, RootRedirectStartupFilter>();
        serviceCollection.AddTransient<IStartupFilter, LoadedRangesStartupFilter>();
    }
}
