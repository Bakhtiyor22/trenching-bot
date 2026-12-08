import { Alert, Button, Grid, Group, List, Stack, Table, Text, Tooltip } from '@mantine/core';
import { useEffect, useState } from 'react';
import { Link, useLocation, useParams, useSearchParams } from 'react-router';
import {
  readStored,
  useAutomationVariation,
  writeStored,
  type AutomationStatus,
  type AutomationVariation,
} from '../../api/automation';
import { ApiError } from '../../api/client';
import { useConfigDefaults } from '../../api/queries';
import { KeyValueTable, Section } from '../../components/Panels';
import { QueryView } from '../../components/QueryView';
import { EmptyState, ErrorState, LoadingState } from '../../components/StateViews';
import { paths, VARIATION_EDIT_PARAM } from '../../paths';
import { formatSettingValue, SETTING_LABELS, type SettingField } from '../runs/configLabels';
import { formValuesFrom } from '../runs/runForm';
import {
  baselineLabel,
  daySpanText,
  nextVariationLabel,
  propertiesText,
  settingsOfProperties,
  variationsMadeFrom,
  variationSpans,
  variationText,
} from './automationModel';
import {
  AutomationFrame,
  VariationLink,
  VariationStateChip,
  ZoneNote,
  ZoneTime,
} from './AutomationShared';
import { VariationEditForm, type VariationCreatedState } from './VariationEditForm';
import { SweepRunsView } from './SweepRunsTable';
import { useVariationBook } from './useVariationBook';
import { VariationSwitch } from './VariationSwitch';

/** The settings in display order, as the run detail lists them. */
const SHOWN_SETTINGS = Object.keys(SETTING_LABELS) as SettingField[];

function isNotFound(error: unknown): boolean {
  return error instanceof ApiError && error.code === 'AUTOMATION_VARIATION_NOT_FOUND';
}

/** Why Edit is not offered, or null when it is. */
function editBlock(variation: AutomationVariation, baseline: string | null): string | null {
  if (variation.state === 'PASSIVE')
    return variation.replacedByLabel
      ? `Passive: make it active again to edit it, or edit ${variation.replacedByLabel}, made from it.`
      : 'Passive: make it active again to edit it.';
  if (variation.label === baseline)
    return 'The agreed baseline every other variation is compared with; it is not editable.';
  return null;
}

function Settings({ variation }: { variation: AutomationVariation }) {
  const values = formValuesFrom(variation.config, null);
  const differs = new Set(settingsOfProperties(variation.differsFromAgreed));
  const changed = new Set(settingsOfProperties(variation.changedFromReplaced));
  return (
    <Table verticalSpacing="xs" aria-label={`Settings of ${variation.label}`}>
      <Table.Tbody>
        {SHOWN_SETTINGS.map((field) => (
          <Table.Tr key={field}>
            <Table.Th scope="row" fw={400} c="dimmed" w="45%">
              {SETTING_LABELS[field]}
            </Table.Th>
            <Table.Td>
              <Group gap="xs" wrap="wrap">
                <Text size="sm" ff="monospace" fw={differs.has(field) ? 600 : 400}>
                  {formatSettingValue(field, values[field])}
                </Text>
                {differs.has(field) && (
                  <Text span size="xs" c="dimmed">
                    differs from agreed
                  </Text>
                )}
                {changed.has(field) && variation.replacesLabel && (
                  <Text span size="xs" c="dimmed">
                    changed from {variation.replacesLabel}
                  </Text>
                )}
              </Group>
            </Table.Td>
          </Table.Tr>
        ))}
        <Table.Tr>
          <Table.Th scope="row" fw={400} c="dimmed">
            Strategy
          </Table.Th>
          <Table.Td>
            <Text size="sm" ff="monospace">
              {variation.config.strategyName} v{variation.config.strategyVersion}
            </Text>
          </Table.Td>
        </Table.Tr>
      </Table.Tbody>
    </Table>
  );
}

