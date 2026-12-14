// Nocturne dashboard as an installed app: the page itself (and the Firebase library it loads)
// is kept on the device, so the app window opens fast and still opens without a connection.
// The data itself is never stored here: it always comes live from the database.
const CACHE = "nocturne-dashboard-v2";
const SHELL = [
  "./", "index.html", "style.css", "pwa.js", "app.js", "config.js", "logo.png", "manifest.webmanifest",
  "icons/icon-192.png", "icons/icon-512.png", "icons/maskable-192.png", "icons/maskable-512.png",
  "icons/apple-touch-icon.png",
];
// The Firebase library, a fixed version (its address changes when the version does).
const FIREBASE_SDK = "https://www.gstatic.com/firebasejs/";

self.addEventListener("install", (event) => {
  event.waitUntil(caches.open(CACHE).then((c) => c.addAll(SHELL)).then(() => self.skipWaiting()));
});

self.addEventListener("activate", (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE).map((k) => caches.delete(k))))
      .then(() => self.clients.claim()),
  );
});

self.addEventListener("fetch", (event) => {
  const req = event.request;
  if (req.method !== "GET") return;
  const url = new URL(req.url);

  // The dashboard's own files: the newest from the server, the kept copy when offline.
  if (url.origin === self.location.origin) {
    // Firebase's sign-in helper pages are left alone.
    if (url.pathname.startsWith("/__/")) return;
    event.respondWith(
      fetch(req)
        .then((res) => {
          if (res.ok) { const copy = res.clone(); caches.open(CACHE).then((c) => c.put(req, copy)); }
          return res;
        })
        .catch(() => caches.match(req, { ignoreSearch: true }).then((hit) => hit || caches.match("index.html"))),
    );
    return;
  }

  // The Firebase library (same version = same file): from the device once kept.
  // A failed first download is tried once more.
  if (req.url.startsWith(FIREBASE_SDK)) {
    event.respondWith(
      caches.match(req).then((hit) => hit || fetch(req).then((res) => {
        if (res.ok) { const copy = res.clone(); caches.open(CACHE).then((c) => c.put(req, copy)); }
        return res;
      })).catch(() => fetch(req.url, { mode: "cors", credentials: "omit" })),
    );
  }
  // Everything else (sign-in, database) goes straight to the network.
});
