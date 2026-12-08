import { Button, CloseButton, Group, Modal, Stack, Text, Tooltip } from '@mantine/core';
import { notifications } from '@mantine/notifications';
import { useState } from 'react';
import {
  useSwitchVariation,
  type AutomationVariation,
  type VariationSwitch as SwitchDirection,
} from '../../api/automation';
import { ApiError } from '../../api/client';
import { CodeText } from '../../components/PlainLanguage';
import { variationSwitchErrorText } from './automationModel';
import { VariationLink } from './AutomationShared';

/** Why the baseline has no switch, for its tooltip. */
export const BASELINE_SWITCH_REASON =
  'The agreed baseline every other variation is compared with: it always stays active.';

/** A refused or failed switch, in words, with the variation of the same settings linked and the code underneath. */
function SwitchRefusal({
  error,
  label,
  to,
  onDismiss,
}: {
  error: unknown;
  label: string;
  to: SwitchDirection;
  onDismiss: () => void;
}) {
  const duplicate =
    error instanceof ApiError && error.code === 'VARIATION_DUPLICATE' ? error.fields.label : null;
  return (
    <Group
      role="alert"
      gap={6}
      wrap="nowrap"
      align="flex-start"
      maw={300}
      px="xs"
      py={4}
      style={{
        border: '1px solid var(--mantine-color-red-outline)',
        borderRadius: 6,
        background: 'var(--console-raised)',
      }}
    >
      <Stack gap={2} style={{ flex: 1, minWidth: 0 }}>
        <Text size="xs" style={{ overflowWrap: 'anywhere' }}>
          {variationSwitchErrorText(error, label, to)}
        </Text>
        {duplicate && (
          <Text size="xs">
            Open <VariationLink label={duplicate} size="xs" />
          </Text>
        )}
        {error instanceof ApiError && <CodeText code={error.code} />}
      </Stack>
      <CloseButton size="xs" aria-label="Dismiss" onClick={onDismiss} />
    </Group>
  );
}

/**
 * Switches one variation between active and passive. Activate acts at once and confirms with a notice; Deactivate asks
 * first, then runs. While the request runs only this switch shows loading; a refusal stays beside it until dismissed or
 * the next attempt. The baseline has no switch, only the reason in a tooltip.
 */
export function VariationSwitch({
  variation,
  baseline,
}: {
  variation: Pick<AutomationVariation, 'label' | 'state'>;
  /** The baseline's label, or null while not known. */
  baseline: string | null;
}) {
  const { label } = variation;
  const action = useSwitchVariation(label);
  const [confirming, setConfirming] = useState(false);
  if (label === baseline)
    return (
      <Tooltip label={BASELINE_SWITCH_REASON} multiline w={260}>
        <Text
          size="xs"
          c="dimmed"
          tabIndex={0}
          style={{ textDecoration: 'underline dotted', cursor: 'help', whiteSpace: 'nowrap' }}
        >
          Always active
        </Text>
      </Tooltip>
    );
  const to: SwitchDirection = variation.state === 'ACTIVE' ? 'deactivate' : 'activate';
  const run = (direction: SwitchDirection) =>
    action.mutate(direction, {
      onSuccess: (stored) =>
        notifications.show(
          stored.state === 'ACTIVE'
            ? {
                color: 'teal',
                message: `${stored.label} is active again. It runs on buys captured from now on.`,
              }
            : {
                color: 'blue',
                message: `${stored.label} is passive. It is no longer replayed on new buys; its runs and days stay.`,
              },
        ),
    });
  return (
    <Stack gap={4} align="flex-start">
      <Button
        size="xs"
        variant={to === 'activate' ? 'light' : 'default'}
        loading={action.isPending}
        aria-label={`${to === 'activate' ? 'Activate' : 'Deactivate'} ${label}`}
        onClick={() => (to === 'activate' ? run('activate') : setConfirming(true))}
      >
        {to === 'activate' ? 'Activate' : 'Deactivate'}
      </Button>
      {action.error != null && !action.isPending && (
        <SwitchRefusal
          error={action.error}
          label={label}
          to={action.variables ?? to}
          onDismiss={() => action.reset()}
        />
      )}
      <Modal
        opened={confirming}
        onClose={() => setConfirming(false)}
        title={`Make ${label} passive?`}
        centered
      >
        <Stack gap="md">
          <Text size="sm">
            {label} stops being replayed on new buys. Its runs and trading days stay where they are,
            and it can be made active again at any time. Buys captured while it is passive are never
            replayed for it, also after it is made active again.
          </Text>
          <Group justify="flex-end" gap="sm">
            <Button variant="default" onClick={() => setConfirming(false)}>
              Cancel
            </Button>
            <Button
              onClick={() => {
                setConfirming(false);
                run('deactivate');
              }}
            >
              Make {label} passive
            </Button>
          </Group>
        </Stack>
      </Modal>
    </Stack>
  );
}
