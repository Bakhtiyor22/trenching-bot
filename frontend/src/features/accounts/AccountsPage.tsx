import {
  Alert,
  Button,
  Card,
  Code,
  Group,
  SimpleGrid,
  Stack,
  Text,
  TextInput,
  type ButtonProps,
} from '@mantine/core';
import { useEffect, useRef, useState, type ReactNode } from 'react';
import {
  useRemoveRpcAccount,
  useRenameRpcAccount,
  useReorderRpcAccounts,
  useSolanaAccounts,
} from '../../api/queries';
import type { RpcAccount, RpcAccounts, RpcBalanceProblem } from '../../api/types';
import { ConfirmDelete } from '../../components/ConfirmDelete';
import { RelativeTime, Timestamp } from '../../components/DisplayValues';
import { IconAlert, IconInfo } from '../../components/Icons';
import { Meter } from '../../components/Meter';
import { Flash, PageHeader, Section } from '../../components/Panels';
import { CodeText } from '../../components/PlainLanguage';
import { QueryView } from '../../components/QueryView';
import { EmptyState } from '../../components/StateViews';
import { StatusChip } from '../../components/StatusChip';
import { formatCount, humanizeCode } from '../../lib/format';
import { LiveCue } from '../captures/CaptureShared';
import { CreditsTotal, CycleEnd } from '../solana/RpcAccountParts';
import { CreditsHoldAlert } from '../solana/RpcCreditsHold';
import {
  accountStateChip,
  activeAccount,
  creditsNote,
  isLowBalance,
  keyHintLabel,
  movedOrder,
  orderedAccounts,
  positionLabel,
} from '../solana/rpcAccounts';
import { useNow } from '../solana/useNow';
import { changeRefusal, NAME_MAX, projectNameError, renameRefusal } from './accountForm';
import { AddAccountForm } from './AddAccountForm';

const NEXT_CHECK = 'It is tried again at the next balance check; there is nothing to do.';
const FAILOVER_STILL_WORKS =
  'The bot still moves to the next account when this one runs out; it only cannot show these credits or warn before they run low.';
const ADD_AGAIN = 'Remove the account and add it again with the right values.';

/** What a balance problem means and what to do about it. */
function balanceProblemHelp(problem: RpcBalanceProblem | string): ReactNode {
  switch (problem) {
    case 'NO_PROJECT_ID':
      return `No Helius project id is stored for this account, so its credits cannot be read. ${ADD_AGAIN} ${FAILOVER_STILL_WORKS}`;
    case 'NO_API_KEY':
      return `This account's endpoint carries no Helius API key (it was imported from another provider), and the balance is read with that key. ${FAILOVER_STILL_WORKS}`;
    case 'INVALID_PROJECT':
      return `Helius says the project id does not belong to this account's key. ${ADD_AGAIN}`;
    case 'AUTHENTICATION':
      return 'Helius refused this account’s key for the balance read. It may have been replaced or deleted in the Helius dashboard: remove the account and add it again with the current key.';
    case 'ADMIN_API_DISABLED':
      return `Helius has not enabled its admin API for this project, so the credits cannot be read here. Read them in the Helius dashboard instead. ${FAILOVER_STILL_WORKS}`;
    case 'RATE_LIMITED':
      return `Helius rate limited the balance read. ${NEXT_CHECK}`;
    case 'UNAVAILABLE':
      return `Helius could not be reached for the balance read. ${NEXT_CHECK}`;
    case 'MALFORMED':
      return 'Helius answered the balance read in a form this version cannot read. If it stays this way the provider may have changed its API: read the credits in the Helius dashboard meanwhile.';
    default:
      return `The balance could not be read: ${humanizeCode(problem).toLowerCase()}.`;
  }
}