/** Each span the variation was active, oldest first, on the automation clock; then passive since, when it is. */
function StatusHistory({
  variation,
  status,
}: {
  variation: AutomationVariation;
  status: AutomationStatus;
}) {
  const spans = variationSpans(variation);
  return (
    <List size="sm" spacing={6} aria-label={`Status history of ${variation.label}`}>
      {spans.map((span, i) => (
        <List.Item key={i}>
          <Text size="sm">
            Active from{' '}
            {span.activeFrom ? (
              <ZoneTime iso={span.activeFrom} zone={status.zone} withDate />
            ) : (
              "the plan's start"
            )}{' '}
            to{' '}
            {span.activeTo ? (
              <ZoneTime iso={span.activeTo} zone={status.zone} withDate />
            ) : (
              <Text span inherit fw={600}>
                now
              </Text>
            )}
          </Text>
        </List.Item>
      ))}
      {variation.state === 'PASSIVE' && (
        <List.Item>
          <Text size="sm">
            <Text span inherit fw={600}>
              Passive since
            </Text>{' '}
            <ZoneTime iso={variation.passiveSince} zone={status.zone} withDate />
          </Text>
        </List.Item>
      )}
    </List>
  );
}

function History({
  variation,
  status,
  madeFromIt,
}: {
  variation: AutomationVariation;
  status: AutomationStatus;
  /** Every version made from it by an edit, in number order; empty while the list is not loaded. */
  madeFromIt: AutomationVariation[];
}) {
  const none = (
    <Text span size="sm" c="dimmed">
      —
    </Text>
  );
  return (
    <Stack gap="md">
      <KeyValueTable
        rows={[
          ['State', <VariationStateChip key="state" state={variation.state} />],
          [
            'Made from',
            variation.replacesLabel ? (
              <Stack key="from" gap={0}>
                <VariationLink label={variation.replacesLabel} />
                {variation.changedFromReplaced.length > 0 && (
                  <Text size="xs" c="dimmed">
                    changed: {propertiesText(variation.changedFromReplaced, variation.config)}
                  </Text>
                )}
              </Stack>
            ) : (
              none
            ),
          ],
          [
            'Versions made from it',
            madeFromIt.length > 0 ? (
              <Group key="made" gap={8} wrap="wrap">
                {madeFromIt.map((v) => (
                  <VariationLink key={v.label} label={v.label} />
                ))}
              </Group>
            ) : (
              none
            ),
          ],
          [
            'Plan',
            <Text key="plan" span size="sm" ff="monospace">
              {variation.planId}
            </Text>,
          ],
        ]}
      />
      <Stack gap={6}>
        <Text size="sm" fw={600}>
          Status history
        </Text>
        <StatusHistory variation={variation} status={status} />
      </Stack>
    </Stack>
  );
}

function Notices({
  variation,
  status,
  state,
}: {
  variation: AutomationVariation;
  status: AutomationStatus;
  /** What the form passed when it opened this page; null on any later visit or reload. */
  state: VariationCreatedState | null;
}) {
  const name = variation.label;
  if (variation.state === 'PASSIVE')
    return (
      <Alert color="gray" variant="light" title={`${name} is passive`}>
        <Text size="sm">
          Since <ZoneTime iso={variation.passiveSince} zone={status.zone} withDate /> it is no
          longer replayed on new buys. Its runs and trading days below stay as they were. Activate
          makes it run again on buys captured from then on; buys captured while it is passive are
          never replayed for it.
        </Text>
      </Alert>
    );
  if (!variation.replacesLabel) {
    // A new variation, just created here: it replaces nothing and starts with the next captured buy.
    if (state == null || state.createdFrom !== null) return null;
    return (
      <Alert
        color="teal"
        variant="light"
        title={state.created ? `${name} created` : `${name} was already created by this request`}
        role="status"
      >
        <Text size="sm">
          It runs only on buys captured from now on. Buys replayed before get no run under {name},
          so its first runs appear with the next captured buy.
        </Text>
      </Alert>
    );
  }
  const replaced = variation.replacesLabel;
  const justCreated = state?.createdFrom === variation.replacesLabel;
  return (
    <Alert
      color={justCreated ? 'teal' : 'blue'}
      variant="light"
      title={
        justCreated
          ? state.created
            ? `${name} created`
            : `${name} was already created by this edit`
          : `${name} made from ${replaced}`
      }
      role="status"
    >
      <Text size="sm">
        It runs only on buys captured from{' '}
        {variation.activeFrom ? (
          <ZoneTime iso={variation.activeFrom} zone={status.zone} withDate />
        ) : (
          'its creation'
        )}{' '}
        on{justCreated ? ', that is from now on' : ''}. Buys replayed before keep their{' '}
        <VariationLink label={variation.replacesLabel} /> runs and get none under {name}, so its
        first runs appear with the next captured buy.
      </Text>
    </Alert>
  );
}

