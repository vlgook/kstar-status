# KSTAR · status page

**English** · [Українська](README.uk.md)

A compact status page for KSTAR hybrid inverters that runs on top of the [KSTAR Sync](https://sync.ksdatacloud.com/) portal. It was built by a KSTAR system owner in Ukraine, where scheduled and emergency grid outages happen almost daily, to answer the questions the official web and Android apps leave open: *is the grid on right now, since when, how long will the battery last, and how often does this happen?*

Tested on an **E5KS-D22** with two **BluE-Pack** modules (Wi-Fi datalogger, firmware ARM V1.8.12 / DSP V2.2.04). It is written to work for any KSTAR Sync account with a residential hybrid system: battery capacity is taken from the BMS, times follow the station's time zone, three-phase values are summed per phase, and accounts with several stations get a station selector. Three-phase models (E…KT) and third-party batteries have not been tested on real hardware yet; feedback is welcome. The interface is available in English and Ukrainian (UA/EN switch in the header; the default follows the browser language).

**Install:** https://vlgook.github.io/kstar-status/

## How it works

The portal API does not allow cross-origin requests (no CORS headers), so the page cannot run from a separate website. Instead it is started by a bookmarklet from an open portal tab:

1. the bookmarklet loads `dash.html` from GitHub Pages;
2. it opens a new tab that shares the portal's origin;
3. the page reads the portal session token from `localStorage` and polls the API every 60 seconds.

The bookmarklet also works on phones: Chrome on Android and Safari on iPhone and iPad. Step-by-step instructions for both are on the [install page](https://vlgook.github.io/kstar-status/). Android also has a dedicated app with a widget, see [Android](#android).

**iPhone, iPad (Safari) in short:** copy the bookmarklet code on the install page → Share → Add Bookmark → in Bookmarks tap Edit, name it `KSTAR status` and replace the address with the code → sign in at sync.ksdatacloud.com → book icon → KSTAR status.

The page never sees your password, and the session token goes only to sync.ksdatacloud.com. Without the token, the page also loads the outage schedules (GitHub mirrors, Svitlo.live). The chart library, Chart.js 4.4.1, is part of this repository: the app and the extension carry their own copy, and the bookmarklet loads it from GitHub Pages with an integrity check. If the bookmarklet is clicked on a station page (`/station/<id>/…`), that station is shown; otherwise the first station in the account.

## What it shows

| Block | Content |
|---|---|
| Header band | Grid on/off and the exact time of the last change (from the alarm log: `saveTime` of the active W00/W02/W03 alarm, `removeTime` of the last one) |
| Battery | SoC, runtime estimate down to the off-grid discharge limit from the inverter settings (`offgriddod`), current load; while charging, the estimated time to reach Max Grid Charge SOC (`cfgms`) |
| Status | System / inverter / operating mode, connection (by data freshness), firmware with update check |
| Grid and inverter output | Grid voltage and frequency (daily min–max), inverter output, backup line, output current limit, system self-consumption |
| Alarms | Active alarms with codes |
| Battery modules | Per-module SoC, voltage, current; BMS: SOH, cycle count, capacity, cell voltage spread, cell and MOS temperatures, balancing |
| Energy | Today / month / year / total: import, house load, battery charge and discharge, export, self-consumption balance |
| Battery wear | Capacity from BMS, battery heat losses (I²·R per module with internal resistance estimated from voltage steps, ~1% of throughput on the test system), BMS cycle counter vs. a nominal cycle life, lifetime charged and discharged energy |
| Outage statistics | 7/14/28 days: count, total and longest outage, short drops, a 24-hour timeline per day, share of days without grid for each hour |
| Official schedule | Your queue’s schedule for today and tomorrow (Kyiv, Kyiv region, Dnipro, Odesa via the [outage-data-ua](https://github.com/uapowerguardkit/outage-data-ua) mirror; 12 more regions via [OE_OUTAGE_DATA](https://github.com/yaroslav2901/OE_OUTAGE_DATA), report schedule errors in [OUTAGE_CHAT](https://t.me/OUTAGE_CHAT); Dnipropetrovsk region (CEK), Vinnytsia region and backup for all regions via [Svitlo.live](https://svitlo.live) API, used with the author’s permission); checked every 30 min; under the grid state – the next outage or when power returns by the schedule; plan vs actual for past days from the inverter log. Region and queue are chosen in the Outages block |
| Forecasts | Next likely outage based on the last 28 days of outages (with a note that it is not the utility schedule); during an outage, its usual length and whether the battery will last; grid energy and cost by the end of the month at an editable tariff (default 4.32 UAH/kWh); hours off-grid and energy delivered by the battery since commissioning |
| Daily charts | SoC, load, grid import and battery charging power (with the energy charged per day), with exact outage intervals and short drops marked; grid and inverter voltage with ±10% limits, lowest and highest voltage and time out of range; battery pack, inverter internal and heatsink temperatures; day navigation; time zoom on all three charts at once: pinch or Ctrl+wheel, drag to move, double tap for the whole day |

On phones the blocks are split into tabs at the bottom: Now, Outages, Energy, Battery, Charts; swipe to switch.

Extras: **live mode** (portal Quick Update, data every ~10 s, switches itself off after 10 min) and **browser alerts with sound** on grid loss/return, SoC 30/15/95% and datalogger offline while the tab is open.

## Chrome extension and desktop shortcut (optional)

The `extension/` folder is a tiny Chrome/Edge extension (it requests no extra permissions and runs only on ksdatacloud.com) that does two things on KSTAR Sync pages:

- adds a **⚡ Status** button in the bottom-right corner of every portal page that opens the status page in a separate window (or switches to it);
- if the portal is opened as `https://sync.ksdatacloud.com/#kstar-status`, waits for login and turns that window into the status page.

Since version 1.4.0 the extension carries its logic (`extension/core.js`), the status page (`extension/dash.html`), the notice (`extension/disclaimer.js`) and, from 1.4.1, the chart library (`extension/chart.umd.js`) inside itself and loads nothing from GitHub Pages: the code that sees your portal token changes only when you update the extension. To update, download the repository or the Windows package again, unzip it over the old folder and press ↻ on the KSTAR status card in `chrome://extensions`. Versions before 1.4.0 still load their logic from GitHub Pages.

Install: download the repository (Code → Download ZIP), unzip, open `chrome://extensions`, turn on **Developer mode**, click **Load unpacked** and pick the `extension` folder.

On Windows there is a ready package, [`KSTAR-status-windows.zip`](KSTAR-status-windows.zip): unzip it to a permanent place, run `Встановити ярлик.cmd` (creates the desktop shortcut and opens `chrome://extensions`), then load the `extension` folder as above.

One-click desktop shortcut on Windows: the package above creates a shortcut that opens the portal as an app window; after login the portal opens the status window next to it (allow pop-ups for `[*.]ksdatacloud.com` in Chrome settings), and the ⚡ button switches to that window. A single window that goes straight to the status page:

```
"C:\Program Files\Google\Chrome\Application\chrome.exe" --app="https://sync.ksdatacloud.com/#kstar-status"
```

Use `extension/kstar.ico` as the shortcut icon.

## Android

An Android app: the KSTAR Sync portal and the status page in one window, plus a home-screen widget.

**Install**
1. On the phone, open [KSTAR-Status.apk](https://github.com/vlgook/kstar-status/releases/latest/download/KSTAR-Status.apk) (all versions are under [Releases](https://github.com/vlgook/kstar-status/releases)).
2. Android (8.0 or newer) asks to allow the browser to install apps – allow it for that browser.
3. Open **KSTAR Status** and sign in with your KSTAR Sync account. Sign-in happens on the portal's own page; the app never sees or stores your password.

**How it works**
- After sign-in the status page opens. The ↩ button switches to the portal, the **⚡ Status** button on the portal switches back. The phone's Back button works as in a browser.
- With several stations, pick one in the list under the station name. The widget shows the station selected in the app.
- The status page is built into the APK: the app serves `dash.html`, `disclaimer.js` and `android.js` from the APK and never loads code from GitHub Pages, so the code that sees your portal token changes only with a new signed APK. New features arrive with app updates (the app checks for them itself).

**Help and version**: the Help link at the bottom of the page (and at the top of the ⚙ panel) explains the tabs, numbers and settings; the app version is shown next to it.

**Widget**: long-press the home screen → Widgets → KSTAR Status. It shows whether the grid is on and since when, SoC, runtime at the current load and the time of the latest data. Android refreshes it in the background about every 15 minutes (less often on some phones because of battery saving). While the app is open, the widget updates together with the status page.

**Notifications** (since 1.1.0): grid down for more than 5 minutes; grid back (only after such an outage, with its duration); charge dropped to 30% and to 15%; battery charged to 95%. They are checked together with the widget refresh, so they arrive a few to ~15 minutes late, sometimes later while the phone is in deep sleep. Android asks for the notification permission on first launch.

**Before an outage and before power returns** (since 2.0.0): a notification 30 minutes ahead by your queue’s schedule; the lead time can be set from 5 to 120 minutes. Requires a chosen region and queue.

**Schedule changes** (since 2.1.0): every 30 minutes the app checks your queue’s schedule for today and tomorrow and sends “Outage schedule changed” or “Tomorrow’s schedule published”. The details are in the Outages tab, “What changed in the schedule” block: when it changed and which outages were added or cancelled, with durations.

**No power against the schedule** (since 2.2.0): if power should already be back by the schedule but has been missing for 60 minutes, or the grid went down outside the schedule for 30 minutes, you get a notification suggesting to check the reason with your utility; an operator notice about emergency outages is included. Requires a chosen region and queue.

**Schedule on the widget** (since 2.3.0): under the grid state the widget shows the next change by the schedule: “outage at 18:00”, “power at 13:00” or “unscheduled”.

**Tall widget** (since 2.4.0): “KSTAR: grid, battery and schedule” shows the same as the regular one plus today’s outage schedule bar with a “now” marker.

**Battery won’t fully charge** (since 2.6.0): a notification when the battery will be below 80% by the next scheduled outage.

**Weekly summary** (since 2.6.0): on Sunday evening, hours without power and battery energy compared with the previous week.

**App icon shortcuts** (since 2.6.0, long press): Outages, Charts, Live mode.

**Settings** (since 1.2.0, the ⚙ button in the status page header): widget theme (system, light, dark), background opacity and accent colour; each notification can be turned on or off, charge thresholds and the «grid down» delay are adjustable; quiet hours make notifications silent except low charge. The «Test notification» button checks that notifications are allowed.

**Updates** (since 1.3.0): the app checks GitHub itself, shows what is new and offers to download the fresh APK; it installs over the old one, keeping sign-in and settings.

The APK is built by GitHub Actions (`.github/workflows/android.yml`); the code is in `android/`.

### Wear OS watch (tile)

A separate app for Wear OS 3+ watches (tested on OnePlus Watch 4): a tile with grid state, battery ring, home and battery power, the next scheduled change and today's schedule bar. The watch does not go online itself: the phone app sends the data whenever it refreshes the widget (about every 15 minutes), so the phone needs to be nearby and connected to the watch.

1. Update the phone app to 2.7.0 or newer.
2. Download `KSTAR-Status-Wear.apk` from the [latest release](https://github.com/vlgook/kstar-status/releases/latest) and install it on the watch with Wear Installer (or `adb install` over Wi-Fi).
3. Add the "KSTAR Status" tile. On most watches: swipe left on the watch face and tap "+". On OnePlus and OPPO watches tiles are added in the OHealth app on the phone. Tapping the tile opens the app on the phone.

## Ideas for KSTAR Sync

Things that turned out to be useful in daily life and could live in the official apps:

1. **Push notifications** on grid loss and return, low SoC and datalogger offline. This was the original reason for the project.
2. **"Grid on/off since …"** on the overview screen. The data is already in the alarm log (`saveTime` / `removeTime`), it just is not shown.
3. **Outage statistics**: a per-day timeline and an hour-of-day histogram. In outage-heavy regions this is the first thing owners want to know.
4. **Runtime estimate** at the current load, using the real off-grid DOD setting.
5. **Short grid drops** (40–60 s) are visible only in the alarm log; on 5-minute charts they disappear completely.
6. **System self-consumption** (battery DC minus inverter AC during outages): on this unit it is a steady ~60–65 W, about 1.5 kWh per day.

Observations from working with the API that may help the portal team:

- `overview/version` and `overview/realdata/v2` return HTTP 500 unless `stime` (current station-local time) and an `Accept-Language` header are sent.
- `communStatus` in the station list can show 0 while fresh data keeps arriving.
- The remote settings API returns labels for `ongriddod` / `offgriddod` and Demand Control in Chinese even with `Accept-Language: en` (the web UI translates them itself), and their current values stay empty until a manual Read.
- Firmware updates show only version numbers; release notes would help owners and installers decide when to update.

## API endpoints used

| Data | Request |
|---|---|
| Stations | `POST /api/web/station/list/page/v2` `{current, size}` |
| Station info, time zone | `GET /api/web/station/manager/getinfo?stationId=…` |
| SoC, power flows, mode | `GET /api/residential/device/detail/logic?collectId=…&refreshFlag=false` |
| Time of last data | `GET /api/residential/device/detail/navigation/data?collectId=…` |
| System status, firmware, limits | `GET /api/residential/device/detail/overview/version?deviceId=…&stime=…` |
| Modules, energy counters | `GET /api/residential/device/detail/overview/realdata/v2?deviceId=…&stime=…` |
| 5-min history for a day (grid/inverter U, f, P) | `GET /api/residential/history/data/kse/list?deviceId=…&stime=YYYY-MM-DD` |
| BMS per module (5 min) | `GET /api/residential/history/data/bms/list?deviceId=…&stime=YYYY-MM-DD` |
| Active alarms | `POST /api/web/fault/list/real` `{current, size}` |
| Alarm history with `removeTime` | `POST /api/web/residential/station/detail/history/fault` `{stationId, pageNumber, pageSize}` (up to 200 per page, date filters are ignored) |
| Firmware updates | `GET /api/web/station/detail/need/upgarde/V2?stationId=…` |
| Inverter settings (last read values, as on the Remote Settings page) | `GET /api/residential/kse/remote/v2/running/data?deviceId=…` |
| Inverter and heatsink temperatures (5 min) | `POST /api/residential/analysis/chart/data` `{deviceId, colsList: ["battemp","intemp","iradtemp"], stime}` |
| Read an inverter parameter | `POST /api/residential/kse/remote/readvalue` `{deviceId, setItem, command, coefficient, registerCount}` → `GET …/readvalue/result?commandId=…` |
| Quick Update | `GET /api/residential/device/detail/start/refresh?collectId=…` / `stop/refresh`, then `logic?refreshFlag=true` |

All requests use `Authorization: Bearer <token>` from the portal session.

Outage schedules come from public JSON files of the mirrors and from the [Svitlo.live](https://github.com/chaichuk/svitlo_live) API (`GET https://dtek-api.svitlo-proxy.workers.dev/`, all regions in one response, filtered locally). The Svitlo.live API is used read-only with the author’s permission, no more than once per 30 min per device (cached in `localStorage` in the page and in the Android app).

## Settings

At the top of the script in `dash.html`: fallback battery capacity (`BATT_KWH`, used only when the BMS does not report module capacity), fallback discharge limit (`MIN_SOC`), refresh interval and nominal cycle life.

## Test

`tests/web_test.py` opens the status page in headless Chromium from the Android script, the Chrome extension (current and pre-1.4.0) and the bookmarklet, with stubbed portal responses. It also checks that the extension's copies of `dash.html` and `disclaimer.js` match the main files and that the current extension requests nothing from GitHub Pages. GitHub Actions runs it on every pull request and every change in `main`.

```
pip install playwright && python -m playwright install chromium
python tests/web_test.py
```

## Disclaimer

This is an independent project, not affiliated with or endorsed by KSTAR. It uses the same API as the portal's own web interface and only reads data; the only commands it sends are Quick Update start/stop and parameter reads.

## Author

[Volodymyr Huk](https://www.linkedin.com/in/vladimirguk/), ELKO Ukraine. Ideas and bug reports are welcome in [Issues](https://github.com/vlgook/kstar-status/issues) or on LinkedIn.

## License

[MIT](LICENSE). It covers the code of this project, not the KSTAR name, the portal or its API. `chart.umd.js` is [Chart.js](https://www.chartjs.org) 4.4.1 by Chart.js Contributors, also MIT.
