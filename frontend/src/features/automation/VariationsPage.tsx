import {
  Badge,
  Button,
  Group,
  ScrollArea,
  SegmentedControl,
  Stack,
  Table,
  Text,
  TextInput,
} from '@mantine/core';
import { Link, useSearchParams } from 'react-router';
import {
  useAutomationVariations,
  type AutomationStatus,
  type AutomationVariation,
} from '../../api/automation';
import { IconSearch } from '../../components/Icons';
import { Section } from '../../components/Panels';
import { QueryView } from '../../components/QueryView';
import { EmptyState } from '../../components/StateViews';
import { formatCount } from '../../lib/format';
import { paths } from '../../paths';
import {
  baselineLabel,
  latestVariationLabel,
  VARIATION_SORTS,
  VARIATION_TABS,
  variationSummaryText,
  variationTabCounts,
  variationText,
  visibleVariations,
  type VariationSort,
  type VariationTab,
} from './automationModel';
import {
  AutomationFrame,
  VariationLink,
  VariationStateChip,
  ZoneNote,
  ZoneTime,
} from './AutomationShared';
import { VariationSwitch } from './VariationSwitch';

/**
 * The view in the URL, each left out at its default: the tab (`show`, All), the order (`sort`, newest first) and the
 * search (`q`). An old `?show=archived` or `?archived=1` link opens Passive.
 */
const SHOW_PARAM = 'show';
const SORT_PARAM = 'sort';
const SEARCH_PARAM = 'q';
const LEGACY_ARCHIVED_PARAM = 'archived';
const LEGACY_ARCHIVED_TAB = 'archived';
const TAB_LABELS: Record<VariationTab, string> = {
  all: 'All',
  active: 'Active',
  passive: 'Passive',
};
const SORT_LABELS: Record<VariationSort, string> = {
  newest: 'Newest first',
  oldest: 'Oldest first',
};
/** A passive row stays readable but recedes behind the active ones; its switch keeps full contrast. */
const PASSIVE_OPACITY = 0.7;

function readTab(params: URLSearchParams): VariationTab {
  const value = params.get(SHOW_PARAM);
  if (VARIATION_TABS.includes(value as VariationTab)) return value as VariationTab;
  return value === LEGACY_ARCHIVED_TAB || params.get(LEGACY_ARCHIVED_PARAM) === '1'
    ? 'passive'
    : 'all';
}

function readSort(params: URLSearchParams): VariationSort {
  const value = params.get(SORT_PARAM);
  return VARIATION_SORTS.includes(value as VariationSort) ? (value as VariationSort) : 'newest';
}

function Dash() {
  return (
    <Text size="sm" c="dimmed">
      —
    </Text>
  );
}

function VariationRow({
  variation: v,
  status,
  baseline,
  latest,
}: {
  variation: AutomationVariation;
  status: AutomationStatus;
  baseline: string | null;
  latest: boolean;
}) {
  const passive = v.state === 'PASSIVE';
  const dim = passive ? { opacity: PASSIVE_OPACITY } : undefined;
  return (
    <Table.Tr data-passive={passive || undefined}>
      <Table.Th scope="row" fw={400} className="console-sticky">
        <Group gap={6} wrap="nowrap" style={dim}>
          <VariationLink label={v.label} />
          {latest && (
            <Badge size="xs" variant="light" color="blue" title="The highest-numbered version">
              Latest
            </Badge>
          )}
          {v.label === baseline && (
            <Text span size="xs" c="dimmed">
              baseline
            </Text>
          )}
        </Group>
      </Table.Th>
      <Table.Td style={dim}>
        <Text size="sm" c={passive ? 'dimmed' : undefined}>
          {variationText(v)}
        </Text>
      </Table.Td>
      <Table.Td style={dim}>
        <VariationStateChip state={v.state} />
      </Table.Td>
      <Table.Td style={dim}>
        {v.activeFrom ? (
          <ZoneTime iso={v.activeFrom} zone={status.zone} withDate />
        ) : (
          <Text size="sm" c="dimmed">
            plan start
          </Text>
        )}
      </Table.Td>
      <Table.Td style={dim}>
        {passive ? <ZoneTime iso={v.passiveSince} zone={status.zone} withDate /> : <Dash />}
      </Table.Td>
      <Table.Td style={dim}>
        {v.replacesLabel ? <VariationLink label={v.replacesLabel} /> : <Dash />}
      </Table.Td>
      <Table.Td>
        <VariationSwitch variation={v} baseline={baseline} />
      </Table.Td>
    </Table.Tr>
  );
}

