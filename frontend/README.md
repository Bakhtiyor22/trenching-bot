# Console charts

Run and dataset detail pages use the recorded `/api/runs/{id}/chart` and
`/api/datasets/{id}/chart` responses. A Mcap line is the default, with a candle
toggle and visible gaps; **Price (SOL)**
keeps the strategy's P0, dip, take-profit and stop-loss levels on run charts.
The chart metric is independent of the run's SOL/USDT summary switch.

The valuation information popover shows the backend's supply and rate provenance. Missing
rates and unsupported valuations are counted separately, and candles never join
across missing data. If valuation is unavailable, its reason is shown and the
chart uses price. Old schema v3 recordings explicitly report that trader data
was not recorded; uploads support schemas v3 and v4.

The tracked wallet is pinned. Add or remove up to 19 other base58 wallet
addresses in the watchlist; the browser stores it locally. The requests send
repeated `wallet` parameters. The **Layers** popover contains the watchlist,
Paper fill toggle, and **All captured traders**, which omits the wallet filter.
Decu actions use amber B/S pins and Paper fills use blue diamonds. Their real
buttons open anchored cards with exact amounts and recorded transaction links.
The stepper and arrow keys visit Decu actions; Escape closes the card. Selected
actions use `action` or `fill` URL parameters. **Open action** and **Open fill**
jump to the existing cycle or stored-record details.

Cycle, 5m, 15m, 1H and All choose the visible time window. Ctrl/⌘ + wheel zooms
around the cursor in an embedded chart; the chart page and expanded view use
plain wheel. Drag pans; double-click or Fit shows the whole extent. Reset returns
to the cycle. Focus the plot for +/− zoom, ←/→ pan, 0 reset and F fit.
Every request asks for up to 5,000 execution-ordered ticks. Complete tick windows
zoom and pan locally; larger windows debounce visible-data requests by 250 ms
while retaining previous data. Opaque marker cursors retain the first page's ticks
and clusters. The visible window, metric, style, layers and selected action survive
reloads and the Open chart/Back to run links through URL parameters.
Nearby Decu pins stack and offer a list and zoom action. Hover updates the
headline value, change, estimated UTC instant, slot and position within its slot.
Ticks and markers share the backend's estimated sub-second coordinates; cards
retain whole-second block time. A missing capture stretch after a tracked buy is
shown as a dashed “unrecorded” connector and explained in its card. The execution
marker stays at its actual execution value. Candle-line fallback closes appear
at bucket end, and the y-axis fits the visible data. The resolution note explains
slot timing and any unproven execution order. Select a cluster count to narrow its range.

Pointer, Trend line and Measure tools store data-coordinate drawings per pair in
`trenching.chart.drawings.v1:{kind}:{id}:{pair}`. Points snap within 8 px; Alt places
free points. Select a drawing to move its endpoints or body, then Delete/Backspace
or its Delete button removes it. Clear all asks for confirmation. Labels show
signed percent, value and time changes, including a dash for percent from zero.
Storage failure leaves drawings usable for the current visit and shows a status.
Expand keeps the chart mounted in a full-page layer; Exit full page or Escape
returns with the same window, metric, style, layers, action and drawings.

## Cluster contract limitation

The delivered cluster contract has `firstTime` and `firstSlot`, but no first
trade price or Mcap. Two trades can share a slot and timestamp. Consequently,
clusters are placed at their actual first time on a separate **Trade times**
rail, with an explicit price-unavailable note. Exact price/Mcap anchoring needs
the backend to include those coordinates. The frontend never substitutes a
candle open or another trade's price. This is the sole rendering deviation from
the chart brief.

## Variations

A variation has one identifier, its `label`, used in every URL and API call and
shown everywhere a person reads it: run chips, the sweep runs table and its
filter, the scoreboard, status grid, trend, day pages, a buy's history and the
variation pages. A create or an edit stores `V` and the next sequence number
(`seq`): V16, V17, … Stored labels are never rewritten, so the legacy V10–V15 and
any dotted label stored between 26 Nov and 8 Dec (`V03.3`) are shown as stored;
which variation one was made from is read from `replacesLabel` ("Made from V03").
The variation book (`useVariationBook`) holds the list in `seq` order with each
variation's state, the baseline and its short text; until it loads, a label shows
without its text.

A variation is **Active** (replayed on every captured buy) or **Passive** (not
replayed; its runs and days stay). Any variation but the baseline V00 can be
switched either way as often as needed; buys captured while it is passive are
never replayed for it.

