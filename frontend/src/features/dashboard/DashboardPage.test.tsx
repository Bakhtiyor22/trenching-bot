import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { SAMPLE_TOTAL_PNL, dashboardFixture } from '../../mocks/fixtures';
import { rpcAccountsFixture, type RpcAccountScenario } from '../../mocks/rpcAccountFixtures';
import { server } from '../../mocks/server';
import { formatSignedDecimal } from '../../lib/decimal';
import { renderPage } from '../../test/render';
import { DashboardPage } from './DashboardPage';

describe('DashboardPage', () => {
  it('refreshes dashboard samples every five seconds without probing Solana', async () => {
    let polls = 0;
    let probes = 0;
    server.use(
      http.get('/api/dashboard', () => {
        polls += 1;
        return HttpResponse.json(dashboardFixture());
      }),
      http.post('/api/solana/check', () => {
        probes += 1;
        return HttpResponse.json({});
      }),
    );
    renderPage(<DashboardPage />);
    await screen.findByLabelText('Application health: Up');
    expect(polls).toBe(1);
    await waitFor(() => expect(polls).toBe(2), { timeout: 6500 });
    expect(probes).toBe(0);
  });

  it('shows Solana as not configured (neutral) while the other tiles are healthy', async () => {
    renderPage(<DashboardPage />);
    const app = await screen.findByLabelText('Application health: Up');
    const db = screen.getByLabelText('Database health: Up');
    const solana = await screen.findByLabelText('Solana health: Not configured');

    // Backend codes read as words.
    expect(within(app).getByText('Up')).toBeInTheDocument();
    expect(within(db).getByText('Up')).toBeInTheDocument();
    expect(within(solana).getByText(/add an RPC account to enable/)).toBeInTheDocument();
    // Neutral, not an error color.
    expect(within(solana).getByText('Not configured')).not.toHaveStyle({
      color: 'var(--mantine-color-red-text)',
    });
    expect(within(solana).getByText('Not configured').getAttribute('style') ?? '').not.toContain(
      'red',
    );

    // The headline is signed and trimmed; the exact stored string stays in the cumulative table.
    expect(
      screen.getByText(formatSignedDecimal(SAMPLE_TOTAL_PNL, { trim: true })),
    ).toBeInTheDocument();
    expect(screen.getByText('2 in the last 24 h')).toBeInTheDocument();
  });

  it('copes with a backend that does not send the newer optional fields', async () => {
    server.use(
      http.get('/api/dashboard', () =>
        HttpResponse.json({
          generatedAt: '2026-10-03T10:00:00Z',
          health: { status: 'UP', database: null },
          runs: { total: 7, recent: [] },
          rejectionsByReason: [],
          gauges: { heapUsedBytes: null, heapMaxBytes: null, uptimeMs: 61_000 },
        }),
      ),
    );
    renderPage(<DashboardPage />);
    expect(await screen.findByText('7')).toBeInTheDocument();
    expect(screen.getByLabelText('Database health: Unknown')).toBeInTheDocument();
    expect(screen.getByText('No runs yet')).toBeInTheDocument();
    expect(screen.getByText('No rejection data')).toBeInTheDocument();
    expect(screen.queryByText(/in the last 24 h/)).not.toBeInTheDocument();
    expect(screen.getAllByText('1m 1s').length).toBeGreaterThan(0);
  });

  it('keeps the figures on screen when a background refresh fails', async () => {
    let fail = false;
    server.use(
      http.get('/api/dashboard', () =>
        fail
          ? new HttpResponse('Bad gateway', { status: 502 })
          : HttpResponse.json(dashboardFixture()),
      ),
    );
    const { queryClient } = renderPage(<DashboardPage />);
    await screen.findByLabelText('Application health: Up');
    fail = true;
    await queryClient.refetchQueries({ queryKey: ['dashboard'] });
    expect(await screen.findByText(/Couldn.t refresh/)).toBeInTheDocument();
    expect(screen.getByText(/Update failed/)).toBeInTheDocument();
    expect(screen.getByLabelText('Application health: Up')).toBeInTheDocument();
    expect(screen.queryByText('Dashboard unavailable')).not.toBeInTheDocument();
  });

  it('summarises automation and says when it is off', async () => {
    server.use(http.get('/api/automation/status', () => new HttpResponse(null, { status: 404 })));
    renderPage(<DashboardPage />);
    expect(await screen.findByText(/Automation is off on this backend/)).toBeInTheDocument();
  });

  it('shows an error state when the dashboard cannot be loaded', async () => {
    server.use(http.get('/api/dashboard', () => new HttpResponse('Bad gateway', { status: 502 })));
    renderPage(<DashboardPage />);
    expect(await screen.findByText('Dashboard unavailable')).toBeInTheDocument();
    expect(screen.getByText(/The backend is not reachable \(HTTP 502\)/)).toBeInTheDocument();
  });
});

