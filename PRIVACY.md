# Seedy privacy policy

*Last updated: 25 December 2026* · [Version française](#politique-de-confidentialité-de-seedy)

Seedy is an app for your own [Jellyfin](https://jellyfin.org) media server: the Android app for phones and TVs, the web
app, and the Jellyfin plugin they work with. This policy covers all three. Seedy is an independent open-source project,
not affiliated with Jellyfin.

## In short

- **Seedy has no servers of its own.** Its developer never receives your data: there's no Seedy account, no
  analytics, no advertising, no tracking and no crash reporting.
- **The app talks to the Jellyfin server you sign in to.** What it sends stays on that server, which you run, or the
  person who invited you runs.

## What goes to your Jellyfin server

For Seedy to work, the app sends these to the server you chose:

- your user name and password when you sign in (the server answers with a sign-in token, which the app keeps on the
  device);
- your device's name (such as its model) and a device ID made from Android's ID for the app, so the server knows
  where you're signed in;
- what you watch, listen to and read, and how far you got, so you can carry on where you left off, as well as your
  favorites, watchlist, playlists, ratings and requests;
- what you search for;
- a profile picture, if you choose one;
- your settings, so they follow you to your other devices.

**Who can see it:** the people who run the server (its admins) can see it in Jellyfin and in Seedy's admin pages, such
as what's playing now, viewing history and statistics. Seedy's developer can't.

**How long it's kept, and deleting it:** the server keeps it until it's deleted. To delete your account and its data,
ask the server's admin; if you run the server, delete the user under Admin › Users. Removing a history entry or a
download in the app deletes it right away.

**Encryption:** if your server's address starts with `https://`, everything is encrypted on the way. With `http://`
(common for a server at home) it isn't, so use `https://` for a server you reach over the internet.

## Other services the app reaches

- **GitHub** (`api.github.com`): the app reads Seedy's list of releases to tell you what's new in an update. Nothing
  about you is sent, but GitHub sees your IP address, as any website would. If you installed the app from GitHub
  rather than Google Play, updates are downloaded from GitHub too.
  [GitHub's privacy statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement)
- **Google Play**: if you installed the app from Google Play, it asks Google Play whether an update is available.
  [Google's privacy policy](https://policies.google.com/privacy)
- **The Movie Database** (`image.tmdb.org`): posters of titles you can request are loaded from TMDB.
  [TMDB's privacy policy](https://www.themoviedb.org/privacy-policy)
- **YouTube**: trailers open on YouTube. [Google's privacy policy](https://policies.google.com/privacy)
- **Google Cast**: in the web app, opening the "Play on" menu loads Google's casting script, which finds the TVs and
  speakers on your network. If you cast, your TV opens Jellyfin's own player page (`apps.jellyfin.org`) and gets your
  server's address and your sign-in token, so it can play from your server.
  [Google's privacy policy](https://policies.google.com/privacy)
- **Your local network**: when you add a server, the app looks for Jellyfin servers on your Wi-Fi. The message stays on
  your network.
- **Services your admin connects** (such as Seerr for requests) are reached through your Jellyfin server, not by the
  app directly.

## On your device

Downloads for watching offline, cached pictures, your settings and your sign-in token are kept in the app's own
storage. They're removed when you delete the downloads, sign out or uninstall the app.

## Android permissions

- **Internet and network state**: to reach your server, and to know when you're offline.
- **Notifications**: when a title you requested is ready, about downloads, and when an update is installed. You can
  turn them off.
- **Foreground services** (media playback, data sync): to keep playing and downloading when the app is in the
  background.
- **Install packages**: only in the app downloaded from GitHub, to install its own updates. The Google Play version
  doesn't ask for it.

## The web app and the plugin

The plugin runs on your Jellyfin server and keeps Seedy's data there: viewing history, statistics, settings and
personal API keys. The web app keeps your settings and downloads in your browser. If you turn on alerts in the web app,
your browser's own push service (for example Google's for Chrome, or Mozilla's for Firefox) delivers them. They're
encrypted for your browser, so that service can't read them.

## Changes

When this policy changes, the new version is published here with its date at the top. Earlier versions are in the
history of this file.

## Contact

Questions about this policy: [open an issue](https://github.com/Arkmind/seedy/issues) on GitHub.

---

# Politique de confidentialité de Seedy

*Dernière mise à jour : 25 décembre 2026*

Seedy est une application pour votre propre serveur multimédia [Jellyfin](https://jellyfin.org) : l’application
Android pour téléphones et TV, l’application web, et le plugin Jellyfin qui les fait fonctionner. Cette politique
couvre les trois. Seedy est un projet open source indépendant, sans lien avec Jellyfin.

## En bref

- **Seedy n’a aucun serveur à lui.** Son développeur ne reçoit jamais vos données : pas de compte Seedy, pas de
  statistiques d’usage, pas de publicité, pas de suivi, pas de rapports de plantage.
- **L’application échange avec le serveur Jellyfin auquel vous vous connectez.** Ce qu’elle envoie reste sur ce
  serveur, que vous gérez, ou que gère la personne qui vous a invité.

## Ce qui va à votre serveur Jellyfin

Pour fonctionner, l’application envoie au serveur que vous avez choisi :

- votre nom d’utilisateur et votre mot de passe à la connexion (le serveur répond avec un jeton de connexion, gardé
  sur l’appareil) ;
- le nom de votre appareil (son modèle, par exemple) et un identifiant d’appareil tiré de l’identifiant Android de
  l’application, pour que le serveur sache où vous êtes connecté ;
- ce que vous regardez, écoutez et lisez, et où vous en êtes, pour reprendre là où vous vous êtes arrêté, ainsi que
  vos favoris, votre liste à regarder, vos playlists, vos notes et vos demandes ;
- ce que vous recherchez ;
- une photo de profil, si vous en choisissez une ;
- vos réglages, pour les retrouver sur vos autres appareils.

**Qui peut le voir :** les personnes qui gèrent le serveur (ses administrateurs) le voient dans Jellyfin et dans les
pages d’administration de Seedy, comme la lecture en cours, l’historique et les statistiques. Le développeur de Seedy,
non.

**Durée de conservation et suppression :** le serveur le garde jusqu’à sa suppression. Pour supprimer votre compte et
ses données, demandez à l’administrateur du serveur ; si vous gérez le serveur, supprimez l’utilisateur dans
Admin › Utilisateurs. Retirer une entrée de l’historique ou un téléchargement dans l’application le supprime aussitôt.

**Chiffrement :** si l’adresse de votre serveur commence par `https://`, tout est chiffré en chemin. Avec `http://`
(courant pour un serveur à la maison), ce n’est pas le cas : utilisez `https://` pour un serveur joint par internet.

## Autres services contactés par l’application

- **GitHub** (`api.github.com`) : l’application lit la liste des versions de Seedy pour vous présenter les nouveautés
  d’une mise à jour. Rien ne vous concerne dans la demande, mais GitHub voit votre adresse IP, comme tout site web. Si
  vous avez installé l’application depuis GitHub et non Google Play, les mises à jour sont aussi téléchargées depuis
  GitHub.
- **Google Play** : si vous avez installé l’application depuis Google Play, elle lui demande si une mise à jour est
  disponible.
- **The Movie Database** (`image.tmdb.org`) : les affiches des titres que vous pouvez demander viennent de TMDB.
- **YouTube** : les bandes-annonces s’ouvrent sur YouTube.
- **Google Cast** : dans l’application web, ouvrir le menu « Lire sur » charge le script de diffusion de Google, qui
  trouve les TV et enceintes de votre réseau. Si vous diffusez, votre TV ouvre la page de lecture de Jellyfin
  (`apps.jellyfin.org`) et reçoit l’adresse de votre serveur et votre jeton de connexion, pour lire depuis votre
  serveur.
- **Votre réseau local** : quand vous ajoutez un serveur, l’application cherche les serveurs Jellyfin de votre Wi-Fi.
  Le message reste sur votre réseau.
- **Les services connectés par l’administrateur** (comme Seerr pour les demandes) passent par votre serveur Jellyfin,
  pas directement par l’application.

## Sur votre appareil

Les téléchargements pour regarder hors connexion, les images en cache, vos réglages et votre jeton de connexion restent
dans l’espace de l’application. Ils sont effacés quand vous supprimez les téléchargements, vous déconnectez ou
désinstallez l’application.

## Autorisations Android

- **Internet et état du réseau** : pour joindre votre serveur, et savoir quand vous êtes hors connexion.
- **Notifications** : quand un titre demandé est prêt, pour les téléchargements, et quand une mise à jour est
  installée. Vous pouvez les désactiver.
- **Services de premier plan** (lecture, synchronisation) : pour continuer la lecture et les téléchargements quand
  l’application est en arrière-plan.
- **Installation d’applications** : seulement dans l’application téléchargée depuis GitHub, pour installer ses mises
  à jour. La version Google Play ne la demande pas.

## L’application web et le plugin

Le plugin tourne sur votre serveur Jellyfin et y garde les données de Seedy : historique, statistiques, réglages et
clés API personnelles. L’application web garde vos réglages et vos téléchargements dans votre navigateur. Si vous
activez les alertes dans l’application web, c’est le service de notifications de votre navigateur (celui de Google
pour Chrome, ou de Mozilla pour Firefox, par exemple) qui les livre. Elles sont chiffrées pour votre navigateur : ce
service ne peut pas les lire.

## Modifications

Quand cette politique change, la nouvelle version est publiée ici avec sa date en haut. Les versions précédentes sont
dans l’historique de ce fichier.

## Contact

Une question sur cette politique : [ouvrez une issue](https://github.com/Arkmind/seedy/issues) sur GitHub.
