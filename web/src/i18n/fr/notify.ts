/* French for the browser notifications the server writes itself (Services/RequestAlerts.cs, through Services/Words.cs),
   worded as the Android app's. Words they share with the app ("Play", "Movie", "Season {n}"…) are in the other files. */
const fr: Record<string, string> = {
  'Request approved': 'Demande approuvée',
  '{title} · {what}. {service} is looking for it now.': '{title} · {what}. {service} le cherche en ce moment.',
  '{title}. {service} is looking for it now.': '{title}. {service} le cherche en ce moment.',
  '{title} is ready': '{title} est arrivé',
  '{title} is ready to watch': '{title} est prêt à regarder',
  'The movie you asked for is on the server.': 'Le film que vous avez demandé est sur le serveur.',
  'The show you asked for is on the server.': 'La série que vous avez demandée est sur le serveur.',
  'The music you asked for is on the server.': 'La musique que vous avez demandée est sur le serveur.',
  'The book you asked for is on the server.': 'Le livre que vous avez demandé est sur le serveur.',
  'Season {n}, which you asked for, is in {library} now.': 'La saison {n}, que vous avez demandée, est maintenant dans {library}.',
  '{seasons}, which you asked for, are in {library} now.': '{seasons}, que vous avez demandées, sont maintenant dans {library}.',
  'Play {episode}': 'Lire {episode}',
  'See request': 'Voir la demande',
  'whole discography': 'toute la discographie',
  'new releases': 'nouvelles sorties',

  // Two-step activity log (server, Services/TwoStep.cs)
  '{user}\'s sign-in from {device} was stopped on {phone}': 'La connexion de {user} depuis {device} a été bloquée sur {phone}',
  '{user} typed wrong two-step codes {n} times from {device}': '{user} a saisi {n} fois un mauvais code de validation en deux étapes depuis {device}',
  '{user} turned on two-step verification': '{user} a activé la validation en deux étapes',
  '{user} turned off two-step verification': '{user} a désactivé la validation en deux étapes',
  '{admin} turned off two-step verification for {user}': '{admin} a désactivé la validation en deux étapes de {user}',
  'IP address: {ip}': 'Adresse IP : {ip}'
};

export default fr;