- **Variations page:** All, Active and Passive tabs with counts (`?show=`, All by
  default; an old `?show=archived` or `?archived=1` link opens Passive), a summary
  line ("10 active · 2 passive · 12 versions"), order by number with newest first
  by default (`?sort=oldest` for the other way), and a search over the label and
  the "changes from the agreed strategy" text (`?q=`). The highest-numbered
  version carries a **Latest** mark; passive rows are dimmed with the Passive
  chip. Each row has the switch.
- **The switch** (each row, and the header of a variation's page):
  _Deactivate_ asks first and says what happens; _Activate_ acts at once and
  confirms with a notice ("V07 is active again. It runs on buys captured from now
  on."). While a request runs only that switch shows loading; a refusal stays
  beside it in words with its code (`VARIATION_DUPLICATE` links the active
  variation with the same settings; `VARIATION_NOT_ACTIVATABLE`,
  `VARIATION_HISTORY_LIMIT_REACHED`, `AUTOMATION_CONFLICT`). V00 has no switch,
  only "Always active" with the reason in a tooltip. After any answer every
  automation query is read again.
- **Variation page:** settings, Edit (active variations other than V00 only), and
  History: Made from, Versions made from it (every row whose `replacesLabel` is
  this one) and the status history, one line per span it was active
  (`earlierSpans`, then the current one) plus "Passive since" when it is passive.
- **New variation** (`/automation/variations/new`): the edit form, prefilled with
  the agreed settings or a copy of any variation (`?from=<label>`, passive ones
  included). An unchanged copy of an active variation is refused as a duplicate,
  so the form asks for a change first.
- **Edit form:** says what it saves as, "Saves as V17 and makes V03 passive". The
  label is a forecast (highest `seq` of every variation + 1); the backend numbers
  what it stores.
- **Runs page Variation filter** (`?variation=<label>`, cleared by Clear
  filters): runs with the configurations that variation ran with, so any run
  with identical settings is listed too. Passive variations are marked
  "(passive)", as in "V12 (passive)". It is hidden when the automation console is
  off.

Dev-only mock previews: `?mockState=variation-conflict` answers every edit,
create and activation with 409 `AUTOMATION_CONFLICT`; `variation-limit` refuses
every edit and create with `VARIATION_LIMIT_REACHED`; `variation-not-activatable`
and `variation-history-limit` refuse every activation with
`VARIATION_NOT_ACTIVATABLE` and `VARIATION_HISTORY_LIMIT_REACHED`. An activation
of settings another active variation has is refused as `VARIATION_DUPLICATE` in
every state. The mock plan holds V00–V09, V10 (made from V07, passive) and the
dotted V07.2 (seq 11, made from V10); V05 was passive from 11 to 15 Oct.

## Local development and verification

From this directory:

```powershell
$env:VITE_USE_MOCKS = 'true'
npm run dev
```

Configuration comes from the process environment; Vite's environment-file
loading is disabled. `VITE_API_TARGET`, when set locally, overrides the default
backend target. Never print secret configuration values.

```powershell
npm test
npm run lint
npm run format:check
npm run build
```

If a Windows sandbox isolates temporary directories between test workers, use
a workspace temporary directory for that shell before running the same commands:

```powershell
$chartTestTemp = Join-Path (Get-Location) 'node_modules/.cache/chart-verification-tmp'
New-Item -ItemType Directory -Path $chartTestTemp -Force | Out-Null
$env:TEMP = $chartTestTemp
$env:TMP = $chartTestTemp
```

Fixtures include v3 and v4 charts, clustering, rate gaps and unavailable
valuation. Tests cover exact decimal details, requests, cursor cancellation,
chart rendering and page integration. No database schema changes are required.

The dev-only `?mockState=chart-first-slot-gap` chart preview reproduces the
reference $9.4k execution marker and $13.2k first recorded trade. The actual
reference capture still requires checking against a backend process serving the
new contract. Until that process is restarted, the frontend accepts the previous
contract, uses bucket-end candles and whole-second markers, and reports that
positions inside a second are unknown.

The dev-only `?mockState=chart-unrecorded-pair` answers every chart as the
backend answers a pair the run or dataset has no observations of: no candles
and a null time range. It shows the chart's empty state, which the pages
cannot reach otherwise because they only offer recorded pairs.

The dev-only `?mockState=rpc-<state>` previews put the RPC accounts on the
Solana page (`GET /api/solana/accounts`) in one state: `healthy` (the default),
`low-balance`, `backup-active`, `all-out`, `backup-unverified`, `no-backup`,
`balance-problem`, `wrong-network` or `unconfigured`; `rpc-accounts-error`
fails the read. With `rpc-all-out` the Automation pages show the hold notice.
The states are in `src/mocks/rpcAccountFixtures.ts`.