/** Session storage key of the history entries whose "created" notice was already shown, newest last. */
const CREATED_SHOWN_KEY = 'automation.variation-created-shown';
/** How many shown entries are remembered; far more than the edits of one browser tab need. */
const CREATED_SHOWN_LIMIT = 20;

function createdShown(): string[] {
  try {
    const keys: unknown = JSON.parse(readStored(CREATED_SHOWN_KEY) ?? '[]');
    return Array.isArray(keys) ? keys.filter((key): key is string => typeof key === 'string') : [];
  } catch {
    return [];
  }
}

function rememberCreatedShown(entry: string): void {
  const keys = [...createdShown().filter((key) => key !== entry), entry];
  writeStored(CREATED_SHOWN_KEY, JSON.stringify(keys.slice(-CREATED_SHOWN_LIMIT)));
}

/**
 * The edit form's navigation state, shown once per history entry: the browser keeps it across a reload and back
 * navigation, and "created, from now on" must not come back a day later. The entry is remembered as shown by its key
 * instead of being cleared with a navigation of the page's own, which could land after a newer navigation and undo it.
 */
function useCreatedState(): VariationCreatedState | null {
  const location = useLocation();
  const [opened] = useState(() => ({
    entry: location.key,
    state: createdShown().includes(location.key)
      ? null
      : (location.state as VariationCreatedState | null),
  }));
  useEffect(() => {
    if (opened.state != null) rememberCreatedShown(opened.entry);
  }, [opened]);
  return opened.state;
}

