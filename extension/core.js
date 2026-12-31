// KSTAR status – логіка розширення. Розширення від версії 1.4.0 несе цей файл, dash.html і disclaimer.js у собі.
// Версії до 1.4.0 завантажують цей файл з GitHub Pages, і для них dash.html та disclaimer.js теж ідуть з Pages.
// 1. Вікно, відкрите з #kstar-status (ярлик на робочому столі), після входу саме стає сторінкою статусів.
// 2. На сторінках порталу кнопка «⚡ Статус» відкриває статуси в окремому вікні або перемикає на нього.
(function () {
  if (window.__kstarStatusCore) return;
  window.__kstarStatusCore = true;

  var PAGES = 'https://vlgook.github.io/kstar-status/';
  // звідки брати dash.html і disclaimer.js: з розширення (адресу пише bridge.js) або, для версій до 1.4.0, з Pages
  var base = null;
  function root() {
    if (!base) {
      var ext = null;
      try { ext = document.documentElement.getAttribute('data-kstar-ext'); } catch (e) {}
      if (ext) base = ext;
      else if (!window.__kstarPackaged) base = PAGES;
    }
    return base;
  }
  // у dash.html попередження і Chart.js підключені з GitHub Pages – у розширенні беремо їх з розширення.
  // Позначка data-kstar-pkg каже сторінці, що код прийшов з розширення, а не з Pages (тоді плашки «оновіть» немає).
  function local(h) {
    var r = root();
    if (r === PAGES) return h;
    return h.split(PAGES + 'disclaimer.js').join(r + 'disclaimer.js').split(PAGES + 'chart.umd.js').join(r + 'chart.umd.js')
      .replace('<html', '<html data-kstar-pkg="1"');
  }
  var WIN = 'kstar-status';
  var opened = false;
  var origOpen = window.open;

  // ---- вікно-застосунок (ярлик Chrome --app): сторінки порталу відкриваються в цьому ж вікні ----
  // Портал відкриває станцію в новій вкладці, а з вікна-застосунку Chrome переносить її у звичайне вікно браузера.
  // ознаки вікна-застосунку: позначка з ярлика, відсутній адресний рядок або display-mode, відмінний від browser
  var appMode = false;
  try {
    appMode = !!window.__kstarForceApp || sessionStorage.getItem('kstarApp') === '1' ||
      (window.locationbar && window.locationbar.visible === false) ||
      (window.toolbar && window.toolbar.visible === false) ||
      (window.matchMedia && !window.matchMedia('(display-mode: browser)').matches);
  } catch (e) {}
  if (appMode) { try { sessionStorage.setItem('kstarApp', '1'); } catch (e) {} }
  // ім'я вікна порталу: за ним сторінка статусів кнопкою «↩ Портал» перемикається назад
  try { if (window.name !== WIN) window.name = 'kstar-portal'; } catch (e) {}
  function samePortal(u) {
    try { var x = new URL(u, location.href); return x.origin === location.origin ? x.href : null; } catch (e) { return null; }
  }
  if (appMode) {
    document.addEventListener('click', function (e) {
      if (e.defaultPrevented || e.button > 1) return;
      var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
      if (!a || (a.target !== '_blank' && e.button !== 1 && !e.ctrlKey && !e.metaKey && !e.shiftKey)) return;
      var href = samePortal(a.getAttribute('href'));
      if (!href) return;
      e.preventDefault(); e.stopPropagation();
      location.assign(href);
    }, true);
    window.open = function (u, name, features) {
      var href = u ? samePortal(u) : null;
      if (href && name !== WIN && !features) { location.assign(href); return window; }
      return origOpen.apply(window, arguments);
    };
  }

  function token() {
    try { return JSON.parse(localStorage.getItem('kstar-account-storage')).state.accessToken || null; } catch (e) { return null; }
  }
  function lang() {
    try { var v = localStorage.getItem('kstarLang'); if (v === 'uk' || v === 'en') return v; } catch (e) {}
    return /^uk/i.test(navigator.language || '') ? 'uk' : 'en';
  }
  var T = function (uk, en) { return lang() === 'uk' ? uk : en; };
  function isDash(doc) { try { return !!doc.getElementById('rf') && !!doc.getElementById('stTxt'); } catch (e) { return false; } }
  function load() {
    var r = root();
    if (!r) return Promise.reject(new Error(T('не знайдено файлів розширення, перезавантажте сторінку', 'extension files not found, reload the page')));
    return fetch(r + 'dash.html?v=' + Date.now(), {cache: 'no-store'})
      .then(function (x) { if (!x.ok) throw new Error('HTTP ' + x.status); return x.text(); })
      .then(local);
  }
  function fail(e) { alert(T('Не вдалося завантажити сторінку статусів: ', 'Could not load the status page: ') + e.message); }

  // це вікно стає сторінкою статусів (запуск з ярлика)
  function becomeStatus() {
    if (opened) return;
    opened = true;
    try { sessionStorage.removeItem('kstarAuto'); } catch (e) {}
    try { window.name = WIN; } catch (e) {}
    load().then(function (h) {
      // зупиняємо таймери самого порталу, щоб він не втручався в нову сторінку в цьому вікні
      var last = setTimeout(function () {}, 0);
      for (var i = 0; i <= last; i++) { clearTimeout(i); clearInterval(i); }
      if (history.replaceState) history.replaceState(null, '', '/');
      document.open(); document.write(h); document.close();
    }).catch(function (e) { opened = false; fail(e); });
  }

  // окреме вікно статусів (кнопка на порталі)
  // чи вже є відкрита сторінка статусів (у будь-якому вікні цього браузера)
  function statusAlive(ms) {
    return new Promise(function (res) {
      try {
        var bc = new BroadcastChannel('kstar-status');
        var to = setTimeout(function () { bc.close(); res(false); }, ms || 500);
        bc.onmessage = function (e) { if (e.data === 'pong') { clearTimeout(to); bc.close(); res(true); } };
        bc.postMessage('ping');
      } catch (e) { res(false); }
    });
  }

  function blockedBanner() {
    if (document.getElementById('kstar-status-note')) return;
    var d = document.createElement('div');
    d.id = 'kstar-status-note';
    d.style.cssText = 'position:fixed;left:50%;top:14px;transform:translateX(-50%);z-index:2147483647;max-width:620px;padding:12px 40px 12px 16px;' +
      'border-radius:12px;background:#fbf0db;color:#7a4b00;font:14px/1.4 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;box-shadow:0 4px 14px rgba(0,0,0,.2)';
    d.innerHTML = T('Chrome не дав відкрити вікно статусів автоматично. Дозвольте спливаючі вікна для <b>sync.ksdatacloud.com</b> ' +
      '(Налаштування Chrome → Конфіденційність і безпека → Налаштування сайтів → Спливаючі вікна та переспрямування → Дозволено) ' +
      'або натисніть <b>⚡ Статус</b> унизу праворуч.',
      'Chrome blocked the status window from opening automatically. Allow pop-ups for <b>sync.ksdatacloud.com</b> ' +
      '(Chrome Settings → Privacy and security → Site settings → Pop-ups and redirects → Allowed) or press <b>⚡ Status</b> in the bottom-right corner.') +
      '<button style="position:absolute;right:8px;top:6px;border:0;background:none;font-size:20px;cursor:pointer;color:inherit">×</button>';
    d.querySelector('button').onclick = function () { d.remove(); };
    document.body.appendChild(d);
  }

  function openStatusWindow(auto) {
    // у вікні-застосунку – окреме вікно; у звичайному браузері – нова вкладка (повторне натискання перемикає на неї)
    var w = appMode ? origOpen.call(window, '', WIN, 'popup,width=1180,height=900') : origOpen.call(window, '', WIN);
    if (!w) {
      if (auto) blockedBanner();
      else alert(T('Браузер заблокував нове вікно. Дозвольте спливаючі вікна для sync.ksdatacloud.com.', 'The browser blocked the new window. Allow pop-ups for sync.ksdatacloud.com.'));
      return;
    }
    var note = document.getElementById('kstar-status-note'); if (note) note.remove();
    if (isDash(w.document)) { w.focus(); return; }
    try { w.document.title = 'KSTAR…'; w.document.body.innerHTML = '<p style="font:15px system-ui;padding:24px;color:#888">KSTAR…</p>'; } catch (e) {}
    load().then(function (h) { w.document.open(); w.document.write(h); w.document.close(); w.focus(); })
      .catch(function (e) { try { w.close(); } catch (x) {} fail(e); });
  }

  // до входу показуємо попередження (що застосунок робить і чого не робить); після входу його покаже сторінка статусів
  var discLoaded = false;
  function disclaimer() {
    var r = root();
    if (discLoaded || !r) return; discLoaded = true;
    var s = document.createElement('script');
    s.src = r + 'disclaimer.js?v=' + Math.floor(Date.now() / 600000);
    (document.head || document.documentElement).appendChild(s);
  }

  function addButton() {
    if (!document.body || document.getElementById('kstar-status-btn')) return;
    var b = document.createElement('button');
    b.id = 'kstar-status-btn';
    b.type = 'button';
    b.textContent = T('⚡ Статус', '⚡ Status');
    b.title = T('Відкрити сторінку статусів KSTAR в окремому вікні', 'Open the KSTAR status page in a separate window');
    b.style.cssText = 'position:fixed;right:18px;bottom:18px;z-index:2147483647;padding:10px 16px;border:0;border-radius:999px;' +
      'background:#2459d6;color:#fff;font:600 14px/1 system-ui,-apple-system,"Segoe UI",Roboto,sans-serif;' +
      'box-shadow:0 4px 14px rgba(0,0,0,.25);cursor:pointer';
    b.addEventListener('click', function () { openStatusWindow(false); });
    document.body.appendChild(b);
  }

  var auto = false;
  try { auto = sessionStorage.getItem('kstarAuto') === '1'; } catch (e) {}

  var timer = setInterval(function () {
    if (opened || isDash(document)) { clearInterval(timer); return; }
    if (!document.body) return;
    var tok = token(), onLogin = /\/login/i.test(location.pathname);
    if (!tok || onLogin) disclaimer();
    // вікно з ярлика: досить, що токен з'явився (вхід могли виконати в сусідньому вікні порталу)
    if (auto) { if (tok) { clearInterval(timer); setTimeout(becomeStatus, 600); } return; }
    if (tok && !onLogin) {
      addButton();
      // вікно-застосунок з ярлика: один раз за сеанс вікна саме відкриваємо вікно статусів поруч
      var done = false; try { done = sessionStorage.getItem('kstarPopupDone') === '1'; } catch (e) {}
      if (appMode && !done) {
        try { sessionStorage.setItem('kstarPopupDone', '1'); } catch (e) {}
        statusAlive(500).then(function (alive) { if (!alive) openStatusWindow(true); });
      }
    }
    else { var old = document.getElementById('kstar-status-btn'); if (old) old.remove(); }
  }, 700);
})();
