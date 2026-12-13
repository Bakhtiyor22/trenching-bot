import {
  Alert,
  Button,
  Group,
  PasswordInput,
  SimpleGrid,
  Stack,
  Text,
  TextInput,
} from '@mantine/core';
import { useState, type FormEvent } from 'react';
import { useAddRpcAccount } from '../../api/queries';
import type { RpcAccount, RpcAccounts } from '../../api/types';
import { IconCheck } from '../../components/Icons';
import { keyHintLabel, MAX_ACCOUNTS, positionLabel } from '../solana/rpcAccounts';
import {
  addAccountErrors,
  addRefusal,
  KEY_MAX,
  NAME_MAX,
  PROJECT_ID_MAX,
  type AccountFieldErrors,
} from './accountForm';

/** Why the form cannot be used, or null when it can. */
function lockReason(data: RpcAccounts): string | null {
  if (!data.canEdit) return 'Adding an account needs TRENCHING_SECRETS_KEY on the server.';
  if (data.accounts.length >= MAX_ACCOUNTS)
    return `There are ${MAX_ACCOUNTS} accounts, the most the bot keeps. Remove one to add another.`;
  return null;
}

/**
 * The add form. The API key lives only in this component's state: it is never written to browser storage, the URL or
 * a query, is cleared as soon as it is sent, and the mutation is reset once it settles so its request does not stay
 * in the mutation cache.
 */
export function AddAccountForm({ data }: { data: RpcAccounts }) {
  const add = useAddRpcAccount();
  const [projectName, setProjectName] = useState('');
  const [projectId, setProjectId] = useState('');
  const [apiKey, setApiKey] = useState('');
  const [fieldErrors, setFieldErrors] = useState<AccountFieldErrors>({});
  const [formError, setFormError] = useState<string | null>(null);
  const [added, setAdded] = useState<RpcAccount | null>(null);
  const [pending, setPending] = useState(false);
  const locked = lockReason(data);

  const clearError = (field: keyof AccountFieldErrors) =>
    setFieldErrors((errors) => (errors[field] ? { ...errors, [field]: undefined } : errors));

  const submit = (event: FormEvent) => {
    event.preventDefault();
    if (locked || pending) return;
    const values = { projectName, projectId, apiKey };
    const errors = addAccountErrors(
      values,
      data.accounts.map((a) => a.projectName),
    );
    setAdded(null);
    setFormError(null);
    setFieldErrors(errors);
    // Nothing has left the browser yet, so the key is kept for the correction.
    if (Object.keys(errors).length > 0) return;
    setApiKey('');
    setPending(true);
    add.mutate(
      {
        projectName: projectName.trim(),
        projectId: projectId.trim(),
        apiKey: apiKey.trim(),
      },
      {
        onSuccess: (account) => {
          setAdded(account);
          setProjectName('');
          setProjectId('');
        },
        onError: (error) => {
          const refusal = addRefusal(error);
          setFieldErrors(refusal.fields);
          setFormError(refusal.form);
        },
        onSettled: () => {
          setPending(false);
          add.reset();
        },
      },
    );
  };

  const disabled = locked != null || pending;
  return (
    <form aria-label="Add an RPC account" onSubmit={submit} noValidate>
      <Stack gap="md">
        {locked && (
          <Text size="sm" c="dimmed">
            {locked}
          </Text>
        )}
        {added && (
          <Alert color="teal" variant="light" icon={<IconCheck />} role="status">
            <Text size="sm">
              {added.projectName} was added as {positionLabel(added.position)}
              {keyHintLabel(added.keyHint) ? `, key ${keyHintLabel(added.keyHint)}` : ''}. Move it
              up to use it sooner.
            </Text>
          </Alert>
        )}
        {formError && (
          <Alert color="orange" variant="light" title="The account was not added" role="alert">
            <Text size="sm">{formError}</Text>
          </Alert>
        )}
        <SimpleGrid cols={{ base: 1, md: 3 }} spacing="md">
          <TextInput
            label="Project name"
            description="Your name for it, shown here and in Telegram messages."
            value={projectName}
            onChange={(event) => {
              setProjectName(event.currentTarget.value);
              clearError('projectName');
            }}
            maxLength={NAME_MAX}
            error={fieldErrors.projectName}
            disabled={disabled}
            autoComplete="off"
            required
          />
          <TextInput
            label="Project id"
            description="From the Helius dashboard; used to read the credits."
            value={projectId}
            onChange={(event) => {
              setProjectId(event.currentTarget.value);
              clearError('projectId');
            }}
            maxLength={PROJECT_ID_MAX}
            error={fieldErrors.projectId}
            disabled={disabled}
            autoComplete="off"
            spellCheck={false}
            required
          />
          <PasswordInput
            label="API key"
            description="The key of the same Helius project."
            value={apiKey}
            onChange={(event) => {
              setApiKey(event.currentTarget.value);
              clearError('apiKey');
            }}
            maxLength={KEY_MAX}
            error={fieldErrors.apiKey}
            disabled={disabled}
            autoComplete="off"
            spellCheck={false}
            required
          />
        </SimpleGrid>
        <Group justify="space-between" align="center" gap="sm" wrap="wrap">
          <Text size="xs" c="dimmed" maw={640}>
            The key is checked with Helius before the account is added, then stored encrypted on the
            server. It is never shown again: the list shows only its last four characters.
          </Text>
          <Button type="submit" loading={pending} disabled={locked != null}>
            Add account
          </Button>
        </Group>
      </Stack>
    </form>
  );
}
