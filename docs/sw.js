"use strict";
// Shows the messages the console sends. It keeps no data and touches no other requests.

self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", (event) => event.waitUntil(self.clients.claim()));

self.addEventListener("push", (event) => {
  // Newer iPhones read the message themselves and offer it as event.notification.
  let shown = event.notification;
  if (!shown) {
    try {
      shown = event.data.json().notification;
    } catch {
      shown = null;
    }
  }
  // Something must always be shown: a silent push makes the browser withdraw the permission.
  const title = (shown && shown.title) || "Better Notifier";
  const body = (shown && shown.body) || "Your console sent a message.";
  event.waitUntil(
    Promise.all([
      self.registration.showNotification(title, {
        body,
        icon: "icons/icon-192.png",
        badge: "icons/badge.png",
        tag: "battery",
        renotify: true,
      }),
      self.clients.matchAll({ type: "window" }).then((pages) => pages.forEach((page) => page.postMessage("push"))),
    ])
  );
});

self.addEventListener("notificationclick", (event) => {
  event.notification.close();
  event.waitUntil(
    self.clients.matchAll({ type: "window" }).then((pages) => (pages[0] ? pages[0].focus() : self.clients.openWindow("./")))
  );
});
