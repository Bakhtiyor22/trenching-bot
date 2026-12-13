import { screen, waitFor, within } from '@testing-library/react';
import { http, HttpResponse } from 'msw';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { queryKeys } from '../../api/queries';
import { createHandlers } from '../../mocks/handlers';
import {
  MOCK_MISMATCHED_PROJECT,
  MOCK_REFUSED_KEY,
  MOCK_UNREACHABLE_KEY,
} from '../../mocks/rpcAccountHandlers';
import type { RpcAccountScenario } from '../../mocks/rpcAccountFixtures';
import { server } from '../../mocks/server';
import { renderPage } from '../../test/render';
import { AccountsPage } from './AccountsPage';

/** Sunday 22 Nov 2026: the fixtures' cycles then end on 30 Nov (#1), 7 Dec (#2), 14 Dec (#3) and 21 Dec (#4). */
const NOW = new Date('2026-11-22T09:30:00Z');
const HOLD = 'Capture is held until an account has credits again';
/** A made-up key in the accepted shape; it ends in "WXYZ". */
const NEW_KEY = 'test-key-0123456789WXYZ';

// Only `Date` is faked, so "in 8 days" and the fixtures' relative times are the same on every run.
beforeEach(() => {
  vi.useFakeTimers({ toFake: ['Date'] });
  vi.setSystemTime(NOW);
});
afterEach(() => {
  vi.useRealTimers();
});

function renderAccounts(scenario: RpcAccountScenario = 'mixed') {
  server.use(...createHandlers({ solanaConfigured: true, rpcAccounts: scenario }));
  return renderPage(<AccountsPage />, { path: '/accounts', url: '/accounts' });
}

const card = (name: string) => screen.findByRole('article', { name });
const cardNames = () =>
  screen.getAllByRole('article').map((article) => article.getAttribute('aria-label'));
const chip = (scope: HTMLElement, label: string) =>
  within(scope).getByText(label, { selector: '.console-chip' });
/** The text of a paragraph split by inner spans, matched whole. */
const wholeText = (text: string) => (_: string, element: Element | null) =>
  element?.tagName === 'P' && element.textContent === text;
/** The error or description shown with an input. */
const fieldWrapper = (input: HTMLElement) =>
  input.closest<HTMLElement>('.mantine-InputWrapper-root') ?? input;
const addForm = () => screen.getByRole('form', { name: 'Add an RPC account' });
const field = (label: RegExp) => within(addForm()).getByLabelText(label);

async function fillAdd(
  user: ReturnType<typeof renderPage>['user'],
  values: { name: string; projectId: string; apiKey: string },
) {
  await user.type(field(/^Project name/), values.name);
  await user.type(field(/^Project id/), values.projectId);
  await user.type(field(/^API key/), values.apiKey);
}

