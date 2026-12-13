import { describe, expect, it } from 'vitest';
import { rpcAccountsFixture } from '../../mocks/rpcAccountFixtures';
import {
  accountStateChip,
  activeAccount,
  awaitsNetworkCheck,
  creditsNote,
  creditsShare,
  cycleEnd,
  cycleEndText,
  daysUntil,
  isCaptureHeld,
  isLowBalance,
  keyHintLabel,
  movedOrder,
  orderedAccounts,
  positionLabel,
  totalsNote,
} from './rpcAccounts';

const NOW = Date.parse('2026-11-22T09:30:00Z');

describe('RPC account model', () => {
  it('labels a position and a key hint, and shows no hint when there is none', () => {
    expect(positionLabel(3)).toBe('#3');
    expect(keyHintLabel('a1b2')).toBe('…a1b2');
    expect(keyHintLabel('')).toBeNull();
    expect(keyHintLabel(null)).toBeNull();
  });

  it('moves an account one place up or down, and not past either end', () => {
    const { accounts } = rpcAccountsFixture('mixed', NOW);
    expect(movedOrder(accounts, 'account-5', -1)).toEqual([
      'account-1',
      'account-5',
      'account-2',
      'account-3',
    ]);
    expect(movedOrder(accounts, 'account-1', 1)).toEqual([
      'account-2',
      'account-1',
      'account-5',
      'account-3',
    ]);
    expect(movedOrder(accounts, 'account-1', -1)).toBeNull();
    expect(movedOrder(accounts, 'account-3', 1)).toBeNull();
    expect(movedOrder(accounts, 'account-9', 1)).toBeNull();
  });

  it('gives every state a word, a glyph and a tone, and says when a state is unknown', () => {
    expect(accountStateChip('ACTIVE')).toEqual({
      label: 'In use',
      tone: 'success',
      glyph: '✓',
      known: true,
    });
    expect(accountStateChip('STANDBY')).toMatchObject({ label: 'Standby', tone: 'neutral' });
    expect(accountStateChip('OUT_OF_CREDITS')).toMatchObject({
      label: 'Out of credits',
      tone: 'attention',
      glyph: '▲',
    });
    expect(accountStateChip('WRONG_NETWORK')).toMatchObject({
      label: 'Wrong network',
      tone: 'failure',
      glyph: '✕',
    });
    expect(accountStateChip('UNREADABLE')).toMatchObject({ label: 'Unreadable', tone: 'failure' });
    // The two-account version's state is gone; an old answer reads as an unknown state, with its code.
    expect(accountStateChip('NOT_CONFIGURED')).toMatchObject({ known: false });
    expect(accountStateChip('SOMETHING_NEW')).toEqual({
      label: 'Something new',
      tone: 'neutral',
      glyph: '–',
      known: false,
    });
  });

  it('orders the accounts by position whatever order they arrive in, and finds the one in use', () => {
    const data = rpcAccountsFixture('mixed', NOW);
    // Ids are never reused, so a name says nothing about the order.
    expect(orderedAccounts([...data.accounts].reverse()).map((a) => a.name)).toEqual([
      'account-1',
      'account-2',
      'account-5',
      'account-3',
    ]);
    expect(activeAccount(data)?.position).toBe(2);
    expect(activeAccount(rpcAccountsFixture('all-out', NOW))).toBeNull();
    expect(activeAccount({ ...data, active: 'account-9' })).toBeNull();
  });

  it('holds capture only while an account is configured and none is active', () => {
    expect(isCaptureHeld(rpcAccountsFixture('healthy', NOW))).toBe(false);
    expect(isCaptureHeld(rpcAccountsFixture('mixed', NOW))).toBe(false);
    expect(isCaptureHeld(rpcAccountsFixture('all-out', NOW))).toBe(true);
    expect(isCaptureHeld(rpcAccountsFixture('awaiting-check', NOW))).toBe(true);
    // No RPC at all is a setup state, not a hold for credits.
    expect(isCaptureHeld(rpcAccountsFixture('unconfigured', NOW))).toBe(false);
  });

  it('tells an account waiting for its mainnet check from accounts that are out of credits', () => {
    expect(awaitsNetworkCheck(rpcAccountsFixture('awaiting-check', NOW))).toBe(true);
    expect(awaitsNetworkCheck(rpcAccountsFixture('all-out', NOW))).toBe(false);
    // A standby account behind the active one is simply waiting its turn.
    expect(awaitsNetworkCheck(rpcAccountsFixture('mixed', NOW))).toBe(false);
  });

  it('says which accounts the credits total covers', () => {
    expect(totalsNote(rpcAccountsFixture('healthy', NOW))).toBe('all 2 accounts');
    expect(totalsNote(rpcAccountsFixture('single', NOW))).toBe('one account');
    expect(totalsNote(rpcAccountsFixture('mixed', NOW))).toBe(
      '3 of 4 accounts; not counted: 1 on the wrong network',
    );
    expect(totalsNote(rpcAccountsFixture('balance-problem', NOW))).toBe(
      '2 of 3 accounts; not counted: 1 without a balance read',
    );
    expect(totalsNote(rpcAccountsFixture('unreadable', NOW))).toBe(
      '1 of 2 accounts; not counted: 1 unreadable',
    );
    expect(totalsNote(rpcAccountsFixture('unconfigured', NOW))).toBeNull();
  });

  it('reads the share of credits left and clamps it', () => {
    expect(creditsShare(412_300, 1_000_000)).toBeCloseTo(0.4123);
    expect(creditsShare(0, 1_000_000)).toBe(0);
    expect(creditsShare(1_200_000, 1_000_000)).toBe(1);
    expect(creditsShare(null, 1_000_000)).toBeNull();
    expect(creditsShare(10, 0)).toBeNull();
  });

  it('marks a balance low by the backend rule: strictly under ten percent of a limit', () => {
    expect(isLowBalance(99_999, 1_000_000)).toBe(true);
    expect(isLowBalance(100_000, 1_000_000)).toBe(false);
    expect(isLowBalance(0, 1_000_000)).toBe(true);
    expect(isLowBalance(5, 0)).toBe(false);
    expect(isLowBalance(null, 1_000_000)).toBe(false);
  });

  it('writes the note under the credits left', () => {
    expect(creditsNote({ creditsRemaining: 412_300, creditsLimit: 1_000_000 })).toBe('41.2% left');
    expect(creditsNote({ creditsRemaining: 62_480, creditsLimit: 1_000_000 })).toBe(
      '6.2% left · low: under 10%',
    );
    expect(creditsNote({ creditsRemaining: 1_250_000, creditsLimit: 1_000_000 })).toBe(
      'more than the plan limit: prepaid credits count too',
    );
    expect(creditsNote({ creditsRemaining: null, creditsLimit: null })).toBe('');
    // A whole share has no decimal, and one too small for a decimal is not rounded to nothing.
    expect(creditsNote({ creditsRemaining: 1_000_000, creditsLimit: 1_000_000 })).toBe('100% left');
    expect(creditsNote({ creditsRemaining: 300, creditsLimit: 1_000_000 })).toBe(
      'under 0.1% left · low: under 10%',
    );
    // An empty account says nothing more: the figure and the chip already say it is empty.
    expect(creditsNote({ creditsRemaining: 0, creditsLimit: 1_000_000 })).toBe('');
  });

  it('counts whole UTC days to the cycle end and refuses a date that does not exist', () => {
    expect(daysUntil('2026-11-30', NOW)).toBe(8);
    expect(daysUntil('2026-11-22', NOW)).toBe(0);
    expect(daysUntil('2026-11-21', NOW)).toBe(-1);
    expect(daysUntil('2026-02-31', NOW)).toBeNull();
    expect(daysUntil('soon', NOW)).toBeNull();
  });

  it('says when the cycle ends as a UTC date with the days left', () => {
    expect(cycleEndText('2026-11-30', NOW)).toBe('30 Nov 2026 (UTC) · in 8 days');
    expect(cycleEndText('2026-11-23', NOW)).toBe('23 Nov 2026 (UTC) · in 1 day');
    expect(cycleEndText('2026-11-22', NOW)).toBe('22 Nov 2026 (UTC) · today');
    expect(cycleEndText('2026-11-20', NOW)).toBe('20 Nov 2026 (UTC) · 2 days ago');
    expect(cycleEndText(null, NOW)).toBe('—');
    expect(cycleEndText('2026-02-31', NOW)).toBe('2026-02-31 (UTC)');
    expect(cycleEnd('2026-11-30', NOW)).toEqual({ date: '30 Nov 2026 (UTC)', when: 'in 8 days' });
    expect(cycleEnd(null, NOW)).toBeNull();
  });
});
