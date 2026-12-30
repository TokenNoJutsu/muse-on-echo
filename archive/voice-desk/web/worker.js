"use strict";
// Only public app resources belong here. Never intercept POST, media, credentials or API replies.
const NAME = "voice-desk-shell-3";
const ASSETS = ["/", "/desk.css", "/desk.js", "/mark.svg", "/horizon.svg",
                "/desk.webmanifest", "/icon-192.png", "/icon-512.png"];
self.addEventListener("install", event => {
  event.waitUntil((async () => {
    const assets = await caches.open(NAME);
    await assets.addAll(ASSETS.map(path => new Request(path,{credentials:"omit",cache:"reload"})));
    await self.skipWaiting();
  })());
});
self.addEventListener("activate", event => {
  event.waitUntil((async () => {
    const old = (await caches.keys()).filter(key => key.startsWith("voice-desk-shell-") && key !== NAME);
    await Promise.all(old.map(key => caches.delete(key)));
    await self.clients.claim();
  })());
});
self.addEventListener("fetch", event => {
  const url = new URL(event.request.url);
  if (event.request.method !== "GET" || url.origin !== location.origin ||
      url.search || !ASSETS.includes(url.pathname)) return;
  event.respondWith((async () => {
    const assets = await caches.open(NAME);
    const cached = await assets.match(url.pathname);
    return cached || fetch(event.request);
  })());
});