describe('Accounts page', () => {
  it('lists the accounts in failover order with key hint, state, credits and cycle end', async () => {
    renderAccounts();
    const research = await card('Research');
    expect(cardNames()).toEqual(['Trenching main', 'Research', 'Devnet test', 'Spare']);
    expect(within(research).getByLabelText('Position 2')).toHaveTextContent('#2');
    expect(within(research).getByText('…c3d4')).toBeInTheDocument();
    expect(chip(research, 'In use')).toHaveAttribute('data-tone', 'success');
    expect(within(research).getByText(wholeText('587,700 of 1,000,000'))).toBeInTheDocument();
    expect(
      within(research).getByRole('meter', { name: 'Research: credits used of the limit' }),
    ).toHaveAttribute('aria-valuenow', '587700');
    expect(within(research).getByText('412,300')).toBeInTheDocument();
    expect(within(research).getByText('41.2% left')).toBeInTheDocument();
    expect(within(research).getByText('7 Dec 2026 (UTC)')).toBeInTheDocument();
    expect(within(research).getByText('in 15 days')).toBeInTheDocument();
    expect(
      screen.getByText(
        'Requests go to Research (#2) while the accounts before it cannot take them; the first of those to have credits again takes over.',
      ),
    ).toBeInTheDocument();
    const total = screen.getByRole('group', { name: 'Credits left across all accounts' });
    expect(within(total).getByText('1,286,412')).toBeInTheDocument();

    // An imported account shows no key hint, and one on another network says it is never used.
    const devnet = await card('Devnet test');
    expect(within(devnet).queryByText(/^…/)).not.toBeInTheDocument();
    expect(chip(devnet, 'Wrong network')).toBeInTheDocument();
    expect(within(devnet).getByText(/so it is never used/)).toBeInTheDocument();
    expect(screen.queryByText(HOLD)).not.toBeInTheDocument();
  });

  it('never shows an endpoint, a key or a project id', async () => {
    const { container } = renderAccounts();
    await card('Research');
    expect(container.textContent).not.toMatch(/https?:\/\/|api-key=/);
  });

  it('moves an account down and keeps the keyboard on the same button', async () => {
    const { user } = renderAccounts();
    await card('Trenching main');
    expect(screen.getByRole('button', { name: 'Move Trenching main up' })).toBeDisabled();
    expect(screen.getByRole('button', { name: 'Move Spare down' })).toBeDisabled();
    await user.click(screen.getByRole('button', { name: 'Move Trenching main down' }));
    await waitFor(() =>
      expect(cardNames()).toEqual(['Research', 'Trenching main', 'Devnet test', 'Spare']),
    );
    expect(within(await card('Trenching main')).getByLabelText('Position 2')).toBeInTheDocument();
    await waitFor(() =>
      expect(screen.getByRole('button', { name: 'Move Trenching main down' })).toHaveFocus(),
    );
  });

  it('says when an order no longer matches the accounts', async () => {
    server.use(...createHandlers({ solanaConfigured: true, rpcAccounts: 'mixed' }));
    server.use(
      http.put('/api/solana/accounts/order', () =>
        HttpResponse.json(
          { code: 'ACCOUNT_ORDER_MISMATCH', message: 'mismatch', fields: {} },
          { status: 409 },
        ),
      ),
    );
    const { user } = renderPage(<AccountsPage />);
    await card('Spare');
    await user.click(screen.getByRole('button', { name: 'Move Spare up' }));
    expect(await screen.findByText('The order was not saved')).toBeInTheDocument();
    expect(screen.getByText(/The accounts changed meanwhile/)).toBeInTheDocument();
  });

  it('renames an account in place, and refuses a name another account has', async () => {
    const { user } = renderAccounts();
    await user.click(await screen.findByRole('button', { name: 'Rename Research' }));
    const form = screen.getByRole('form', { name: 'Rename Research' });
    const input = within(form).getByLabelText(/^Project name/);
    await user.clear(input);
    await user.type(input, 'spare');
    await user.click(within(form).getByRole('button', { name: 'Save name' }));
    expect(within(form).getByText(/Another account already has this name/)).toBeInTheDocument();

    await user.clear(input);
    await user.type(input, 'Research lab');
    await user.click(within(form).getByRole('button', { name: 'Save name' }));
    const renamed = await card('Research lab');
    expect(chip(renamed, 'In use')).toBeInTheDocument();
    expect(screen.queryByRole('form', { name: /^Rename Research$/ })).not.toBeInTheDocument();
  });

  it('cancels a rename with Escape', async () => {
    const { user } = renderAccounts();
    await user.click(await screen.findByRole('button', { name: 'Rename Spare' }));
    const input = within(screen.getByRole('form', { name: 'Rename Spare' })).getByLabelText(
      /^Project name/,
    );
    await user.type(input, ' two{Escape}');
    expect(screen.queryByRole('form', { name: 'Rename Spare' })).not.toBeInTheDocument();
    expect(await card('Spare')).toBeInTheDocument();
  });

  it('confirms removing the account in use, naming it, and capture moves on', async () => {
    const { user } = renderAccounts();
    const research = await card('Research');
    await user.click(within(research).getByRole('button', { name: 'Remove Research' }));
    const dialog = await screen.findByRole('dialog', { name: 'Remove Research?' });
    expect(within(dialog).getByText(/“Research” \(…c3d4\) is removed from the list/)).toBeVisible();
    expect(
      within(dialog).getByText(
        'It is the account in use: capture moves to the next account with credits at once.',
      ),
    ).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Remove account' }));
    await waitFor(() => expect(cardNames()).toEqual(['Trenching main', 'Devnet test', 'Spare']));
    expect(chip(await card('Spare'), 'In use')).toBeInTheDocument();
  });

  it('says removing the only account holds capture, then shows the empty list', async () => {
    const { user } = renderAccounts('single');
    const only = await card('Trenching main');
    await user.click(within(only).getByRole('button', { name: 'Remove Trenching main' }));
    const dialog = await screen.findByRole('dialog', { name: 'Remove Trenching main?' });
    expect(
      within(dialog).getByText(
        'It is the only account: capture holds until another account is added.',
      ),
    ).toBeInTheDocument();
    await user.click(within(dialog).getByRole('button', { name: 'Remove account' }));
    expect(await screen.findByText('No RPC account yet — add one below')).toBeInTheDocument();
  });

  it('adds an account last, clears the key at once and keeps it out of storage, the URL and the caches', async () => {
    const { user, queryClient, router } = renderAccounts();
    await card('Spare');
    await fillAdd(user, { name: 'Night shift', projectId: 'proj-night', apiKey: NEW_KEY });
    await user.click(within(addForm()).getByRole('button', { name: 'Add account' }));
    expect(field(/^API key/)).toHaveValue('');

    const added = await card('Night shift');
    expect(cardNames()).toEqual([
      'Trenching main',
      'Research',
      'Devnet test',
      'Spare',
      'Night shift',
    ]);
    expect(within(added).getByText('…WXYZ')).toBeInTheDocument();
    expect(within(added).getByLabelText('Position 5')).toBeInTheDocument();
    expect(await screen.findByRole('status')).toHaveTextContent(
      'Night shift was added as #5, key …WXYZ.',
    );
    expect(field(/^Project name/)).toHaveValue('');
    expect(field(/^Project id/)).toHaveValue('');

    const stored = JSON.stringify({ ...window.localStorage, ...window.sessionStorage });
    expect(stored).not.toContain(NEW_KEY);
    expect(router.state.location.pathname + router.state.location.search).not.toContain(NEW_KEY);
    expect(
      JSON.stringify(
        queryClient
          .getQueryCache()
          .getAll()
          .map((q) => q.state),
      ),
    ).not.toContain(NEW_KEY);
    await waitFor(() =>
      expect(
        JSON.stringify(
          queryClient
            .getMutationCache()
            .getAll()
            .map((m) => m.state.variables),
        ),
      ).not.toContain(NEW_KEY),
    );
    expect(document.body.textContent).not.toContain(NEW_KEY);
  });

  it('shows a refused key next to the key field, keeps the name and saves nothing', async () => {
    const { user, queryClient } = renderAccounts();
    await card('Spare');
    await fillAdd(user, { name: 'Night shift', projectId: 'proj-night', apiKey: MOCK_REFUSED_KEY });
    await user.click(within(addForm()).getByRole('button', { name: 'Add account' }));
    expect(await within(addForm()).findByText(/Helius refused this API key/)).toBeInTheDocument();
    expect(fieldWrapper(field(/^API key/))).toHaveTextContent(/Helius refused this API key/);
    expect(field(/^API key/)).toHaveValue('');
    expect(field(/^Project name/)).toHaveValue('Night shift');
    await waitFor(() =>
      expect(queryClient.isFetching({ queryKey: queryKeys.solanaAccounts })).toBe(0),
    );
    expect(cardNames()).toHaveLength(4);
  });

  it('shows a project id of another key next to the project id field', async () => {
    const { user } = renderAccounts();
    await card('Spare');
    await fillAdd(user, {
      name: 'Night shift',
      projectId: MOCK_MISMATCHED_PROJECT,
      apiKey: NEW_KEY,
    });
    await user.click(within(addForm()).getByRole('button', { name: 'Add account' }));
    expect(
      await within(addForm()).findByText(/does not belong to the account of this API key/),
    ).toBeInTheDocument();
    expect(fieldWrapper(field(/^Project id/))).toHaveTextContent(/does not belong to the account/);
  });

  it('says above the form when Helius could not be reached', async () => {
    const { user } = renderAccounts();
    await card('Spare');
    await fillAdd(user, {
      name: 'Night shift',
      projectId: 'proj-night',
      apiKey: MOCK_UNREACHABLE_KEY,
    });
    await user.click(within(addForm()).getByRole('button', { name: 'Add account' }));
    const alert = await within(addForm()).findByRole('alert');
    expect(alert).toHaveTextContent('The account was not added');
    expect(alert).toHaveTextContent(/could not be reached to check the key. Nothing was saved/);
  });

  it('says changes need a local browser when the backend refuses a remote one', async () => {
    server.use(...createHandlers({ solanaConfigured: true, rpcAccounts: 'mixed' }));
    server.use(
      http.post('/api/solana/accounts', () =>
        HttpResponse.json(
          { code: 'LOCAL_ACCESS_REQUIRED', message: 'local only', fields: {} },
          { status: 403 },
        ),
      ),
    );
    const { user } = renderPage(<AccountsPage />);
    await card('Spare');
    await fillAdd(user, { name: 'Night shift', projectId: 'proj-night', apiKey: NEW_KEY });
    await user.click(within(addForm()).getByRole('button', { name: 'Add account' }));
    expect(await within(addForm()).findByRole('alert')).toHaveTextContent(
      /from a browser on the server or through its SSH tunnel/,
    );
  });

  it('catches a malformed key before sending it, and keeps it for the correction', async () => {
    let posts = 0;
    server.use(...createHandlers({ solanaConfigured: true, rpcAccounts: 'mixed' }));
    server.use(
      http.post('/api/solana/accounts', () => {
        posts += 1;
        return new HttpResponse(null, { status: 500 });
      }),
    );
    const { user } = renderPage(<AccountsPage />);
    await card('Spare');
    await fillAdd(user, { name: 'research', projectId: 'proj', apiKey: 'too-short' });
    await user.click(within(addForm()).getByRole('button', { name: 'Add account' }));
    expect(within(addForm()).getByText('An API key is 16 to 128 characters long.')).toBeVisible();
    expect(within(addForm()).getByText(/Another account already has this name/)).toBeVisible();
    expect(field(/^API key/)).toHaveValue('too-short');
    expect(posts).toBe(0);
  });

  it('disables every change and names the missing secrets key when the server cannot store keys', async () => {
    renderAccounts('read-only');
    await card('Research');
    expect(screen.getByText('Accounts cannot be changed here')).toBeInTheDocument();
    expect(screen.getAllByText('TRENCHING_SECRETS_KEY').length).toBeGreaterThan(0);
    for (const button of screen.getAllByRole('button', { name: /^(Move|Rename|Remove) / }))
      expect(button).toBeDisabled();
    expect(field(/^Project name/)).toBeDisabled();
    expect(field(/^API key/)).toBeDisabled();
    expect(within(addForm()).getByRole('button', { name: 'Add account' })).toBeDisabled();
  });

  it('disables adding at the limit of twenty accounts', async () => {
    renderAccounts('full');
    await card('Reserve');
    expect(screen.getAllByRole('article')).toHaveLength(20);
    expect(
      within(addForm()).getByText(/There are 20 accounts, the most the bot keeps/),
    ).toBeInTheDocument();
    expect(within(addForm()).getByRole('button', { name: 'Add account' })).toBeDisabled();
  });

  it('shows an account whose key cannot be read and says what to do', async () => {
    renderAccounts('unreadable');
    const research = await card('Research');
    expect(chip(research, 'Unreadable')).toHaveAttribute('data-tone', 'failure');
    expect(within(research).getByText('Its stored key cannot be read')).toBeInTheDocument();
    expect(within(research).getByText(/Remove it and add it again/)).toBeInTheDocument();
  });

  it('says capture is held when no account can take requests', async () => {
    renderAccounts('all-out');
    expect(await screen.findByText(HOLD)).toBeInTheDocument();
    expect(screen.queryByText(/Requests go to/)).not.toBeInTheDocument();
  });

  it('explains a balance that could not be read without naming a server variable', async () => {
    const { container } = renderAccounts('balance-problem');
    const main = await card('Trenching main');
    expect(within(main).getByText(/No Helius project id is stored/)).toBeInTheDocument();
    expect(within(main).getByText('Technical code: NO_PROJECT_ID')).toBeInTheDocument();
    expect(within(await card('Research')).getByText(/rate limited/)).toBeInTheDocument();
    expect(container.textContent).not.toMatch(/SOLANA_RPC_URL|HELIUS_PROJECT/);
  });

  it('invites adding the first account when there is none', async () => {
    renderAccounts('unconfigured');
    expect(await screen.findByText('No RPC account yet — add one below')).toBeInTheDocument();
    expect(screen.queryByRole('article')).not.toBeInTheDocument();
    expect(within(addForm()).getByRole('button', { name: 'Add account' })).toBeEnabled();
    expect(screen.queryByText(HOLD)).not.toBeInTheDocument();
  });

  it('shows the error state with a retry when the accounts never loaded', async () => {
    server.use(
      http.get('/api/solana/accounts', () =>
        HttpResponse.json({ code: 'UNAVAILABLE', message: 'Backend unreachable' }, { status: 503 }),
      ),
    );
    renderPage(<AccountsPage />);
    expect(await screen.findByText('Could not load the RPC accounts')).toBeInTheDocument();
    expect(screen.getByRole('button', { name: 'Try again' })).toBeInTheDocument();
  });
});
