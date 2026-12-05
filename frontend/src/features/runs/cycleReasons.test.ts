import { describe, expect, it } from 'vitest';
import { knownReasonText } from '../captures/captureReasons';
import { cycleReasonText } from './cycleReasons';

const AT_BUY = "Decu's buy is not in the recorded market, so the reference is unknown.";

describe('cycle reason text', () => {
  it("says why a reference is unknown under the run's reference point", () => {
    expect(cycleReasonText('REFERENCE_UNAVAILABLE', 'WALLET_BUY')).toBe(AT_BUY);
    expect(cycleReasonText('REFERENCE_UNAVAILABLE', 'BUY_SLOT_CLOSE')).toBe(
      "Decu's buy is not in the recorded market, or the last trade in his slot could not be proven or used, so the reference is unknown.",
    );
  });

  it('names both causes when the run is not at hand', () => {
    expect(cycleReasonText('REFERENCE_UNAVAILABLE', null)).toBe(
      "Decu's buy is not in the recorded market or, when P0 is read at the end of his slot, the last trade in that slot could not be proven or used, so the reference is unknown.",
    );
  });

  it('keeps every other reason, and none for a code it does not know', () => {
    for (const point of ['WALLET_BUY', 'BUY_SLOT_CLOSE', null] as const) {
      expect(cycleReasonText('NO_DIP', point)).toBe(knownReasonText('NO_DIP'));
      expect(cycleReasonText('SOMETHING_NEW', point)).toBeNull();
      expect(cycleReasonText(null, point)).toBeNull();
    }
  });
});
