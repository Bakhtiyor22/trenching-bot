import { screen, waitFor } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { describe, expect, it } from 'vitest';
import { createHandlers } from '../../mocks/handlers';
import { server } from '../../mocks/server';
import { renderPage } from '../../test/render';
import { SolanaPage } from './SolanaPage';

describe('SolanaPage', () => {
  it('sends the way to the Accounts page while no RPC account is set up', async () => {
    const { user } = renderPage(<SolanaPage />);
    const alert = (await screen.findByText('No RPC account yet')).closest('[role]');
    expect(alert?.textContent).toMatch(/Add a Helius account on the Accounts page to enable it/);
    expect(screen.getByRole('link', { name: 'Accounts page' })).toHaveAttribute(
      'href',
      '/accounts',
    );
    expect(await screen.findByText('No RPC account yet.')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Check address' })).toBeDisabled();

    await user.click(screen.getByRole('button', { name: 'Run connectivity check' }));
    // The status chip and the check result both read "Not configured".
    await waitFor(() =>
      expect(screen.getAllByText('Not configured', { selector: '.console-chip' })).toHaveLength(2),
    );
    expect(screen.getByText('SOLANA_RPC_URL is not set')).toBeInTheDocument();
  });

  it('runs a connectivity check and an address check when configured', async () => {
    server.use(...createHandlers({ solanaConfigured: true }));
    const { user } = renderPage(<SolanaPage />);
    await screen.findByText('api.devnet.solana.com');

    await user.click(screen.getByRole('button', { name: 'Run connectivity check' }));
    expect(await screen.findByText('182 ms')).toBeInTheDocument();
    expect(screen.getByText('OK')).toBeInTheDocument();
    // The cluster reads in words, with the reported name kept as its code.
    expect(screen.getAllByText('Devnet').length).toBeGreaterThan(0);
    expect(screen.getAllByText('Technical code: devnet').length).toBeGreaterThan(0);

    const input = screen.getByLabelText('Address');
    await user.type(input, 'not-an-address');
    await user.click(screen.getByRole('button', { name: 'Check address' }));
    expect(await screen.findByText('Enter a base58 Solana address (32 bytes)')).toBeInTheDocument();

    await user.clear(input);
    await user.type(input, 'So11111111111111111111111111111111111111112');
    await user.click(screen.getByRole('button', { name: 'Check address' }));
    expect(await screen.findByText('Checked', { selector: '.console-chip' })).toBeInTheDocument();
    expect(screen.getByText('meta.postTokenBalances[].uiTokenAmount.amount')).toBeInTheDocument();
    expect(screen.getAllByText('missing')).toHaveLength(2);
    expect(screen.getAllByText('present')).toHaveLength(6);
  });

  it('keeps the status on screen when a refresh fails', async () => {
    server.use(...createHandlers({ solanaConfigured: true }));
    const { queryClient } = renderPage(<SolanaPage />);
    expect(await screen.findByText('api.devnet.solana.com')).toBeInTheDocument();
    server.use(
      http.get('/api/solana/status', () =>
        HttpResponse.json({ code: 'UNAVAILABLE', message: 'Backend unreachable' }, { status: 503 }),
      ),
    );
    await queryClient.refetchQueries();
    expect(await screen.findByText(/Couldn.t refresh/)).toBeInTheDocument();
    expect(screen.getByText('api.devnet.solana.com')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run connectivity check' })).toBeInTheDocument();
  });

  it('shows a rate-limited check with a countdown', async () => {
    server.use(...createHandlers({ solanaConfigured: true }));
    // Added last, so it takes precedence over the configured check handler.
    server.use(
      http.post('/api/solana/check', () =>
        HttpResponse.json(
          { code: 'PROVIDER_RATE_LIMITED', message: 'Too many requests', retryAfterSeconds: 30 },
          { status: 429 },
        ),
      ),
    );
    const { user } = renderPage(<SolanaPage />);
    await screen.findByText('api.devnet.solana.com');
    await user.click(screen.getByRole('button', { name: 'Run connectivity check' }));
    expect(await screen.findByText('The provider is busy (rate limited)')).toBeInTheDocument();
    expect(screen.getByText(/seconds until you can try again/)).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try now' })).toBeDisabled();
  });

  it('keeps a short line on the accounts with a link to the Accounts page', async () => {
    server.use(...createHandlers({ solanaConfigured: true }));
    renderPage(<SolanaPage />);
    expect(await screen.findByText('4 accounts; requests go to Research.')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the Accounts page' })).toHaveAttribute(
      'href',
      '/accounts',
    );
    const headings = screen.getAllByRole('heading', { level: 3 }).map((h) => h.textContent);
    expect(headings).toEqual(['RPC accounts', 'RPC status', 'Address check']);
    // The accounts themselves are not repeated here.
    expect(screen.queryByRole('article')).not.toBeInTheDocument();
  });

  it('shows the hold above the link while no account can take requests', async () => {
    server.use(...createHandlers({ solanaConfigured: true, rpcAccounts: 'all-out' }));
    renderPage(<SolanaPage />);
    expect(
      await screen.findByText('Capture is held until an account has credits again'),
    ).toBeInTheDocument();
    expect(screen.getByText('3 accounts; none can take requests now.')).toBeInTheDocument();
  });

  it('keeps the connectivity checks usable when the accounts cannot be loaded', async () => {
    server.use(...createHandlers({ solanaConfigured: true }));
    server.use(
      http.get('/api/solana/accounts', () =>
        HttpResponse.json({ code: 'UNAVAILABLE', message: 'Backend unreachable' }, { status: 503 }),
      ),
    );
    renderPage(<SolanaPage />);
    expect(await screen.findByText('api.devnet.solana.com')).toBeInTheDocument();
    expect(screen.getByRole('link', { name: 'Open the Accounts page' })).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Run connectivity check' })).toBeEnabled();
  });
});