function BalanceProblem({ account }: { account: RpcAccount }) {
  if (!account.balanceProblem) return null;
  return (
    <Alert color="orange" variant="light" p="xs" title="The balance could not be read">
      <Stack gap={4}>
        <Text size="sm">{balanceProblemHelp(account.balanceProblem)}</Text>
        <Text size="sm" c="dimmed">
          {account.creditsRemaining == null
            ? 'No balance has been read for this account yet.'
            : 'The credits shown are from the last read that worked.'}
        </Text>
        <CodeText code={account.balanceProblem} />
      </Stack>
    </Alert>
  );
}

/** What the account's state means for capture, in a sentence; nothing for the account in use. */
function StateNote({ account, data }: { account: RpcAccount; data: RpcAccounts }) {
  const active = activeAccount(data);
  switch (account.state) {
    case 'STANDBY':
      return (
        <Text size="sm" c="dimmed">
          {active == null || account.position < active.position
            ? 'Has credits, but is not used until it has been checked as Solana mainnet.'
            : 'Has credits and takes over when the accounts before it run out.'}
        </Text>
      );
    case 'OUT_OF_CREDITS':
      return (
        <Text size="sm" c="dimmed">
          {account.balanceProblem
            ? 'Its balance cannot be read, so it is asked once an hour and is used again as soon as it answers.'
            : 'It is used again on its own once a balance read shows credits, normally after the cycle ends.'}
        </Text>
      );
    case 'WRONG_NETWORK':
      return (
        <Alert
          color="red"
          variant="light"
          p="xs"
          title="Not on Solana mainnet"
          icon={<IconAlert />}
        >
          <Text size="sm">
            This account answers for another network, so it is never used and the bot skips to the
            next account. Remove it, and add a key of a Solana mainnet project instead.
          </Text>
        </Alert>
      );
    case 'UNREADABLE':
      return (
        <Alert
          color="red"
          variant="light"
          p="xs"
          title="Its stored key cannot be read"
          icon={<IconAlert />}
        >
          <Text size="sm">
            The server cannot decrypt this account, usually because its secrets key changed, so it
            is never used. Remove it and add it again with its key.
          </Text>
        </Alert>
      );
    default:
      return null;
  }
}

/** Credits used of the limit, as figures and a meter; orange once what is left is low. */
function UsedCredits({ account }: { account: RpcAccount }) {
  const { creditsUsed: used, creditsLimit: limit, creditsRemaining: remaining } = account;
  const low = remaining === 0 || isLowBalance(remaining, limit);
  return (
    <Stack gap={6}>
      <span className="console-label">Used this cycle</span>
      {used == null ? (
        <Text size="sm" c="dimmed">
          Not known
        </Text>
      ) : (
        <>
          <Text size="sm" ff="monospace">
            {formatCount(used)}
            {limit != null && (
              <Text span inherit c="dimmed">
                {' '}
                of {formatCount(limit)}
              </Text>
            )}
          </Text>
          {limit != null && limit > 0 && (
            <Meter
              label={`${account.projectName}: credits used of the limit`}
              value={used}
              max={limit}
              color={low ? 'var(--console-rejected)' : 'var(--console-info)'}
            />
          )}
        </>
      )}
    </Stack>
  );
}

function CreditsLeft({ account }: { account: RpcAccount }) {
  const note = creditsNote(account);
  return (
    <Stack gap={6}>
      <span className="console-label">Credits left</span>
      {account.creditsRemaining == null ? (
        <Text size="sm" c="dimmed">
          Not known
        </Text>
      ) : (
        <Text fw={600} ff="monospace">
          <Flash watch={account.creditsRemaining}>{formatCount(account.creditsRemaining)}</Flash>
        </Text>
      )}
      {note && (
        <Text size="xs" c="dimmed">
          {note}
        </Text>
      )}
    </Stack>
  );
}

