"""Перевірка веб-файлів, які користувачі отримують з GitHub Pages.

Запуск із кореня репозиторію:
    pip install playwright && python -m playwright install chromium
    python tests/web_test.py          # або CHROME=/usr/bin/google-chrome python tests/web_test.py

Справжній портал не потрібен: сторінка порталу й відповіді API підставні (порожній список станцій),
а адреси GitHub Pages віддають файли з цієї копії репозиторію.
Код виходу 0 – усі перевірки пройшли, 1 – є провали.
"""
import base64, hashlib, json, os, re, subprocess, sys
from playwright.sync_api import sync_playwright, TimeoutError as PwTimeout

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
PAGES = 'https://vlgook.github.io/kstar-status/'
PORTAL = 'https://sync.ksdatacloud.com/'
JS = ['bookmarklet.js', 'disclaimer.js', 'android/web/android.js', 'extension/core.js', 'extension/launcher.js',
      'extension/bridge.js']
# підставна адреса файлів розширення: справжню (chrome-extension://…/) bridge.js пише в атрибут data-kstar-ext
EXT = 'https://kstar-ext.test/'
TYPES = {'.html': 'text/html; charset=utf-8', '.js': 'text/javascript; charset=utf-8'}
R = []


def ok(name, cond, info=''):
    R.append(bool(cond))
    print('OK  ' if cond else 'FAIL', name, '' if cond else f'– {info}')


def read(path):
    with open(os.path.join(ROOT, path), encoding='utf-8') as f:
        return f.read()


def pages(route):
    path = route.request.url[len(PAGES):].split('?')[0]
    full = os.path.join(ROOT, path)
    if not os.path.isfile(full):
        return route.fulfill(status=404)
    route.fulfill(path=full, headers={'Content-Type': TYPES.get(os.path.splitext(path)[1], 'application/octet-stream'),
                                      'Access-Control-Allow-Origin': '*'})


def ext_files(route):
    path = route.request.url[len(EXT):].split('?')[0]
    full = os.path.join(ROOT, 'extension', path)
    if path not in ('dash.html', 'disclaimer.js', 'chart.umd.js') or not os.path.isfile(full):
        return route.fulfill(status=404)
    route.fulfill(path=full, headers={'Content-Type': TYPES.get(os.path.splitext(path)[1], 'application/octet-stream'),
                                      'Access-Control-Allow-Origin': '*'})


def open_portal(browser, path='', token=True, lang='uk'):
    """Сторінка порталу з входом або без нього. Повертає сторінку і список помилок JS.
    У pg.pages_hits – адреси GitHub Pages, які сторінка запитувала."""
    ctx = browser.new_context()
    ctx.route('**/*', lambda r: r.abort())
    ctx.route(EXT + '**', ext_files)
    ctx.route(PORTAL + '**', lambda r: r.fulfill(content_type='text/html', body='<!DOCTYPE html><title>portal</title><body>portal</body>'))
    ctx.route(PORTAL + 'api/**', lambda r: r.fulfill(json={'code': 200, 'data': {'list': []}}))
    ctx.route(PAGES + '**', pages)
    store = json.dumps({'state': {'accessToken': 'test'}}) if token else ''
    ctx.add_init_script(f"""if (location.hostname === 'sync.ksdatacloud.com') {{
        localStorage.setItem('kstarLang', {json.dumps(lang)});
        if ({json.dumps(token)}) localStorage.setItem('kstar-account-storage', {json.dumps(store)}); }}""")
    errs = []
    ctx.on('weberror', lambda e: errs.append(str(e.error)))
    hits = []
    ctx.on('request', lambda r: hits.append(r.url) if r.url.startswith(PAGES) else None)
    pg = ctx.new_page()
    pg.pages_hits = hits
    pg.goto(PORTAL + path)
    return pg, errs


def appears(pg, selector):
    try:
        pg.wait_for_selector(selector, state='attached', timeout=8000)
        return True
    except PwTimeout:
        return False


def dash_ready(name, pg, errs, legacy=False):
    ok(f'{name}: відкрилася сторінка статусів', appears(pg, '#rf') and appears(pg, '#stTxt'), errs)
    pg.wait_for_timeout(1500)
    ok(f'{name}: без помилок JS', not errs, errs)
    shown = pg.locator('#legacy').is_visible()
    ok(f'{name}: плашка «код з GitHub Pages» ' + ('є' if legacy else 'відсутня'), shown == legacy, shown)


def chart_loads(name, pg, base):
    """Chart.js з base із тим integrity, що в dash.html: файл і хеш мають збігатися."""
    ok_ = pg.evaluate("""([src, sri]) => new Promise(res => { const s = document.createElement('script');
        s.src = src; s.integrity = sri; s.crossOrigin = 'anonymous';
        s.onload = () => res(!!window.Chart && window.Chart.version === '4.4.1'); s.onerror = () => res(false);
        document.head.appendChild(s); })""", [base + 'chart.umd.js', CHART_SRI])
    ok(f'{name}: Chart.js 4.4.1 завантажується з перевіркою integrity', ok_)


