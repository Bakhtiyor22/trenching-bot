import { Group, Text } from '@mantine/core';
import type { RpcAccounts } from '../../api/types';
import { Flash } from '../../components/Panels';
import { formatCount } from '../../lib/format';
import { cycleEnd, totalsNote } from './rpcAccounts';

/** The cycle's end date with the days left beside it, so a narrow cell wraps between the two before it breaks either. */
export function CycleEnd({ day, now }: { day: string | null; now: number }) {
  const end = cycleEnd(day, now);
  if (!end) return <>—</>;
  return (
    <Group gap={6} wrap="wrap" component="span">
      <Text span size="sm">
        {end.date}
      </Text>
      {end.when && (
        <Text span size="xs" c="dimmed" style={{ whiteSpace: 'nowrap' }}>
          {end.when}
        </Text>
      )}
    </Group>
  );
}

/**
 * The credits left across all accounts, of their summed limits, with which accounts the sum covers. Credits used are
 * not summed: the accounts' cycles end on different days.
 */
export function CreditsTotal({ data }: { data: RpcAccounts }) {
  const { creditsRemaining, creditsLimit, accountsCounted } = data.totals;
  const note = totalsNote(data);
  return (
    <Group
      gap="xs"
      wrap="wrap"
      align="baseline"
      role="group"
      aria-label="Credits left across all accounts"
    >
      <span className="console-label">Credits left, all accounts</span>
      {accountsCounted === 0 ? (
        <Text size="sm" c="dimmed">
          Not known: no account has a balance read yet
        </Text>
      ) : (
        <>
          <Text span style={{ whiteSpace: 'nowrap' }}>
            <Text span fw={600} ff="monospace">
              <Flash watch={creditsRemaining}>{formatCount(creditsRemaining)}</Flash>
            </Text>
            {creditsLimit > 0 && (
              <Text span size="sm" c="dimmed" ff="monospace">
                {' '}
                / {formatCount(creditsLimit)}
              </Text>
            )}
          </Text>
          {note && (
            <Text span size="xs" c="dimmed">
              · {note}
            </Text>
          )}
        </>
      )}
    </Group>
  );
}
