// Nocturne dashboard: reads users/ from the Realtime Database (admin only, enforced by the
// database rules) and shows accounts, devices, playlists and liked songs. Read-only.
import { initializeApp } from "https://www.gstatic.com/firebasejs/13.5.0/firebase-app.js";
import { getAuth, GoogleAuthProvider, signInWithPopup, signOut, onAuthStateChanged } from "https://www.gstatic.com/firebasejs/13.5.0/firebase-auth.js";
import { getDatabase, ref, onValue } from "https://www.gstatic.com/firebasejs/13.5.0/firebase-database.js";

const app = initializeApp(window.NOCTURNE_FIREBASE);
const auth = getAuth(app);
const db = getDatabase(app);

const $ = (id) => document.getElementById(id);
const screens = ["loading", "login", "denied", "dash"];
function show(name) { for (const s of screens) $(s).hidden = s !== name; }

/** Builds an element; strings become text (never HTML), so data from the database can't inject markup. */
function el(tag, attrs = {}, ...children) {
  const e = document.createElement(tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v == null || v === false) continue;
    if (k === "class") e.className = v;
    else if (k.startsWith("on")) e.addEventListener(k.slice(2), v);
    else e.setAttribute(k, v === true ? "" : v);
  }
  for (const c of children.flat()) if (c != null && c !== false) e.append(c instanceof Node ? c : String(c));
  return e;
}

// ---- Reading the synced data (same rules as the app: SyncModel.kt) -------------------------

const values = (o) => (o == null ? [] : Array.isArray(o) ? o.filter((x) => x != null) : Object.values(o));
const cmp = (a, b) => (a < b ? -1 : a > b ? 1 : 0);
const present = (t) => (t.a || 0) > (t.r || 0);

function touched(p) {
  let m = Math.max(p.nameAt || 0, p.metaAt || 0, p.orderAt || 0, p.createdAt || 0);
  for (const t of values(p.tracks)) m = Math.max(m, t.a || 0, t.r || 0);
  return m;
}

function songsOf(p) {
  const pres = values(p.tracks).filter((t) => t.t && present(t));
  const place = new Map();
  values(p.order).forEach((id, i) => { if (!place.has(id)) place.set(id, i); });
  const known = pres.filter((t) => place.has(t.t.id)).sort((x, y) => place.get(x.t.id) - place.get(y.t.id));
  const rest = pres.filter((t) => !place.has(t.t.id)).sort((x, y) => (x.a - y.a) || cmp(x.t.id, y.t.id));
  return [...known, ...rest].map((t) => t.t);
}

function playlistsOf(u) {
  const list = values(u.playlists).filter((p) => p.id && touched(p) > (p.deletedAt || 0));
  const place = new Map();
  values(u.meta && u.meta.o).forEach((id, i) => { if (!place.has(id)) place.set(id, i); });
  const fresh = list.filter((p) => !place.has(p.id)).sort((x, y) => (y.createdAt || 0) - (x.createdAt || 0) || cmp(x.id, y.id));
  const known = list.filter((p) => place.has(p.id)).sort((x, y) => place.get(x.id) - place.get(y.id));
  return [...fresh, ...known].map((p) => {
    const songs = songsOf(p);
    return { id: p.id, name: p.name || "(tanpa nama)", source: p.source || "Wave", owner: p.owner, art: p.art || songs.find((s) => s.artworkUrl)?.artworkUrl, songs };
  });
}

