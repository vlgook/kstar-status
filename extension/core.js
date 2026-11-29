// KSTAR status – логіка розширення (завантажується з GitHub Pages, тож оновлюється без перевстановлення)
// 1. Вікно, відкрите з #kstar-status (ярлик на робочому столі), після входу саме стає сторінкою статусів.
// 2. На сторінках порталу кнопка «⚡ Статус» відкриває статуси в окремому вікні або перемикає на нього.
(function () {
  if (window.__kstarStatusCore) return;
  window.__kstarStatusCore = true;

  var SRC = 'https://vlgook.github.io/kstar-status/dash.html';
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
    return fetch(SRC + '?v=' + Date.now(), {cache: 'no-store'})
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.text(); });
  }
  function fail(e) { alert(T('Не вдалося завантажити сторінку статусів з GitHub: ', 'Could not load the status page from GitHub: ') + e.message); }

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
  function openStatusWindow() {
    var w = origOpen.call(window, '', WIN, 'popup,width=1180,height=900');
    if (!w) { alert(T('Браузер заблокував нове вікно. Дозвольте спливаючі вікна для sync.ksdatacloud.com.', 'The browser blocked the new window. Allow pop-ups for sync.ksdatacloud.com.')); return; }
    if (isDash(w.document)) { w.focus(); return; }
    try { w.document.title = 'KSTAR…'; w.document.body.innerHTML = '<p style="font:15px system-ui;padding:24px;color:#888">KSTAR…</p>'; } catch (e) {}
    load().then(function (h) { w.document.open(); w.document.write(h); w.document.close(); w.focus(); })
      .catch(function (e) { try { w.close(); } catch (x) {} fail(e); });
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
    b.addEventListener('click', openStatusWindow);
    document.body.appendChild(b);
  }

  var auto = false;
  try { auto = sessionStorage.getItem('kstarAuto') === '1'; } catch (e) {}

  var timer = setInterval(function () {
    if (opened || isDash(document)) { clearInterval(timer); return; }
    if (!document.body) return;
    var tok = token(), onLogin = /\/login/i.test(location.pathname);
    // вікно з ярлика: досить, що токен з'явився (вхід могли виконати в сусідньому вікні порталу)
    if (auto) { if (tok) { clearInterval(timer); setTimeout(becomeStatus, 600); } return; }
    if (tok && !onLogin) addButton();
    else { var old = document.getElementById('kstar-status-btn'); if (old) old.remove(); }
  }, 700);
})();
