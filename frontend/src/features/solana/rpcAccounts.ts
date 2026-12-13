import type { RpcAccount, RpcAccounts } from '../../api/types';
import type { StatusTone } from '../../components/StatusChip';
import { formatCount, formatDay, humanizeCode } from '../../lib/format';

/**
 * At or below this share of the limit the credits read as low. The backend's own threshold
 * (`trenching.solana.usage.low-balance-percent`, default 10) is not in the response, so this mirrors its default.
 */
export const LOW_BALANCE_PERCENT = 10;

const DAY_MS = 86_400_000;

/** The most accounts the backend stores. */
export const MAX_ACCOUNTS = 20;

/** "#3": an account's place in the failover order. */
export function positionLabel(position: number): string {
  return `#${position}`;
}

/** "…a1b2", the last characters of the account's API key; null when there is none to show (an imported endpoint). */
export function keyHintLabel(keyHint: string | null | undefined): string | null {
  return keyHint ? `…${keyHint}` : null;
}

export interface AccountStateChip {
  label: string;
  tone: StatusTone;
  glyph: string;
  /** False for a state this version has no words for; its code is then shown beside the chip. */
  known: boolean;
}

const STATE_CHIPS: Record<string, Omit<AccountStateChip, 'known'>> = {
  ACTIVE: { label: 'In use', tone: 'success', glyph: '✓' },
  STANDBY: { label: 'Standby', tone: 'neutral', glyph: '◷' },
  OUT_OF_CREDITS: { label: 'Out of credits', tone: 'attention', glyph: '▲' },
  WRONG_NETWORK: { label: 'Wrong network', tone: 'failure', glyph: '✕' },
  UNREADABLE: { label: 'Unreadable', tone: 'failure', glyph: '✕' },
};

/** An account state as a chip: in use is the only green one, out of credits needs attention, a wrong network fails. */
export function accountStateChip(state: string): AccountStateChip {
  const chip = STATE_CHIPS[state];
  return chip
    ? { ...chip, known: true }
    : { label: humanizeCode(state), tone: 'neutral', glyph: '–', known: false };
}

/** The accounts by position, the order the bot uses them in, whatever order they arrived in. */
export function orderedAccounts(accounts: RpcAccount[]): RpcAccount[] {
  return [...accounts].sort((a, b) => a.position - b.position);
}

/** The names in the order after moving `name` one place up (-1) or down (+1); null when it cannot move that way. */
export function movedOrder(accounts: RpcAccount[], name: string, step: -1 | 1): string[] | null {
  const names = orderedAccounts(accounts).map((account) => account.name);
  const from = names.indexOf(name);
  const to = from + step;
  if (from < 0 || to < 0 || to >= names.length) return null;
  names.splice(to, 0, ...names.splice(from, 1));
  return names;
}

/** The account that takes the requests now; null while none does or when `active` names none of the accounts. */
export function activeAccount(data: RpcAccounts): RpcAccount | null {
  return data.accounts.find((account) => account.name === data.active) ?? null;
}

/**
 * Whether capture is held for credits: no account can take requests although at least one is configured. With no
 * account configured at all the RPC is simply not set up, which is not a hold.
 */
export function isCaptureHeld(data: RpcAccounts): boolean {
  return data.active == null && data.accounts.length > 0;
}

/**
 * Whether an account has credits but is not used yet. With no active account that is an account still waiting for
 * its one-time mainnet check (an imported one): the backend offers it only once that check has passed.
 */
export function awaitsNetworkCheck(data: RpcAccounts): boolean {
  return data.active == null && data.accounts.some((account) => account.state === 'STANDBY');
}

/**
 * Which accounts the credits total covers: "all 4 accounts", or "2 of 4 accounts; not counted: 1 on the wrong network,
 * 1 without a balance read" (the backend's totals rule). Null with no account.
 */