describe('DashboardPage RPC accounts', () => {
  const HOLD = 'Capture is held until an account has credits again';

  function accountsAre(scenario: RpcAccountScenario) {
    server.use(
      http.get('/api/solana/accounts', () => HttpResponse.json(rpcAccountsFixture(scenario))),
    );
  }

  const accountsTable = () => screen.findByRole('table', { name: 'RPC accounts' });
  const rowOf = async (name: string) => {
    const table = await accountsTable();
    const header = within(table).getByRole('rowheader', { name: new RegExp(`^${name}`) });
    return header.closest('tr') as HTMLElement;
  };

  it('lists every account in failover order with its state, credits used of the limit, credits left and cycle end', async () => {
    accountsAre('mixed');
    renderPage(<DashboardPage />);
    const table = await accountsTable();
    const headers = within(table)
      .getAllByRole('rowheader')
      .map((h) => h.textContent);
    // Each named by its project and the end of its key; an imported account has no key hint.
    expect(headers).toEqual(['Trenching main…a1b2', 'Research…c3d4', 'Devnet test', 'Spare…e5f6']);

    const active = await rowOf('Research');
    expect(within(active).getByText('In use', { selector: '.console-chip' })).toBeInTheDocument();
    expect(within(active).getByText('587,700')).toBeInTheDocument();
    expect(within(active).getByText('/ 1,000,000')).toBeInTheDocument();
    const meter = within(active).getByRole('meter', {
      name: 'Research: credits used of the limit',
    });
    expect(meter).toHaveAttribute('aria-valuenow', '587700');
    expect(meter).toHaveAttribute('aria-valuemax', '1000000');
    expect(within(active).getByText('412,300')).toBeInTheDocument();
    expect(within(active).getByText('in 15 days')).toBeInTheDocument();

    expect(
      within(await rowOf('Trenching main')).getByText('Out of credits', {
        selector: '.console-chip',
      }),
    ).toBeInTheDocument();
    expect(
      within(await rowOf('Devnet test')).getByText('Wrong network', { selector: '.console-chip' }),
    ).toBeInTheDocument();
    expect(
      within(await rowOf('Spare')).getByText('Standby', { selector: '.console-chip' }),
    ).toBeInTheDocument();

    const total = screen.getByRole('group', { name: 'Credits left across all accounts' });
    expect(within(total).getByText('1,286,412')).toBeInTheDocument();
    expect(within(total).getByText('/ 3,000,000')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Accounts page' })).toHaveAttribute(
      'href',
      '/accounts',
    );
    expect(screen.queryByText(HOLD)).not.toBeInTheDocument();
  });

  it('marks a low balance in words', async () => {
    accountsAre('low-balance');
    renderPage(<DashboardPage />);
    expect(within(await rowOf('Trenching main')).getByText('low')).toBeInTheDocument();
    expect(within(await rowOf('Research')).queryByText('low')).not.toBeInTheDocument();
  });

  it('shows the hold when no account can take requests', async () => {
    accountsAre('all-out');
    renderPage(<DashboardPage />);
    expect(await screen.findByText(HOLD)).toBeInTheDocument();
    expect(await accountsTable()).toBeInTheDocument();
  });

  it('says when no account is set up', async () => {
    renderPage(<DashboardPage />);
    expect(await screen.findByText('No RPC account is set up')).toBeInTheDocument();
    expect(screen.queryByRole('table', { name: 'RPC accounts' })).not.toBeInTheDocument();
    expect(screen.queryByText(HOLD)).not.toBeInTheDocument();
  });

  it('keeps the rest of the dashboard when the accounts cannot be loaded', async () => {
    server.use(
      http.get('/api/solana/accounts', () =>
        HttpResponse.json({ code: 'UNAVAILABLE', message: 'Backend unreachable' }, { status: 503 }),
      ),
    );
    renderPage(<DashboardPage />);
    expect(await screen.findByText('Could not load the RPC accounts')).toBeInTheDocument();
    expect(screen.getByLabelText('Application health: Up')).toBeInTheDocument();
  });
});