const likedOf = (u) => values(u.liked).filter((l) => l.t && present(l)).sort((x, y) => (y.a - x.a) || cmp(x.t.id, y.t.id)).map((l) => l.t);
const devicesOf = (u) => values(u.devices).sort((a, b) => (b.lastSeen || 0) - (a.lastSeen || 0));
const KEEP_MS = 2 * 86400 * 1000;
/** Play history (2 days), newest first: same rules as SyncActivity.kt. */
const historyOf = (u) => values(u.history).filter((h) => h.t && !h.r && Date.now() - h.p < KEEP_MS).sort((x, y) => (y.p - x.p) || cmp(x.t.id, y.t.id));
/** Most played songs: counts of all devices added up. */
const tasteOf = (u) => values(u.taste).filter((x) => x.t).map((x) => ({ t: x.t, n: values(x.c).reduce((a, b) => a + (b || 0), 0), l: x.l || 0 }))
  .filter((x) => x.n > 0).sort((a, b) => (b.n - a.n) || (b.l - a.l));

function lastActive(u) {
  let m = (u.profile && u.profile.at) || 0;
  for (const d of devicesOf(u)) m = Math.max(m, d.lastSeen || 0);
  if (u.stamp && u.stamp.at) m = Math.max(m, u.stamp.at);
  return m;
}

function summarize(uid, u) {
  const playlists = playlistsOf(u);
  return {
    uid,
    email: (u.profile && u.profile.email) || "",
    name: (u.profile && u.profile.name) || "",
    // Your own photo from Nocturne (a small JPEG in the database), else your Google photo.
    photo: (u.photo && typeof u.photo.d === "string" && /^[A-Za-z0-9+/=]+$/.test(u.photo.d))
      ? `data:image/jpeg;base64,${u.photo.d}`
      : (u.profile && (u.profile.googlePhoto || u.profile.photo)),
    devices: devicesOf(u),
    playlists,
    liked: likedOf(u),
    history: historyOf(u),
    taste: tasteOf(u),
    songs: playlists.reduce((n, p) => n + p.songs.length, 0),
    last: lastActive(u),
  };
}

// ---- Formatting -------------------------------------------------------------------------------

function ago(ms) {
  if (!ms) return "—";
  const s = Math.max(0, (Date.now() - ms) / 1000);
  if (s < 60) return "baru saja";
  if (s < 3600) return `${Math.floor(s / 60)} menit lalu`;
  if (s < 86400) return `${Math.floor(s / 3600)} jam lalu`;
  if (s < 30 * 86400) return `${Math.floor(s / 86400)} hari lalu`;
  return new Date(ms).toLocaleDateString("id-ID", { day: "numeric", month: "short", year: "numeric" });
}
const fullDate = (ms) => (ms ? new Date(ms).toLocaleString("id-ID", { dateStyle: "medium", timeStyle: "short" }) : "");
const duration = (ms) => { if (!ms) return ""; const s = Math.round(ms / 1000); return `${Math.floor(s / 60)}:${String(s % 60).padStart(2, "0")}`; };
const size = (b) => (b < 1024 ? `${b} B` : b < 1024 * 1024 ? `${(b / 1024).toFixed(1)} KB` : `${(b / 1024 / 1024).toFixed(2)} MB`);
const num = (n) => n.toLocaleString("id-ID");

function versionCmp(a, b) {
  const pa = String(a).split(".").map((x) => parseInt(x, 10) || 0), pb = String(b).split(".").map((x) => parseInt(x, 10) || 0);
  for (let i = 0; i < Math.max(pa.length, pb.length); i++) { const d = (pa[i] || 0) - (pb[i] || 0); if (d) return d; }
  return 0;
}

function avatar(u) {
  const initial = (u.name || u.email || "?").trim().charAt(0).toUpperCase();
  return el("div", { class: "avatar" }, u.photo ? el("img", { src: u.photo, alt: "", referrerpolicy: "no-referrer", loading: "lazy" }) : initial);
}

const STALE_MS = 30 * 86400 * 1000;
const stale = (d) => !d.lastSeen || Date.now() - d.lastSeen > STALE_MS;

