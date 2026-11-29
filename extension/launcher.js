// KSTAR status – завантажувач розширення.
// Запам'ятовує запуск з ярлика (#kstar-status) і підключає core.js з GitHub Pages,
// тож оновлення логіки приходять без перевстановлення розширення.
(function () {
  if (window.__kstarStatusLoader) return;
  window.__kstarStatusLoader = true;
  try {
    if (/kstar-status/i.test(location.hash)) sessionStorage.setItem('kstarAuto', '1');
    if (/kstar-(app|status)/i.test(location.hash)) sessionStorage.setItem('kstarApp', '1');
  } catch (e) {}
  var s = document.createElement('script');
  s.src = 'https://vlgook.github.io/kstar-status/extension/core.js?v=' + Math.floor(Date.now() / 600000);
  (document.head || document.documentElement).appendChild(s);
})();
