/* Seedy's service worker. It only shows the notifications the server pushes (Settings · Profile › Notifications in
   this browser, sent by Services/RequestAlerts.cs) and opens Seedy where one leads. It doesn't handle fetches: pages
   and files load as they always do. The app registers it from src/lib/push.ts. */

self.addEventListener('install', () => self.skipWaiting());

self.addEventListener('push', (event) => {
  let m = {};
  try {
    m = event.data ? event.data.json() : {};
  } catch {
    m = {};
  }
  // Browsers want every push to show something.
  const title = typeof m.title === 'string' && m.title ? m.title : 'Seedy';
  const max = (self.Notification && self.Notification.maxActions) || 2;
  const actions = Array.isArray(m.actions) ? m.actions.slice(0, max) : [];
  event.waitUntil(
    self.registration.showNotification(title, {
      body: m.body || '',
      tag: m.tag || undefined,
      // A request's "ready" replaces its "approved", and still alerts.
      renotify: !!m.tag,
      icon: m.icon || undefined,
      image: m.image || undefined,
      lang: m.lang || undefined,
      data: { url: m.url || '', actions: actions.map((a) => a.url) },
      actions: actions.map((a, i) => ({ action: String(i), title: a.title }))
    })
  );
});

self.addEventListener('notificationclick', (event) => {
  const n = event.notification;
  n.close();
  const data = n.data || {};
  const url = (event.action && data.actions && data.actions[Number(event.action)]) || data.url;
  if (url) event.waitUntil(open(url));
});

/* An open Seedy tab goes there itself (the app listens for "seedy:open"), else a new one opens. Tabs of Jellyfin's
   own web app (/web/, /old/) don't count. */
async function open(url) {
  const target = new URL(url, self.location.origin);
  const tabs = (await self.clients.matchAll({ type: 'window', includeUncontrolled: true }))
    .filter((c) => !/\/(web|old)\//.test(new URL(c.url).pathname));
  const tab = tabs.find((c) => c.focused) || tabs.find((c) => c.visibilityState === 'visible') || tabs[0];
  if (tab) {
    tab.postMessage({ type: 'seedy:open', url: target.pathname + target.search });
    return tab.focus();
  }
  return self.clients.openWindow(target.href);
}
