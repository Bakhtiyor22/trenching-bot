/** Route paths, relative to the router basename `/console`. */
export const ROUTER_BASENAME = '/console';

/** The query parameter holding the compared run ids, comma separated. */
export const COMPARE_PARAM = 'runs';
/** The comparison view shows at most this many runs side by side. */
export const MAX_COMPARED_RUNS = 3;
/** The query parameter that opens a variation's edit form. */
export const VARIATION_EDIT_PARAM = 'edit';

export const paths = {
  dashboard: '/',
  datasets: '/datasets',
  dataset: (id: string) => `/datasets/${encodeURIComponent(id)}`,
  newRun: '/runs/new',
  newRunFor: (datasetId: string) => `/runs/new?datasetId=${encodeURIComponent(datasetId)}`,
  runs: '/runs',
  runsFor: (datasetId: string) => `/runs?datasetId=${encodeURIComponent(datasetId)}`,
  runsOfMint: (mint: string) => `/runs?mint=${encodeURIComponent(mint)}`,
  run: (id: string) => `/runs/${encodeURIComponent(id)}`,
  solana: '/solana',
  accounts: '/accounts',
  captures: '/captures',
  capture: (id: string) => `/captures/${encodeURIComponent(id)}`,
  newCapture: '/captures/new',
  usage: '/usage',
  automation: '/automation',
  automationDays: '/automation/days',
  automationDay: (day: string, itemId?: string | null) =>
    `/automation/days/${encodeURIComponent(day)}${itemId ? `?item=${encodeURIComponent(itemId)}` : ''}`,
  automationNight: (id: string) => `/automation/nights/${encodeURIComponent(id)}`,
  automationBackfills: '/automation/backfills',
  automationBackfill: (id: string) => `/automation/backfills/${encodeURIComponent(id)}`,
  automationItem: (id: string) => `/automation/items/${encodeURIComponent(id)}`,
  automationSweepRuns: '/automation/sweep-runs',
  automationVariations: '/automation/variations',
  automationVariationNew: '/automation/variations/new',
  automationVariation: (label: string) => `/automation/variations/${encodeURIComponent(label)}`,
  /** The variation's page with its edit form open. */
  automationVariationEdit: (label: string) =>
    `/automation/variations/${encodeURIComponent(label)}?${VARIATION_EDIT_PARAM}=1`,
  runChart: (id: string) => `/runs/${encodeURIComponent(id)}/chart`,
  compare: '/compare',
  compareRuns: (ids: string[]) =>
    `/compare?${COMPARE_PARAM}=${ids.map(encodeURIComponent).join(',')}`,
  /** The Days list on a custom range, both days included. */
  automationDaysBetween: (from: string, to: string) =>
    `/automation/days?${new URLSearchParams({ range: 'custom', from, to }).toString()}`,
  /** The new-backfill form pre-filled (`from`, `to`, `dryRun`, `budget`, `min`), e.g. from a dry run's result. */
  automationBackfillsPrefilled: (prefill: Record<string, string>) =>
    `/automation/backfills?${new URLSearchParams(prefill).toString()}`,
} as const;
