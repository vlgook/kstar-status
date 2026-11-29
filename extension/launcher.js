// KSTAR status launcher
// Runs on KSTAR Sync portal pages (in the page's own context, like the bookmarklet).
// 1. If the portal was opened with #kstar-status (desktop shortcut), waits for login and opens the status page.
// 2. Adds a "⚡ Status" button to every portal page.
// No permissions, no data leaves the browser except requests to the portal itself and loading dash.html from GitHub Pages.
(function () {
  if (window.__kstarStatusLauncher) return;
  window.__kstarStatusLauncher = true;

  var SRC = 'https://vlgook.github.io/kstar-status/dash.html';
  var opened = false;

  function token() {
    try { return JSON.parse(localStorage.getItem('kstar-account-storage')).state.accessToken || null; } catch (e) { return null; }
  }
  function loggedIn() { return !!token() && !/\/login/i.test(location.pathname); }
  function lang() {
    try { var v = localStorage.getItem('kstarLang'); if (v === 'uk' || v === 'en') return v; } catch (e) {}
    return /^uk/i.test(navigator.language || '') ? 'uk' : 'en';
  }
  function dashPresent() { return !!document.getElementById('rf') && !!document.getElementById('stTxt'); }

  function openStatus() {
    if (opened) return;
    opened = true;
    try { sessionStorage.removeItem('kstarAuto'); } catch (e) {}
    var b = document.getElementById('kstar-status-btn');
    if (b) b.textContent = '⚡ …';
    fetch(SRC + '?v=' + Date.now(), {cache: 'no-store'})
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.text(); })
      .then(function (h) {
        // зупиняємо таймери самого порталу, щоб він не втручався в нову сторінку в цьому ж вікні
        var last = setTimeout(function () {}, 0);
        for (var i = 0; i <= last; i++) { clearTimeout(i); clearInterval(i); }
        if (history.replaceState) history.replaceState(null, '', location.pathname);
        document.open(); document.write(h); document.close();
      })
      .catch(function (e) {
        opened = false;
        if (b) b.textContent = lang() === 'uk' ? '⚡ Статус' : '⚡ Status';
        alert((lang() === 'uk' ? 'Не вдалося завантажити сторінку статусів з GitHub: ' : 'Could not load the status page from GitHub: ') + e.message);
      });
  }

  function addButton() {
    if (opened || dashPresent() || !document.body || document.getElementById('kstar-status-btn')) return;
    var b = document.createElement('button');
    b.id = 'kstar-status-btn';
    b.type = 'button';
    b.textContent = lang() === 'uk' ? '⚡ Статус' : '⚡ Status';
    b.title = lang() === 'uk' ? 'Відкрити сторінку статусів KSTAR' : 'Open the KSTAR status page';
    b.style.cssText = 'position:fixed;right:18px;bottom:18px;z-index:2147483647;padding:10px 16px;border:0;border-radius:999px;' +
      'background:#2459d6;color:#fff;font:600 14px/1 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;' +
      'box-shadow:0 4px 14px rgba(0,0,0,.25);cursor:pointer';
    b.addEventListener('click', openStatus);
    document.body.appendChild(b);
  }

  // запуск з ярлика: прапорець переживає перенаправлення на сторінку входу
  try { if (/kstar-status/i.test(location.hash)) sessionStorage.setItem('kstarAuto', '1'); } catch (e) {}
  var auto = false;
  try { auto = sessionStorage.getItem('kstarAuto') === '1'; } catch (e) {}

  var timer = setInterval(function () {
    if (opened || dashPresent()) { clearInterval(timer); return; }
    if (!document.body) return;
    if (!loggedIn()) {
      var old = document.getElementById('kstar-status-btn');
      if (old) old.remove();
      return;
    }
    if (auto) { clearInterval(timer); setTimeout(openStatus, 600); return; }
    addButton();
  }, 700);
})();
