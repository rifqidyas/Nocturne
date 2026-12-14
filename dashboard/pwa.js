// The dashboard as an installed app: keeps it on the device (sw.js), offers "Pasang aplikasi" and
// says when there's no connection. A plain script of its own, loaded before app.js, so updates
// still arrive even if app.js can't start.
(() => {
  const $ = (id) => document.getElementById(id);

  if ("serviceWorker" in navigator) {
    // A newer version took over (e.g. after a dashboard update): load the page again with it, once.
    const hadController = !!navigator.serviceWorker.controller;
    let reloaded = false;
    navigator.serviceWorker.addEventListener("controllerchange", () => {
      if (!hadController || reloaded) return;
      reloaded = true;
      location.reload();
    });
    navigator.serviceWorker.register("sw.js").then((reg) => reg.update()).catch((e) => console.warn("service worker:", e));
  }

  // "Pasang aplikasi": Chrome/Edge offer installing the dashboard as its own app window.
  let installPrompt = null;
  const standalone = () => window.matchMedia("(display-mode: standalone)").matches || navigator.standalone === true;
  window.addEventListener("beforeinstallprompt", (e) => {
    e.preventDefault();
    installPrompt = e;
    $("install").hidden = standalone();
  });
  window.addEventListener("appinstalled", () => { installPrompt = null; $("install").hidden = true; });
  document.addEventListener("DOMContentLoaded", () => {
    $("install").addEventListener("click", async () => {
      if (!installPrompt) return;
      const prompt = installPrompt;
      installPrompt = null;
      $("install").hidden = true;
      await prompt.prompt();
    });
    // No connection: say so instead of loading forever.
    const showOnline = () => { $("offline").hidden = navigator.onLine; };
    window.addEventListener("online", showOnline);
    window.addEventListener("offline", showOnline);
    showOnline();
    // Still "Memuat…" after a while (e.g. a blocked download): offer to load again instead of a spinner forever.
    setTimeout(() => {
      const box = $("loading");
      if (box.hidden || !navigator.onLine || box.querySelector("button")) return;
      box.querySelector("p").textContent = "Dashboard belum termuat. Coba muat ulang.";
      const again = document.createElement("button");
      again.className = "ghost";
      again.textContent = "Muat ulang";
      again.addEventListener("click", () => location.reload());
      box.append(again);
    }, 20_000);
  });
})();
