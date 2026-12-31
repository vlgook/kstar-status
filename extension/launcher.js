// KSTAR status – завантажувач розширення.
// Запам'ятовує запуск з ярлика (#kstar-status). Логіка (core.js), сторінка статусів (dash.html) і попередження
// (disclaimer.js) лежать у самому розширенні, з GitHub Pages нічого не завантажується: код, що бачить токен
// користувача, міняється лише разом із розширенням.
(function () {
  if (window.__kstarStatusLoader) return;
  window.__kstarStatusLoader = true;
  // core.js з розширення: без адреси файлів розширення (bridge.js) він не піде по них на GitHub Pages
  window.__kstarPackaged = true;
  try {
    if (/kstar-status/i.test(location.hash)) sessionStorage.setItem('kstarAuto', '1');
    if (/kstar-(app|status)/i.test(location.hash)) sessionStorage.setItem('kstarApp', '1');
  } catch (e) {}
})();