/** The project name, or a form to change it in place; Escape cancels. */
function AccountName({
  account,
  others,
  editing,
  onDone,
}: {
  account: RpcAccount;
  others: string[];
  editing: boolean;
  onDone: () => void;
}) {
  const rename = useRenameRpcAccount();
  const [value, setValue] = useState(account.projectName);
  const [error, setError] = useState<string | null>(null);
  if (!editing) {
    return (
      <Text fw={600} style={{ overflowWrap: 'anywhere' }}>
        {account.projectName}
      </Text>
    );
  }
  const cancel = () => {
    setValue(account.projectName);
    setError(null);
    onDone();
  };
  return (
    <form
      aria-label={`Rename ${account.projectName}`}
      onSubmit={(event) => {
        event.preventDefault();
        const name = value.trim();
        if (name === account.projectName) return cancel();
        const problem = projectNameError(name, others);
        if (problem) return setError(problem);
        rename.mutate(
          { name: account.name, projectName: name },
          {
            onSuccess: () => {
              setError(null);
              onDone();
            },
            onError: (cause) => setError(renameRefusal(cause)),
          },
        );
      }}
    >
      <Group gap="xs" align="flex-start" wrap="wrap">
        <TextInput
          label="Project name"
          value={value}
          autoFocus
          maxLength={NAME_MAX}
          onChange={(event) => setValue(event.currentTarget.value)}
          onKeyDown={(event) => {
            if (event.key === 'Escape') cancel();
          }}
          error={error}
          w={{ base: '100%', xs: 260 }}
        />
        <Group gap="xs" mt={{ base: 0, xs: 25 }}>
          <Button type="submit" size="sm" loading={rename.isPending}>
            Save name
          </Button>
          <Button variant="subtle" size="sm" onClick={cancel}>
            Cancel
          </Button>
        </Group>
      </Group>
    </form>
  );
}

/** What removing the account does, said before it happens. */
function RemoveConsequence({ account, data }: { account: RpcAccount; data: RpcAccounts }) {
  const hint = keyHintLabel(account.keyHint);
  const only = data.accounts.length === 1;
  const inUse = data.active === account.name;
  return (
    <Stack gap="xs">
      <Text size="sm">
        “{account.projectName}”{hint ? ` (${hint})` : ''} is removed from the list and its stored
        key is erased from the server. To use it again, add it again with its key.
      </Text>
      {only ? (
        <Text size="sm" fw={500}>
          It is the only account: capture holds until another account is added.
        </Text>
      ) : inUse ? (
        <Text size="sm" fw={500}>
          It is the account in use: capture moves to the next account with credits at once.
        </Text>
      ) : null}
    </Stack>
  );
}

const SMALL: ButtonProps = { size: 'xs', variant: 'default' };