for f in JS:
    p = subprocess.run(['node', '--check', os.path.join(ROOT, f)], capture_output=True, text=True)
    ok(f'синтаксис {f}', p.returncode == 0, p.stderr[:300])
MANIFEST = json.loads(read('extension/manifest.json'))
DASH = read('dash.html')
m = re.search(r"const CHART_SRI = '(sha384-[A-Za-z0-9+/=]+)'", DASH)
CHART_SRI = m.group(1) if m else ''
with open(os.path.join(ROOT, 'chart.umd.js'), 'rb') as f:
    real = 'sha384-' + base64.b64encode(hashlib.sha384(f.read()).digest()).decode()
ok('dash.html: integrity Chart.js збігається з chart.umd.js', CHART_SRI == real, f'{CHART_SRI} ≠ {real}')
ok('dash.html: жодних скриптів зі сторонніх адрес', not re.search(r'cdnjs|jsdelivr|unpkg', DASH))
ok('extension/manifest.json: chart.umd.js доступний сторінці',
   'chart.umd.js' in MANIFEST['web_accessible_resources'][0]['resources'])
for f in ('dash.html', 'disclaimer.js', 'chart.umd.js'):
    ok(f'extension/{f} збігається з {f}', read(f'extension/{f}') == read(f),
       f'скопіюйте {f} у extension/: розширення несе цей файл у собі')

with sync_playwright() as p:
    b = p.chromium.launch(executable_path=os.environ.get('CHROME') or None,
                          # жодних справжніх з'єднань: усі адреси підставні
                          args=['--no-sandbox', '--host-resolver-rules=MAP * ~NOTFOUND'])

    for lang in ('uk', 'en'):
        pg, errs = open_portal(b, lang=lang)
        pg.add_script_tag(content=read('android/web/android.js'))
        dash_ready(f'Android, {lang}', pg, errs)
        pg.context.close()

    pg, errs = open_portal(b)
    chart_loads('GitHub Pages', pg, PAGES)
    chart_loads('розширення', pg, EXT)
    pg.context.close()

    pg, errs = open_portal(b, 'login', token=False)
    pg.add_script_tag(content=read('android/web/android.js'))
    ok('до входу: попередження показано', appears(pg, '#kstar-disclaimer'), errs)
    ok('до входу: сторінка статусів не відкривається', pg.locator('#rf').count() == 0)
    ok('до входу: без помилок JS', not errs, errs)
    pg.context.close()

    # розширення 1.4.0+: усе з власних файлів, без GitHub Pages
    pg, errs = open_portal(b)
    pg.evaluate(f"document.documentElement.setAttribute('data-kstar-ext', {json.dumps(EXT)})")
    pg.add_script_tag(content=read('extension/launcher.js') + '\n' + read('extension/core.js'))
    if appears(pg, '#kstar-status-btn'):
        with pg.context.expect_page() as w:
            pg.click('#kstar-status-btn')
        dash_ready('розширення Chrome', w.value, errs)
        ok('розширення Chrome: нічого не взято з GitHub Pages', not pg.pages_hits, pg.pages_hits)
    else:
        ok('розширення Chrome: кнопка «⚡ Статус»', False, errs)
    pg.context.close()

    # розширення 1.4.0+ без адреси файлів: не йде на GitHub Pages
    pg, errs = open_portal(b)
    pg.on('dialog', lambda d: d.dismiss())
    pg.add_script_tag(content=read('extension/launcher.js') + '\n' + read('extension/core.js'))
    if appears(pg, '#kstar-status-btn'):
        pg.click('#kstar-status-btn')
        pg.wait_for_timeout(1000)
    ok('розширення без адреси файлів: нічого не взято з GitHub Pages', not pg.pages_hits, pg.pages_hits)
    pg.context.close()

    # розширення до 1.4.0: завантажувач бере core.js з GitHub Pages, а той – dash.html звідти ж
    pg, errs = open_portal(b)
    pg.add_script_tag(content="var s = document.createElement('script'); s.src = " + json.dumps(PAGES + 'extension/core.js')
                      + "; document.head.appendChild(s);")
    if appears(pg, '#kstar-status-btn'):
        with pg.context.expect_page() as w:
            pg.click('#kstar-status-btn')
        dash_ready('розширення до 1.4.0', w.value, errs, legacy=True)
    else:
        ok('розширення до 1.4.0: кнопка «⚡ Статус»', False, errs)
    pg.context.close()

    pg, errs = open_portal(b)
    with pg.context.expect_page() as w:
        pg.evaluate(read('bookmarklet.js'))
    dash_ready('закладка', w.value, errs, legacy=True)
    pg.context.close()
    b.close()

print(f'\n{len(R)} перевірок, провалів: {R.count(False)}')
sys.exit(0 if all(R) else 1)
