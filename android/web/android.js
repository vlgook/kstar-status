// KSTAR status для Android – логіка, яку застосунок підвантажує на сторінки порталу (з GitHub Pages,
// тож оновлюється без перевстановлення APK). Одне вікно: після входу показуємо статуси,
// кнопка «↩ Портал» перемикає на портал, кнопка «⚡ Статус» на порталі – назад.
(function () {
  if (window.__kstarAndroidCore) return;
  window.__kstarAndroidCore = true;

  var SRC = 'https://vlgook.github.io/kstar-status/dash.html';
  var opened = false;
  var A = window.KstarAndroid || null;

  function token() {
    try { return JSON.parse(localStorage.getItem('kstar-account-storage')).state.accessToken || null; } catch (e) { return null; }
  }
  function lang() {
    try { var v = localStorage.getItem('kstarLang'); if (v === 'uk' || v === 'en') return v; } catch (e) {}
    return /^uk/i.test(navigator.language || '') ? 'uk' : 'en';
  }
  var T = function (uk, en) { return lang() === 'uk' ? uk : en; };
  function mode() { try { return sessionStorage.getItem('kstarMode') || 'status'; } catch (e) { return 'status'; } }
  function setMode(m) { try { sessionStorage.setItem('kstarMode', m); } catch (e) {} }
  function isDash() { return !!document.getElementById('rf') && !!document.getElementById('stTxt'); }

  // портал відкриває станції в нових вкладках – у застосунку лишаємось у тому ж вікні
  function samePortal(u) {
    try { var x = new URL(u, location.href); return /(^|\.)ksdatacloud\.com$/i.test(x.hostname) ? x.href : null; } catch (e) { return null; }
  }
  document.addEventListener('click', function (e) {
    var a = e.target && e.target.closest ? e.target.closest('a[href]') : null;
    if (!a || a.target !== '_blank') return;
    var href = samePortal(a.getAttribute('href'));
    if (!href) return;
    e.preventDefault(); e.stopPropagation();
    location.assign(href);
  }, true);
  var origOpen = window.open;
  window.open = function (u) {
    var href = u ? samePortal(u) : null;
    if (href) { location.assign(href); return window; }
    return origOpen.apply(window, arguments);
  };

  // токен і мову передаємо застосунку – з ними віджет сам оновлює дані
  var lastAuth = null;
  function syncAuth() {
    if (!A) return;
    var k = (token() || '') + '|' + lang();
    if (k === lastAuth) return;
    lastAuth = k;
    try { A.postMessage(JSON.stringify({t: 'auth', token: token() || '', lang: lang()})); } catch (e) {}
  }

  function becomeStatus() {
    if (opened) return;
    opened = true;
    setMode('status');
    var m = location.pathname.match(/station\/(\d+)/);
    window.__kstarStationHint = m ? location.pathname : null;
    var b = document.getElementById('kstar-status-btn'); if (b) b.textContent = '…';
    fetch(SRC + '?v=' + Date.now(), {cache: 'no-store'})
      .then(function (r) { if (!r.ok) throw new Error('HTTP ' + r.status); return r.text(); })
      .then(function (h) {
        // позначка для сторінки: її відкрив застосунок, плашка «оновіть розширення» тут не потрібна
        h = h.replace('<html', '<html data-kstar-pkg="1"');
        var last = setTimeout(function () {}, 0);
        for (var i = 0; i <= last; i++) { clearTimeout(i); clearInterval(i); }
        if (history.replaceState) history.replaceState(null, '', '/');
        document.open(); document.write(h); document.close();
      })
      .catch(function (e) {
        opened = false; setMode('portal');
        alert(T('Не вдалося завантажити сторінку статусів з GitHub: ', 'Could not load the status page from GitHub: ') + e.message);
        addButton();
      });
  }

  // до входу показуємо попередження (що застосунок робить і чого не робить); після входу його покаже сторінка статусів
  var discLoaded = false;
  function disclaimer() {
    if (discLoaded) return; discLoaded = true;
    var s = document.createElement('script');
    s.src = 'https://vlgook.github.io/kstar-status/disclaimer.js?v=' + Math.floor(Date.now() / 600000);
    (document.head || document.documentElement).appendChild(s);
  }

  function addButton() {
    if (!document.body || document.getElementById('kstar-status-btn')) return;
    var b = document.createElement('button');
    b.id = 'kstar-status-btn';
    b.type = 'button';
    b.textContent = T('⚡ Статус', '⚡ Status');
    b.style.cssText = 'position:fixed;right:16px;bottom:20px;z-index:2147483647;padding:12px 18px;border:0;border-radius:999px;' +
      'background:#2459d6;color:#fff;font:600 15px/1 system-ui,-apple-system,Roboto,sans-serif;box-shadow:0 4px 14px rgba(0,0,0,.25)';
    b.addEventListener('click', becomeStatus);
    document.body.appendChild(b);
  }

  var timer = setInterval(function () {
    if (opened || isDash()) { clearInterval(timer); syncAuth(); return; }
    if (!document.body) return;
    syncAuth();
    var tok = token(), onLogin = /\/login/i.test(location.pathname);
    if (!tok || onLogin) { disclaimer(); var old = document.getElementById('kstar-status-btn'); if (old) old.remove(); return; }
    if (mode() === 'status') { clearInterval(timer); becomeStatus(); return; }
    addButton();
  }, 500);
})();