function Detail({ label, status }: { label: string; status: AutomationStatus }) {
  const created = useCreatedState();
  const [params, setParams] = useSearchParams();
  const query = useAutomationVariation(label);
  const book = useVariationBook();
  const defaults = useConfigDefaults();
  const editing = params.get(VARIATION_EDIT_PARAM) === '1';
  const setEditing = (on: boolean) =>
    setParams(
      (prev) => {
        const next = new URLSearchParams(prev);
        if (on) next.set(VARIATION_EDIT_PARAM, '1');
        else next.delete(VARIATION_EDIT_PARAM);
        return next;
      },
      { replace: true },
    );

  if (query.data === undefined && isNotFound(query.error))
    return (
      <EmptyState
        title={`No variation ${label}`}
        description="The plan has no variation under this label. Labels are never reused, so a link to one that never existed stays empty."
        action={
          <Button component={Link} to={paths.automationVariations} variant="default">
            All variations
          </Button>
        }
      />
    );

  return (
    <QueryView
      query={query}
      loadingLabel="Loading the variation…"
      errorTitle="Variation unavailable"
    >
      {(variation) => {
        // Until the list names the baseline, a variation that differs from nothing agreed is taken to be it, so the
        // baseline is never offered for editing by mistake.
        const baseline = baselineOrSelf(book.baseline, variation);
        const blocked = editBlock(variation, baseline);
        const canEdit = blocked == null;
        const name = variation.label;
        return (
          <Stack gap="lg">
            <Notices variation={variation} status={status} state={created} />
            {editing && canEdit ? (
              defaults.data ? (
                <VariationEditForm
                  key={variation.label}
                  variation={variation}
                  limits={defaults.data.limits}
                  captureMinSol={status.captureMinSignalSol}
                  savesAs={nextVariationLabel(book.variations)}
                  onCancel={() => setEditing(false)}
                />
              ) : defaults.isError ? (
                <ErrorState
                  error={defaults.error}
                  title="The setting limits could not be loaded"
                  onRetry={() => void defaults.refetch()}
                />
              ) : (
                <LoadingState label="Loading the setting limits…" />
              )
            ) : (
              <Grid align="flex-start">
                <Grid.Col span={{ base: 12, lg: 7 }}>
                  <Section
                    title="Settings"
                    hint={variationText(variation)}
                    actions={
                      canEdit ? (
                        <Button size="xs" onClick={() => setEditing(true)}>
                          Edit
                        </Button>
                      ) : (
                        <Tooltip label={blocked} multiline w={260}>
                          <Button
                            size="xs"
                            variant="default"
                            data-disabled
                            aria-disabled
                            onClick={(e) => e.preventDefault()}
                          >
                            Edit
                          </Button>
                        </Tooltip>
                      )
                    }
                  >
                    <Stack gap="xs">
                      {!canEdit && (
                        <Text size="xs" c="dimmed">
                          {blocked}
                        </Text>
                      )}
                      <Settings variation={variation} />
                    </Stack>
                  </Section>
                </Grid.Col>
                <Grid.Col span={{ base: 12, lg: 5 }}>
                  <Section
                    title="History"
                    hint="Where it comes from, the versions made from it, and each span it was active, on the automation clock. Numbers are never reused."
                  >
                    <History
                      variation={variation}
                      status={status}
                      madeFromIt={variationsMadeFrom(book.variations, variation.label)}
                    />
                  </Section>
                </Grid.Col>
              </Grid>
            )}
            <Section
              title={`Runs of ${name}`}
              hint={`One run per captured buy it was replayed on, newest buy first. Days are trading days (${daySpanText(status.zone, status.tradingDayStart)}), both included.`}
              actions={<ZoneNote zone={status.zone} />}
            >
              <SweepRunsView
                status={status}
                label={variation.label}
                planId={variation.planId}
                emptyText={
                  variation.state === 'ACTIVE'
                    ? `${name} has no runs yet: it runs on the next captured buy.`
                    : `${name} was made passive before any buy was replayed under it.`
                }
              />
            </Section>
          </Stack>
        );
      }}
    </QueryView>
  );
}

/**
 * Until the list names the baseline, a variation that differs from nothing agreed is taken to be it, so the baseline is
 * never offered for editing or switching by mistake.
 */
function baselineOrSelf(baseline: string | null, variation: AutomationVariation): string | null {
  return baseline ?? baselineLabel([variation]);
}

/** The header's Activate / Deactivate, once the variation is loaded. */
function HeaderSwitch({ label }: { label: string }) {
  const variation = useAutomationVariation(label).data;
  const book = useVariationBook();
  if (!variation) return null;
  return (
    <VariationSwitch variation={variation} baseline={baselineOrSelf(book.baseline, variation)} />
  );
}

export function VariationDetailPage() {
  const { label = '' } = useParams();
  return (
    <AutomationFrame
      title={`Variation ${label}`}
      breadcrumbs={[
        { label: 'Automation', to: paths.automation },
        { label: 'Variations', to: paths.automationVariations },
        { label },
      ]}
      description="Its settings, where it comes from, its status history, and every buy it was replayed on."
      actions={<HeaderSwitch key={label} label={label} />}
    >
      {(status) => <Detail key={label} label={label} status={status} />}
    </AutomationFrame>
  );
}