function AccountItem({
  account,
  data,
  now,
  first,
  last,
  moving,
  onMove,
}: {
  account: RpcAccount;
  data: RpcAccounts;
  now: number;
  first: boolean;
  last: boolean;
  moving: boolean;
  onMove: (step: -1 | 1) => void;
}) {
  const remove = useRemoveRpcAccount();
  const [editing, setEditing] = useState(false);
  const chip = accountStateChip(account.state);
  const hint = keyHintLabel(account.keyHint);
  const others = data.accounts.filter((a) => a.name !== account.name).map((a) => a.projectName);
  const locked = !data.canEdit;
  return (
    <Card withBorder padding="md" component="article" aria-label={account.projectName}>
      <Stack gap="sm">
        <Group justify="space-between" align="flex-start" gap="xs" wrap="wrap">
          <Group gap="sm" align="flex-start" wrap="nowrap" style={{ minWidth: 0, flex: 1 }}>
            <Text
              ff="monospace"
              fw={600}
              c="dimmed"
              aria-label={`Position ${account.position}`}
              style={{ flex: 'none' }}
            >
              {positionLabel(account.position)}
            </Text>
            <Stack gap={0} style={{ minWidth: 0, flex: 1 }}>
              <AccountName
                account={account}
                others={others}
                editing={editing}
                onDone={() => setEditing(false)}
              />
              <Text size="xs" c="dimmed" style={{ overflowWrap: 'anywhere' }}>
                {hint && (
                  <Text span inherit ff="monospace" aria-label={`Key ending ${account.keyHint}`}>
                    {hint}
                  </Text>
                )}
                {hint && ' · '}
                <Text span inherit ff="monospace">
                  {account.host ?? 'no endpoint'}
                </Text>
              </Text>
            </Stack>
          </Group>
          <Stack gap={2} align="flex-end">
            <StatusChip tone={chip.tone} glyph={chip.glyph}>
              {chip.label}
            </StatusChip>
            {!chip.known && <CodeText code={account.state} />}
          </Stack>
        </Group>
        <SimpleGrid cols={{ base: 1, xs: 3 }} spacing="md">
          <UsedCredits account={account} />
          <CreditsLeft account={account} />
          <Stack gap={6}>
            <span className="console-label">Cycle ends</span>
            <CycleEnd day={account.cycleEndsOn} now={now} />
          </Stack>
        </SimpleGrid>
        <Text size="xs" c="dimmed" component="div">
          <Group gap={6} wrap="wrap" component="span">
            <span>Plan {account.plan ?? '—'}</span>
            <span>·</span>
            {account.balanceCheckedAt ? (
              <span>
                Balance checked <RelativeTime iso={account.balanceCheckedAt} size="xs" span />
              </span>
            ) : (
              <span>Balance not read yet</span>
            )}
            {account.outOfCreditsSince && (
              <>
                <span>·</span>
                <span>
                  Out of credits since <Timestamp iso={account.outOfCreditsSince} size="xs" />
                </span>
              </>
            )}
            <span>·</span>
            <span>
              Added <Timestamp iso={account.addedAt} size="xs" />
            </span>
          </Group>
        </Text>
        <StateNote account={account} data={data} />
        <BalanceProblem account={account} />
        <Group gap="xs" wrap="wrap">
          <Button
            {...SMALL}
            data-move={`up:${account.name}`}
            aria-label={`Move ${account.projectName} up`}
            disabled={locked || first}
            aria-busy={moving || undefined}
            onClick={() => onMove(-1)}
          >
            ↑ Move up
          </Button>
          <Button
            {...SMALL}
            data-move={`down:${account.name}`}
            aria-label={`Move ${account.projectName} down`}
            disabled={locked || last}
            aria-busy={moving || undefined}
            onClick={() => onMove(1)}
          >
            ↓ Move down
          </Button>
          <Button
            {...SMALL}
            aria-label={`Rename ${account.projectName}`}
            disabled={locked || editing}
            onClick={() => setEditing(true)}
          >
            Rename
          </Button>
          <ConfirmDelete
            compact
            label="Remove"
            ariaLabel={`Remove ${account.projectName}`}
            confirmLabel="Remove account"
            title={`Remove ${account.projectName}?`}
            disabled={locked}
            onConfirm={() => remove.mutateAsync(account.name)}
            explainError={(error) => (
              <Text size="sm" c="dimmed">
                {changeRefusal(error)}
              </Text>
            )}
          >
            <RemoveConsequence account={account} data={data} />
          </ConfirmDelete>
        </Group>
      </Stack>
    </Card>
  );
}

/** Which account takes the requests now, in a sentence above the list. */
function InUse({ data }: { data: RpcAccounts }) {
  if (data.active == null) return null;
  const active = activeAccount(data);
  if (active == null) return <Text size="sm">Requests go to {data.active}.</Text>;
  return (
    <Text size="sm">
      {active.position === 1
        ? `Requests go to ${active.projectName}, the first account.`
        : `Requests go to ${active.projectName} (${positionLabel(active.position)}) while the accounts before it cannot take them; the first of those to have credits again takes over.`}
    </Text>
  );
}

/** After a move the card is in its new place; keep the keyboard on the same button, or its partner at an end. */
function refocus(name: string, step: -1 | 1) {
  const [same, other] = step < 0 ? ['up', 'down'] : ['down', 'up'];
  const find = (direction: string) =>
    document.querySelector<HTMLButtonElement>(`[data-move="${direction}:${name}"]`);
  const target = find(same);
  (target && !target.disabled ? target : find(other))?.focus();
}

