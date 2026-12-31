// KSTAR status – повідомляє сторінці порталу адресу файлів розширення (dash.html, disclaimer.js).
// Працює в ізольованому світі розширення, бо лише там доступний chrome.runtime; core.js читає адресу з атрибута.
document.documentElement.setAttribute('data-kstar-ext', chrome.runtime.getURL(''));