function Variations({ status }: { status: AutomationStatus }) {
  const [params, setParams] = useSearchParams();
  const tab = readTab(params);
  const sort = readSort(params);
  const search = params.get(SEARCH_PARAM) ?? '';
  const list = useAutomationVariations(null);
  const setParam = (key: string, value: string | null) =>
    setParams(
      (prev) => {
        const url = new URLSearchParams(prev);
        if (key === SHOW_PARAM) url.delete(LEGACY_ARCHIVED_PARAM);
        if (value == null || value === '') url.delete(key);
        else url.set(key, value);
        return url;
      },
      { replace: true },
    );
  const items = list.data?.items ?? [];
  const counts = variationTabCounts(items);
  const baseline = baselineLabel(items);
  const latest = latestVariationLabel(items);

  return (
    <Section
      title={`Variations${list.data ? ` · plan ${list.data.planId}` : ''}`}
      hint="Each active variation is replayed on every captured buy. Every version has its own number: an edit saves the next one and makes the edited variation passive, and a new variation takes the next one too. Any variation but the baseline can be made passive and active again; a passive one keeps its runs and days, and buys captured while it is passive are never replayed for it."
      actions={<ZoneNote zone={status.zone} />}
    >
      <Stack gap="sm">
        <Group gap="sm" wrap="wrap" align="flex-end" justify="space-between">
          <ScrollArea type="never" maw="100%">
            <SegmentedControl
              aria-label="Show variations"
              value={tab}
              onChange={(value) => setParam(SHOW_PARAM, value === 'all' ? null : value)}
              data={VARIATION_TABS.map((t) => ({
                value: t,
                label: (
                  <Group gap={6} wrap="nowrap" justify="center">
                    <span>{TAB_LABELS[t]}</span>{' '}
                    {list.data && (
                      <Text span size="xs" ff="monospace" c="dimmed">
                        {formatCount(counts[t])}
                      </Text>
                    )}
                  </Group>
                ),
              }))}
            />
          </ScrollArea>
          <Group gap="sm" wrap="wrap" role="search" aria-label="Find a variation">
            <TextInput
              aria-label="Search variations"
              placeholder="Search label or change"
              leftSection={<IconSearch />}
              value={search}
              onChange={(e) => setParam(SEARCH_PARAM, e.currentTarget.value)}
              w={{ base: '100%', xs: 240 }}
            />
            <SegmentedControl
              aria-label="Order by number"
              value={sort}
              onChange={(value) => setParam(SORT_PARAM, value === 'newest' ? null : value)}
              data={VARIATION_SORTS.map((s) => ({ value: s, label: SORT_LABELS[s] }))}
            />
          </Group>
        </Group>
        {list.data && (
          <Text size="sm" c="dimmed" ff="monospace">
            {variationSummaryText(counts)}
          </Text>
        )}
        <QueryView
          query={list}
          loadingLabel="Loading variations…"
          errorTitle="Variations unavailable"
        >
          {(data) => {
            const shown = visibleVariations(data.items, { tab, search, sort });
            if (data.items.length === 0)
              return (
                <EmptyState
                  title="No variation yet"
                  description="The backend seeds the plan's variations at startup; none is stored for this plan yet."
                />
              );
            if (shown.length === 0 && search.trim() !== '')
              return (
                <EmptyState
                  title={`No variation matches “${search.trim()}”`}
                  description={`Searched the labels and the changes from the agreed strategy${tab === 'all' ? '' : ` of the ${TAB_LABELS[tab].toLowerCase()} variations`}.`}
                  action={
                    <Button variant="default" onClick={() => setParam(SEARCH_PARAM, null)}>
                      Clear search
                    </Button>
                  }
                />
              );
            if (shown.length === 0)
              return (
                <EmptyState
                  title={tab === 'passive' ? 'No passive variation' : 'No active variation'}
                  description={
                    tab === 'passive'
                      ? 'Deactivate a variation, or edit one, and it shows here. A passive variation can be made active again.'
                      : 'Activate a passive variation, or create a new one, and it shows here.'
                  }
                />
              );
            return (
              <ScrollArea type="auto">
                <Table miw={980} verticalSpacing="xs" aria-label="Variations">
                  <Table.Thead>
                    <Table.Tr>
                      <Table.Th className="console-sticky">Variation</Table.Th>
                      <Table.Th>Changes from the agreed strategy</Table.Th>
                      <Table.Th>State</Table.Th>
                      <Table.Th>Active since</Table.Th>
                      <Table.Th>Passive since</Table.Th>
                      <Table.Th>Made from</Table.Th>
                      <Table.Th>Switch</Table.Th>
                    </Table.Tr>
                  </Table.Thead>
                  <Table.Tbody>
                    {shown.map((v) => (
                      <VariationRow
                        key={v.label}
                        variation={v}
                        status={status}
                        baseline={baseline}
                        latest={v.label === latest}
                      />
                    ))}
                  </Table.Tbody>
                </Table>
              </ScrollArea>
            );
          }}
        </QueryView>
      </Stack>
    </Section>
  );
}

export function VariationsPage() {
  return (
    <AutomationFrame
      title="Variations"
      breadcrumbs={[{ label: 'Automation', to: paths.automation }, { label: 'Variations' }]}
      description="The strategy settings automation replays on every captured buy, and the passive ones it does not."
      actions={
        <Button component={Link} to={paths.automationVariationNew}>
          New variation
        </Button>
      }
    >
      {(status) => <Variations status={status} />}
    </AutomationFrame>
  );
}
