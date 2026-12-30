// Arion web push. Shows each alert as a notification and, when it is
// clicked, focuses an open Arion tab (or opens one) on the alert's race.
'use strict';

self.addEventListener('install', () => self.skipWaiting());
self.addEventListener('activate', (event) => event.waitUntil(self.clients.claim()));

self.addEventListener('push', (event) => {
  let alert = {};
  try {
    alert = event.data ? event.data.json() : {};
  } catch (_) {
    alert = { title: 'Arion', body: event.data ? event.data.text() : '' };
  }
  const title = alert.title || 'Arion';
  event.waitUntil(
    self.registration.showNotification(title, {
      body: alert.body || '',
      tag: alert.id ? 'arion-' + alert.id : undefined,
      icon: 'icons/Icon-192.png',
      badge: 'icons/Icon-192.png',
      data: { url: typeof alert.url === 'string' ? alert.url : '/alerts' },
    }),
  );
});

self.addEventListener('notificationclick', (event) => {
  event.notification.close();
  const path = event.notification.data && event.notification.data.url;
  // Only app paths: never navigate to whatever a payload names.
  const safe = typeof path === 'string' && /^\/[A-Za-z0-9/_-]*$/.test(path) ? path : '/alerts';
  const target = new URL(self.registration.scope).origin + '/#' + safe;
  event.waitUntil(
    self.clients.matchAll({ type: 'window', includeUncontrolled: true }).then((tabs) => {
      for (const tab of tabs) {
        if (new URL(tab.url).origin === new URL(target).origin && 'focus' in tab) {
          return tab.navigate(target).then((t) => (t || tab).focus());
        }
      }
      return self.clients.openWindow(target);
    }),
  );
});