function deviceChip(d, latest) {
  const platform = (d.platform || "?").toLowerCase();
  const old = latest[d.platform] && versionCmp(d.version, latest[d.platform]) < 0;
  return el("span", { class: `chip ${platform}${old ? " old" : ""}${stale(d) ? " stale" : ""}`, title: `${d.name || ""} · terakhir aktif ${fullDate(d.lastSeen)}${stale(d) ? " (tidak aktif 30 hari)" : ""}` },
    `${d.platform || "?"} `, el("b", {}, d.version || "?"));
}

// ---- Rendering --------------------------------------------------------------------------------

let data = {};
let selected = null;
let query = "";
let stopListening = null;

function render() {
  const all = Object.entries(data).map(([uid, u]) => summarize(uid, u || {})).sort((a, b) => b.last - a.last);
  // Devices not seen for 30 days (e.g. before a reinstall) don't count as in use.
  const devices = all.flatMap((u) => u.devices).filter((d) => !stale(d));
  const weekAgo = Date.now() - 7 * 86400 * 1000;
  const latest = {};
  for (const d of devices) if (!latest[d.platform] || versionCmp(d.version, latest[d.platform]) > 0) latest[d.platform] = d.version;

  // Totals.
  const stat = (label, value, sub) => el("div", { class: "stat" }, el("div", { class: "label" }, label), el("div", { class: "value" }, value), sub ? el("div", { class: "sub" }, sub) : null);
  $("stats").replaceChildren(
    stat("Pengguna", num(all.length), `${num(all.filter((u) => u.last > weekAgo).length)} aktif 7 hari terakhir`),
    stat("Perangkat", num(devices.length), `${num(devices.filter((d) => d.platform === "Android").length)} HP · ${num(devices.filter((d) => d.platform === "Windows").length)} Windows`),
    stat("Playlist", num(all.reduce((n, u) => n + u.playlists.length, 0))),
    stat("Lagu di playlist", num(all.reduce((n, u) => n + u.songs, 0))),
    stat("Lagu disukai", num(all.reduce((n, u) => n + u.liked.length, 0))),
    stat("Diputar 2 hari terakhir", num(all.reduce((n, u) => n + u.history.length, 0)), `${num(all.reduce((n, u) => n + u.history.filter((h) => Date.now() - h.p < 86400000).length, 0))} dalam 24 jam`),
    stat("Data tersimpan", size(new Blob([JSON.stringify(data)]).size), "dari 1 GB gratis"),
  );

  // App versions in use.
  const counts = new Map();
  for (const d of devices) { const k = `${d.platform || "?"}|${d.version || "?"}`; counts.set(k, (counts.get(k) || 0) + 1); }
  const chips = [...counts.entries()].sort((a, b) => cmp(a[0].split("|")[0], b[0].split("|")[0]) || versionCmp(b[0].split("|")[1], a[0].split("|")[1]))
    .map(([k, n]) => { const [platform, version] = k.split("|"); return el("span", { class: `chip ${platform.toLowerCase()}${latest[platform] && versionCmp(version, latest[platform]) < 0 ? " old" : ""}` }, `${platform} `, el("b", {}, version), ` · ${n} perangkat`); });
  $("versions").replaceChildren(...(chips.length ? chips : [el("span", { class: "muted" }, "Belum ada perangkat.")]));

  // Users.
  const q = query.trim().toLowerCase();
  const shown = all.filter((u) => !q || u.email.toLowerCase().includes(q) || u.name.toLowerCase().includes(q));
  $("users").replaceChildren(...shown.map((u) => el("tr", { class: u.uid === selected ? "selected" : null, onclick: () => { selected = selected === u.uid ? null : u.uid; render(); if (selected) $("detail").scrollIntoView({ behavior: "smooth", block: "start" }); } },
    el("td", {}, el("div", { class: "person" }, avatar(u), el("div", {}, el("div", { class: "name" }, u.name || u.email || u.uid), u.name ? el("div", { class: "email" }, u.email) : null))),
    el("td", {}, el("div", { class: "chips" }, u.devices.map((d) => deviceChip(d, latest)))),
    el("td", { class: "num" }, num(u.playlists.length)),
    el("td", { class: "num" }, num(u.liked.length)),
    el("td", { title: fullDate(u.last) }, ago(u.last)),
  )));
  $("noUsers").hidden = all.length > 0;

  renderDetail(all.find((u) => u.uid === selected), latest);
  $("updated").textContent = `Diperbarui ${new Date().toLocaleTimeString("id-ID")}`;
}