function AccountList({ data }: { data: RpcAccounts }) {
  const now = useNow();
  const reorder = useReorderRpcAccounts();
  const accounts = orderedAccounts(data.accounts);
  // The move whose button gets the focus back once the new order is on screen.
  const focusAfterMove = useRef<{ name: string; step: -1 | 1 } | null>(null);
  const order = accounts.map((account) => account.name).join(',');
  useEffect(() => {
    const moved = focusAfterMove.current;
    if (!moved) return;
    focusAfterMove.current = null;
    refocus(moved.name, moved.step);
  }, [order]);
  if (accounts.length === 0) {
    return (
      <EmptyState
        title="No RPC account yet — add one below"
        description="Capture and the automation need at least one Helius account. With several, the bot moves to the next one when the account in use runs out of credits."
      />
    );
  }
  const move = (name: string, step: -1 | 1) => {
    // One move at a time; the buttons stay enabled so the keyboard focus is not dropped while it is saved.
    if (reorder.isPending) return;
    const names = movedOrder(accounts, name, step);
    if (!names) return;
    focusAfterMove.current = { name, step };
    reorder.mutate(names, {
      onError: () => {
        focusAfterMove.current = null;
      },
    });
  };
  return (
    <Stack gap="md">
      <CreditsTotal data={data} />
      <InUse data={data} />
      {reorder.isError && (
        <Alert color="orange" variant="light" title="The order was not saved" role="alert">
          <Text size="sm">{changeRefusal(reorder.error)}</Text>
        </Alert>
      )}
      <Stack gap="sm">
        {accounts.map((account, index) => (
          <AccountItem
            key={account.name}
            account={account}
            data={data}
            now={now}
            first={index === 0}
            last={index === accounts.length - 1}
            moving={reorder.isPending}
            onMove={(step) => move(account.name, step)}
          />
        ))}
      </Stack>
    </Stack>
  );
}

function ReadOnlyNote() {
  return (
    <Alert color="gray" variant="light" icon={<IconInfo />} title="Accounts cannot be changed here">
      <Text size="sm">
        The server has no <Code>TRENCHING_SECRETS_KEY</Code>, the key that encrypts the stored API
        keys, so accounts can be neither added nor changed. The accounts below are still used. Set
        the variable once on the server and restart the backend to change them.
      </Text>
    </Alert>
  );
}

function AccountsContent({ data }: { data: RpcAccounts }) {
  return (
    <Stack gap="lg">
      {!data.canEdit && <ReadOnlyNote />}
      <CreditsHoldAlert data={data} />
      <Section
        title="Accounts in failover order"
        hint="The bot uses the first account that has credits and is on Solana mainnet, and moves to the next one when it runs out; an earlier account takes over again as soon as it has credits. Credits are read from Helius about every 15 minutes."
      >
        <AccountList data={data} />
      </Section>
      <Section
        title="Add an account"
        hint="A Helius account's project name, project id and API key. The new account goes last; move it up to use it sooner."
      >
        <AddAccountForm data={data} />
      </Section>
    </Stack>
  );
}

/**
 * The Helius accounts the bot reads Solana through: the list in failover order with each one's credits, moving,
 * renaming and removing them, and adding one. A key typed here is checked with Helius, stored encrypted on the
 * server and never shown again.
 */
export function AccountsPage() {
  const accounts = useSolanaAccounts();
  return (
    <>
      <PageHeader
        title="Accounts"
        description="The Helius RPC accounts the bot reads Solana through, in the order it uses them."
        actions={<LiveCue active={accounts.data !== undefined && !accounts.isError} />}
      />
      <QueryView
        query={accounts}
        loadingLabel="Loading RPC accounts…"
        errorTitle="Could not load the RPC accounts"
      >
        {(data) => <AccountsContent data={data} />}
      </QueryView>
    </>
  );
}
