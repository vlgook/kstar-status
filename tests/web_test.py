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
m_js = re.search(r'<script>([\s\S]*?)</script>', DASH)
if m_js:
    p = subprocess.run(['node', '--check'], input=m_js.group(1), capture_output=True, text=True)
    ok('синтаксис dash.html (<script>)', p.returncode == 0, p.stderr[:300])
else:
    ok('синтаксис dash.html (<script>)', False, 'не знайдено <script>')

# перевірка I18N: жодних дублікатів ключів і повний збіг між uk та en
i18n_check = r"""
const fs = require('fs');
const dash = fs.readFileSync(process.argv[1], 'utf8');
const s = dash.indexOf('const I18N = {'), e = dash.indexOf('  let LANG =', s);
const src = dash.slice(s, e);
function topKeys(objSrc) {
  const keys = [];
  let depth = 0, inStr = null, esc = false, buf = '';
  for (let i = 0; i < objSrc.length; i++) {
    const ch = objSrc[i];
    if (inStr) {
      if (esc) { esc = false; continue; }
      if (ch === '\\') { esc = true; continue; }
      if (ch === inStr) inStr = null;
      continue;
    }
    if (ch === '"' || ch === "'" || ch === '`') { inStr = ch; continue; }
    if (ch === '{' || ch === '(' || ch === '[') { depth++; buf = ''; continue; }
    if (ch === '}' || ch === ')' || ch === ']') {
      depth--; buf = '';
      if (depth === 0) break;
      continue;
    }
    if (depth === 1) {
      if (ch === ':') {
        const k = buf.trim().replace(/^.*,/, '').trim();
        if (/^[A-Za-z_][A-Za-z0-9_]*$/.test(k)) keys.push(k);
        buf = '';
      } else if (ch === ',') buf = '';
      else buf += ch;
    }
  }
  return keys;
}
const out = {};
for (const lang of ['uk', 'en']) {
  const idx = src.indexOf('    ' + lang + ': {');
  const ks = topKeys(src.slice(idx + 8));
  const seen = new Set(), dups = [];
  for (const k of ks) { if (seen.has(k)) dups.push(k); seen.add(k); }
  out[lang + 'Dups'] = dups;
}
const obj = new Function(src + '; return I18N;')();
const uk = new Set(Object.keys(obj.uk)), en = new Set(Object.keys(obj.en));
out.onlyUk = [...uk].filter(x => !en.has(x));
out.onlyEn = [...en].filter(x => !uk.has(x));
console.log(JSON.stringify(out));
"""
p_i18n = subprocess.run(['node', '-e', i18n_check, os.path.join(ROOT, 'dash.html')], capture_output=True, text=True)
i18n_res = json.loads(p_i18n.stdout) if p_i18n.returncode == 0 else {'err': p_i18n.stderr}
ok('dash.html: без дублікатів ключів у I18N',
   p_i18n.returncode == 0 and not i18n_res.get('ukDups') and not i18n_res.get('enDups'), i18n_res)
ok('dash.html: ключі I18N.uk та I18N.en збігаються',
   p_i18n.returncode == 0 and not i18n_res.get('onlyUk') and not i18n_res.get('onlyEn'), i18n_res)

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

bm = read('bookmarklet.js').strip()
bm_esc = bm.replace('&', '&amp;').replace('<', '&lt;').replace('"', '&quot;')
idx_html = read('index.html')
ok('index.html: закладка збігається з bookmarklet.js (усі 3 копії)',
   idx_html.count(bm) == 3 or idx_html.count(bm_esc) == 3,
   f'exact={idx_html.count(bm)}, esc={idx_html.count(bm_esc)}')

import zipfile
with zipfile.ZipFile(os.path.join(ROOT, 'KSTAR-status-windows.zip')) as zf:
    zip_mismatch = []
    for f in sorted(os.listdir(os.path.join(ROOT, 'extension'))):
        zname = 'KSTAR-status/extension/' + f
        with open(os.path.join(ROOT, 'extension', f), 'rb') as fp:
            if zname not in zf.namelist() or zf.read(zname) != fp.read():
                zip_mismatch.append(f)
ok('KSTAR-status-windows.zip: файли extension/ актуальні', not zip_mismatch, zip_mismatch)