function songList(songs, right = (s) => duration(s.durationMs)) {
  return el("ol", { class: "songs" }, songs.map((s, i) => el("li", {},
    el("span", { class: "n" }, i + 1),
    s.artworkUrl ? el("img", { src: s.artworkUrl, alt: "", referrerpolicy: "no-referrer", loading: "lazy" }) : el("span", { class: "noart" }),
    el("div", { class: "t" }, el("div", {}, s.title || s.id), el("div", { class: "a" }, values(s.artists).join(", "), s.album ? ` · ${s.album}` : "")),
    el("span", { class: "d" }, right(s, i)),
  )));
}

function clock(ms) {
  const d = new Date(ms), today = new Date();
  const time = d.toLocaleTimeString("id-ID", { hour: "2-digit", minute: "2-digit" });
  if (d.toDateString() === today.toDateString()) return time;
  const y = new Date(today); y.setDate(today.getDate() - 1);
  return (d.toDateString() === y.toDateString() ? "kemarin " : d.toLocaleDateString("id-ID", { day: "numeric", month: "short" }) + " ") + time;
}

function renderDetail(u, latest) {
  const box = $("detail");
  if (!u) { box.hidden = true; box.replaceChildren(); return; }
  // Keep open playlists open when the data refreshes.
  const open = new Set([...box.querySelectorAll("details[open]")].map((d) => d.dataset.id));
  const scrolls = [...box.querySelectorAll(".scroll")].map((e) => e.scrollTop);
  const same = box.dataset.uid === u.uid;
  box.dataset.uid = u.uid;
  box.hidden = false;
  box.replaceChildren(
    el("div", { class: "detail-head" }, avatar(u), el("div", {},
      el("h2", {}, u.name || u.email || u.uid),
      el("div", { class: "muted" }, [u.name ? u.email : null, `terakhir aktif ${ago(u.last)}`].filter(Boolean).join(" · ")))),
    el("div", { class: "card panel" }, el("h3", {}, `Perangkat (${u.devices.length})`),
      u.devices.length ? el("table", {}, el("thead", {}, el("tr", {}, el("th", {}, "Nama"), el("th", {}, "Platform"), el("th", {}, "Versi"), el("th", {}, "Terakhir aktif"))),
        el("tbody", {}, u.devices.map((d) => el("tr", {}, el("td", {}, d.name || "—"), el("td", {}, d.platform || "—"), el("td", {}, deviceChip(d, latest)), el("td", { title: fullDate(d.lastSeen) }, ago(d.lastSeen))))))
        : el("p", { class: "muted" }, "Belum ada perangkat yang tercatat.")),
    el("div", { class: "grid2 mt" },
      el("div", { class: "card panel" }, el("h3", {}, `Playlist (${u.playlists.length})`),
        el("div", { class: "scroll" }, u.playlists.length ? u.playlists.map((p) => el("details", { class: "playlist", "data-id": p.id, open: open.has(p.id) },
          el("summary", {}, p.art ? el("img", { class: "pl-art", src: p.art, alt: "", referrerpolicy: "no-referrer", loading: "lazy" }) : el("span", { class: "pl-art" }),
            el("div", { class: "pl-meta" }, el("div", { class: "title" }, p.name),
              el("div", { class: "sub" }, [`${p.songs.length} lagu`, p.source === "Wave" ? "dibuat di Nocturne" : `impor ${p.source}`, p.owner].filter(Boolean).join(" · ")))),
          songList(p.songs))) : el("p", { class: "muted" }, "Belum ada playlist."))),
      el("div", { class: "card panel" }, el("h3", {}, `Lagu disukai (${u.liked.length})`),
        el("div", { class: "scroll" }, u.liked.length ? songList(u.liked) : el("p", { class: "muted" }, "Belum ada lagu yang disukai."))),
    ),
    el("div", { class: "grid2 mt" },
      el("div", { class: "card panel" }, el("h3", {}, `Riwayat putar 2 hari (${u.history.length})`),
        el("div", { class: "scroll" }, u.history.length
          ? songList(u.history.map((h) => h.t), (s, i) => clock(u.history[i].p))
          : el("p", { class: "muted" }, "Belum ada lagu yang diputar dalam 2 hari terakhir."))),
      el("div", { class: "card panel" }, el("h3", {}, "Paling sering diputar"),
        el("div", { class: "scroll" }, u.taste.length
          ? songList(u.taste.slice(0, 50).map((x) => x.t), (s, i) => `${num(u.taste[i].n)}×`)
          : el("p", { class: "muted" }, "Belum ada data."))),
    ),
  );
  // Refreshed data keeps where you scrolled to.
  if (same) box.querySelectorAll(".scroll").forEach((e, i) => { e.scrollTop = scrolls[i] || 0; });
}

