import { describe, expect, it } from 'vitest';
import { slotCloseRunDetail, walletSellRunDetail } from '../../mocks/fixtures';
import { runPreset } from '../../mocks/setupHandlers';
import {
  clockLabel,
  formatSettingValue,
  horizonLabel,
  referencePointDiffersFromAgreed,
  referencePointLabel,
  RUN_INPUTS,
} from './configLabels';

describe('horizon label', () => {
  it('converts slots to time at the recorded pace, else at the nominal one and says so', () => {
    expect(horizonLabel(4500, 217.6)).toBe(
      '4,500 slots (about 16 min at the recorded 217.6 ms per slot)',
    );
    expect(horizonLabel(4500, null)).toBe(
      '4,500 slots (about 30 min at the nominal 400 ms per slot)',
    );
    expect(horizonLabel(450, 217.6)).toBe(
      '450 slots (about 98 s at the recorded 217.6 ms per slot)',
    );
  });
});

describe('agreed setting values', () => {
  it('formats percentages, exact SOL, grouped dollars, slots and quote mints', () => {
    expect(formatSettingValue('stopLossPercent', '40')).toBe('40%');
    expect(formatSettingValue('notional', '0.100000000000')).toBe('0.1 SOL');
    expect(formatSettingValue('minMarketCapUsd', '10000.000000000000')).toBe('$10,000');
    expect(formatSettingValue('horizonSlots', 4500)).toBe('4,500 slots');
    expect(formatSettingValue('quoteMint', 'So11111111111111111111111111111111111111112')).toBe(
      'SOL',
    );
  });
});

describe('clock labels', () => {
  it('shows a clock in seconds, or Off when the run is untimed', () => {
    expect(formatSettingValue('dipWindowSeconds', '30')).toBe('30 s');
    expect(formatSettingValue('maxHoldSeconds', '')).toBe('Off');
    expect(clockLabel(240000)).toBe('240 s');
    expect(clockLabel(null)).toBe('Off');
    expect(clockLabel(undefined)).toBe('Off');
  });
});

describe('price measure and sell rule labels', () => {
  it('names the measure and shows the sell rule as On or Off', () => {
    expect(formatSettingValue('priceMeasure', 'POST_TRADE')).toBe('Post-trade price');
    expect(formatSettingValue('priceMeasure', 'TRADE_AVERAGE')).toBe('Average price');
    expect(formatSettingValue('followWalletSells', true)).toBe('On');
    expect(formatSettingValue('followWalletSells', false)).toBe('Off');
  });

  it('lists both in the run inputs', () => {
    const inputs = Object.fromEntries(
      RUN_INPUTS.map(({ label, value }) => [label, value(walletSellRunDetail)]),
    );
    expect(inputs['Price measure']).toBe('Post-trade price');
    expect(inputs["Follow Decu's sells"]).toBe('On');
  });
});

describe('reference point labels', () => {
  it("names each reference point, and a config without one reads as Decu's buy", () => {
    expect(formatSettingValue('referencePoint', 'WALLET_BUY')).toBe("Right after Decu's buy");
    expect(formatSettingValue('referencePoint', 'BUY_SLOT_CLOSE')).toBe("End of Decu's slot");
    expect(referencePointLabel({})).toBe("Right after Decu's buy");
  });

  it('lists it in the run inputs', () => {
    const inputs = (detail: typeof walletSellRunDetail) =>
      Object.fromEntries(RUN_INPUTS.map(({ label, value }) => [label, value(detail)]));
    expect(inputs(walletSellRunDetail)['Reference point']).toBe("Right after Decu's buy");
    expect(inputs(slotCloseRunDetail)['Reference point']).toBe("End of Decu's slot");
  });

  it('differs from agreed only against a preset that lists it as agreed', () => {
    expect(referencePointDiffersFromAgreed(slotCloseRunDetail.config, runPreset)).toBe(true);
    expect(referencePointDiffersFromAgreed(walletSellRunDetail.config, runPreset)).toBe(false);
    expect(referencePointDiffersFromAgreed({}, runPreset)).toBe(false);
    expect(referencePointDiffersFromAgreed(slotCloseRunDetail.config, undefined)).toBe(false);
    const unlisted = {
      ...runPreset,
      fields: runPreset.fields.filter((f) => f.field !== 'referencePoint'),
    };
    expect(referencePointDiffersFromAgreed(slotCloseRunDetail.config, unlisted)).toBe(false);
  });
});
