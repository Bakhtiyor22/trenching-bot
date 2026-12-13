import { Button, Group, Modal, Stack, Text } from '@mantine/core';
import { useDisclosure } from '@mantine/hooks';
import { useState, type ReactNode } from 'react';
import { ErrorState } from './StateViews';

/**
 * A delete button that opens a confirmation dialog stating what is removed and what is kept. Nothing is sent until the
 * dialog's Delete is clicked; Cancel closes it without a request.
 */
export function ConfirmDelete({
  label,
  title,
  children,
  onConfirm,
  disabled = false,
  compact = false,
  explainError,
  confirmLabel = 'Delete',
  ariaLabel,
}: {
  label: string;
  title: string;
  children: ReactNode;
  onConfirm: () => Promise<unknown>;
  disabled?: boolean;
  compact?: boolean;
  /** A way forward for a refusal the caller understands, shown under the error; null to add nothing. */
  explainError?: (error: unknown) => ReactNode;
  /** The confirming button's word, when "Delete" is not what happens (e.g. "Remove account"). */
  confirmLabel?: string;
  /** The opening button's accessible name, when `label` alone does not say what it removes. */
  ariaLabel?: string;
}) {
  const [opened, { open, close }] = useDisclosure(false);
  const [pending, setPending] = useState(false);
  const [error, setError] = useState<unknown>(null);
  const confirm = async () => {
    setPending(true);
    setError(null);
    try {
      await onConfirm();
      close();
    } catch (cause) {
      setError(cause);
    } finally {
      setPending(false);
    }
  };
  return (
    <>
      <Button
        color="red"
        variant={compact ? 'subtle' : 'outline'}
        size={compact ? 'xs' : 'sm'}
        onClick={open}
        disabled={disabled}
        aria-label={ariaLabel}
      >
        {label}
      </Button>
      <Modal opened={opened} onClose={close} title={title} centered>
        <Stack gap="md">
          <Text size="sm" component="div">
            {children}
          </Text>
          {error != null && <ErrorState error={error} title={`${confirmLabel} failed`} />}
          {error != null && explainError?.(error)}
          <Group justify="flex-end">
            <Button variant="default" onClick={close} disabled={pending}>
              Cancel
            </Button>
            <Button color="red" onClick={() => void confirm()} loading={pending}>
              {confirmLabel}
            </Button>
          </Group>
        </Stack>
      </Modal>
    </>
  );
}