// ---- Sign-in and live data --------------------------------------------------------------------

$("search").addEventListener("input", (e) => { query = e.target.value; render(); });
$("signIn").addEventListener("click", async () => {
  $("loginError").hidden = true;
  try {
    await signInWithPopup(auth, new GoogleAuthProvider());
  } catch (e) {
    if (e.code === "auth/popup-closed-by-user" || e.code === "auth/cancelled-popup-request") return;
    $("loginError").textContent = e.code === "auth/popup-blocked" ? "Pop-up diblokir browser. Izinkan pop-up untuk situs ini, lalu coba lagi." : `Gagal masuk: ${e.code || e.message}`;
    $("loginError").hidden = false;
  }
});
for (const id of ["signOut", "deniedOut"]) $(id).addEventListener("click", () => signOut(auth));

onAuthStateChanged(auth, (user) => {
  if (stopListening) { stopListening(); stopListening = null; }
  data = {}; selected = null;
  $("who").hidden = !user;
  if (!user) { show("login"); return; }
  $("whoEmail").textContent = user.email || "";
  show("loading");
  stopListening = onValue(ref(db, "users"), (snap) => {
    data = snap.val() || {};
    render();
    show("dash");
  }, (err) => {
    // The rules only let the admin read everything.
    $("deniedEmail").textContent = user.email || "";
    show("denied");
    console.warn(err);
  });
});

// ---- As an installed app ------------------------------------------------------------------------

// Keeps the dashboard on the device (opens fast, and opens offline): see sw.js.
if ("serviceWorker" in navigator) {
  navigator.serviceWorker.register("sw.js").catch((e) => console.warn("service worker:", e));
}

// "Pasang aplikasi": Chrome/Edge offer installing the dashboard as its own app window.
let installPrompt = null;
const standalone = () => window.matchMedia("(display-mode: standalone)").matches || navigator.standalone === true;
window.addEventListener("beforeinstallprompt", (e) => {
  e.preventDefault();
  installPrompt = e;
  $("install").hidden = standalone();
});
$("install").addEventListener("click", async () => {
  if (!installPrompt) return;
  const prompt = installPrompt;
  installPrompt = null;
  $("install").hidden = true;
  await prompt.prompt();
});
window.addEventListener("appinstalled", () => { installPrompt = null; $("install").hidden = true; });

// No connection: say so instead of loading forever.
function showOnline() { $("offline").hidden = navigator.onLine; }
window.addEventListener("online", showOnline);
window.addEventListener("offline", showOnline);
showOnline();

// "2 menit lalu" stays current.
setInterval(() => { if (!$("dash").hidden) render(); }, 60_000);