export function totalsNote(data: RpcAccounts): string | null {
  const configured = data.accounts.length;
  if (configured === 0) return null;
  const counted = data.totals.accountsCounted;
  const head =
    counted === configured
      ? configured === 1
        ? 'one account'
        : `all ${formatCount(configured)} accounts`
      : `${formatCount(counted)} of ${formatCount(configured)} accounts`;
  if (counted === configured) return head;
  const wrongNetwork = data.accounts.filter((a) => a.state === 'WRONG_NETWORK').length;
  const unreadable = data.accounts.filter((a) => a.state === 'UNREADABLE').length;
  const unread = data.accounts.filter(
    (a) => a.state !== 'WRONG_NETWORK' && a.state !== 'UNREADABLE' && a.creditsRemaining == null,
  ).length;
  const left = [
    wrongNetwork > 0 ? `${formatCount(wrongNetwork)} on the wrong network` : null,
    unreadable > 0 ? `${formatCount(unreadable)} unreadable` : null,
    unread > 0 ? `${formatCount(unread)} without a balance read` : null,
  ].filter(Boolean);
  return left.length > 0 ? `${head}; not counted: ${left.join(', ')}` : head;
}

/** Credits left as a share of the limit, 0 to 1; null without both figures or without a limit. */
export function creditsShare(
  remaining: number | null | undefined,
  limit: number | null | undefined,
): number | null {
  if (remaining == null || limit == null || !(limit > 0)) return null;
  return Math.max(0, Math.min(1, remaining / limit));
}

/** `remaining * 100 < limit * LOW_BALANCE_PERCENT`, the backend's own rule; an account without a limit is never low. */
export function isLowBalance(
  remaining: number | null | undefined,
  limit: number | null | undefined,
): boolean {
  if (remaining == null || limit == null || !(limit > 0)) return false;
  return remaining * 100 < limit * LOW_BALANCE_PERCENT;
}

/** "41.2% left", "100% left", or "under 0.1% left" for a share too small to show in one decimal. */
function shareLeftText(share: number): string {
  const percent = Number((share * 100).toFixed(1));
  return percent > 0 ? `${percent}% left` : 'under 0.1% left';
}

/**
 * The line under the credits left: the share of the limit, and a low mark in words. An account with nothing left says
 * nothing more: the figure and the chip already say it is empty.
 */
export function creditsNote(
  account: Pick<RpcAccount, 'creditsRemaining' | 'creditsLimit'>,
): string {
  const { creditsRemaining: remaining, creditsLimit: limit } = account;
  const parts: string[] = [];
  const share = creditsShare(remaining, limit);
  if (remaining != null && limit != null && limit > 0 && remaining > limit)
    parts.push('more than the plan limit: prepaid credits count too');
  else if (share != null && share > 0) parts.push(shareLeftText(share));
  if (remaining !== 0 && isLowBalance(remaining, limit))
    parts.push(`low: under ${LOW_BALANCE_PERCENT}%`);
  return parts.join(' · ');
}

/** Whole days from the UTC day of `now` to the UTC date `day`; null for a value that is not a real date. */
export function daysUntil(day: string, now: number): number | null {
  const match = /^(\d{4})-(\d{2})-(\d{2})$/.exec(day);
  if (!match) return null;
  const end = Date.UTC(Number(match[1]), Number(match[2]) - 1, Number(match[3]));
  if (new Date(end).toISOString().slice(0, 10) !== day) return null;
  return Math.round((end - Math.floor(now / DAY_MS) * DAY_MS) / DAY_MS);
}

/**
 * When the billing cycle ends and the credits are renewed: the UTC date, and how far away it is in whole days
 * (null for a date that is not a real one). Null without a date.
 */
export function cycleEnd(
  day: string | null | undefined,
  now: number,
): { date: string; when: string | null } | null {
  if (!day) return null;
  const days = daysUntil(day, now);
  const date = `${formatDay(day)} (UTC)`;
  if (days == null) return { date, when: null };
  if (days === 0) return { date, when: 'today' };
  const count = `${Math.abs(days)} ${Math.abs(days) === 1 ? 'day' : 'days'}`;
  return { date, when: days > 0 ? `in ${count}` : `${count} ago` };
}

/** "30 Nov 2026 (UTC) · in 8 days", or a dash without a date. */
export function cycleEndText(day: string | null | undefined, now: number): string {
  const end = cycleEnd(day, now);
  if (!end) return '—';
  return end.when ? `${end.date} · ${end.when}` : end.date;
}