with sync_playwright() as p:
    b = p.chromium.launch(executable_path=os.environ.get('CHROME') or None,
                          # жодних справжніх з'єднань: усі адреси підставні
                          args=['--no-sandbox', '--host-resolver-rules=MAP * ~NOTFOUND'])

    for lang in ('uk', 'en'):
        pg, errs = open_portal(b, lang=lang)
        pg.add_script_tag(content=read('android/web/android.js'))
        dash_ready(f'Android, {lang}', pg, errs)
        pg.context.close()

    # реалістичні дані станції + перевірка XSS-екранування і розкиду SoC модулів
    ctx = b.new_context()
    ctx.route('**/*', lambda r: r.abort())
    ctx.route(PORTAL + '**', lambda r: r.fulfill(content_type='text/html', body='<!DOCTYPE html><title>portal</title><body>portal</body>'))
    ctx.route(PAGES + '**', pages)
    XSS = '<img src=x onerror="window.__xss=1">'
    def rich_api(route):
        u = route.request.url
        if '/station/list/page/v2' in u:
            data = {'list': [{'stationId': 42, 'stationName': 'Home ' + XSS, 'communStatus': 1}]}
        elif '/station/manager/getinfo' in u:
            data = {'stationName': 'Home ' + XSS, 'collectList': ['C1'], 'timeZone': 'Europe/Kiev', 'stationType': 1, 'gridTime': '2026-01-01 00:00:00'}
        elif '/device/detail/logic' in u:
            data = {'battery_soc': 75, 'load_power': 500, 'battery_power': -400, 'grid_power': 900, 'pv_power': 0, 'sac': 'Hybrid ' + XSS}
        elif '/device/detail/navigation/data' in u:
            data = {'saveTime': '2027-01-02 12:00:00'}
        elif '/overview/version' in u:
            data = {'System Status': 'Normal ' + XSS, 'INV Status': 'Grid Running ' + XSS, 'DCDC Status': 'Charging',
                    'ARM Version': 'V1.8 ' + XSS, 'DSP Version': 'V2.2 ' + XSS, 'Number of Battery Packs': 2}
        elif '/overview/realdata/v2' in u:
            data = [
                {'category': 1, 'data': [{}]},
                {'category': 2, 'data': [{'Daily Energy Consumption Purchase': 5.0, 'Monthly Energy Consumption Purchase': 100.0}]},
                {'category': 3, 'data': [{'Daily Load Energy Consumption': 4.0, 'Monthly Load Energy Consumption': 80.0}]},
                {'category': 4, 'data': [{'Battery Daily Charge Energy': 2.0, 'Battery Total Charge Energy': 200.0, 'Battery Total Discharge Energy': 180.0}]},
                {'category': 5, 'data': [
                    {'SN': 'SN001' + XSS, 'Battery Pack State of Charge': 80, 'Battery Pack Voltage': 52.1, 'Battery Pack Current': 5.0, 'BMS Version Number': 'B1' + XSS},
                    {'SN': 'SN002' + XSS, 'Battery Pack State of Charge': 70, 'Battery Pack Voltage': 52.0, 'Battery Pack Current': 5.0, 'BMS Version Number': 'B2' + XSS},
                ]}
            ]
        elif '/fault/list/real' in u:
            data = {'list': [{'deviceId': 'C1', 'stationId': '42', 'faultMessage': 'W01 ' + XSS, 'saveTime': '2027-01-02 11:00:00'}]}
        elif '/need/upgarde/V2' in u:
            data = {'list': [{'deviceType': 'arm', 'deviceVersion': 'V1.8 ' + XSS, 'targetVersion': 'V1.9 ' + XSS}]}
        elif '/history/data/kse/list' in u:
            data = {'title': ['Time', 'Battery State of Charge', 'R-phase Grid Voltage', 'R-phase Inverter Power', 'R-phase Grid Meter Power'],
                    'dataList': [['2027-01-02 12:00:00', 75, 230, 500, -500]]}
        elif '/history/data/bms/list' in u:
            data = {'title': ['Time', 'Battery Pack', 'Battery Pack Design Rated Capacity'], 'dataList': [['2027-01-02 12:00:00', 0, 100], ['2027-01-02 12:00:00', 1, 100]]}
        else:
            data = {'list': []}
        route.fulfill(json={'code': 200, 'data': data})
    ctx.route(PORTAL + 'api/**', rich_api)
    store = json.dumps({'state': {'accessToken': 'test'}})
    ctx.add_init_script(f"""if (location.hostname === 'sync.ksdatacloud.com') {{
        localStorage.setItem('kstarLang', 'uk');
        localStorage.setItem('kstar-account-storage', {json.dumps(store)}); }}""")
    errs = []
    ctx.on('weberror', lambda e: errs.append(str(e.error)))
    pg = ctx.new_page()
    pg.goto(PORTAL)
    pg.add_script_tag(content=read('android/web/android.js'))
    ok('дані станції + XSS: сторінка відкрилась', appears(pg, '#rf') and appears(pg, '#packs .pack'), errs)
    pg.wait_for_timeout(1500)
    ok('дані станції + XSS: без виконання XSS', pg.evaluate('window.__xss === undefined'))
    ok('дані станції + XSS: без помилок JS', not errs, errs)
    foot_txt = pg.locator('#packFoot').text_content() or ''
    ok('дані станції: розкид SoC модулів 10% (Battery Pack State of Charge)', '10%' in foot_txt, foot_txt)
    ctx.close()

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
