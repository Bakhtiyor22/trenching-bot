import type { ReferencePoint } from '../../api/types';
import { REFERENCE_UNAVAILABLE } from '../../lib/codes';
import { knownReasonText } from '../captures/captureReasons';
import { DEFAULT_REFERENCE_POINT } from './runForm';

/** No reference when P0 is read at the end of Decu's slot: that slot's last trade must be proven and usable too. */
const UNAVAILABLE_AT_SLOT_CLOSE =
  "Decu's buy is not in the recorded market, or the last trade in his slot could not be proven or used, so the reference is unknown.";
/** No reference in a run whose reference point is not at hand, as in a list of runs: either cause. */
const UNAVAILABLE_EITHER =
  "Decu's buy is not in the recorded market or, when P0 is read at the end of his slot, the last trade in that slot could not be proven or used, so the reference is unknown.";

/**
 * A run cycle's [reason] in plain words, as `knownReasonText` gives it, under the run's [referencePoint]. An unknown
 * reference has a second cause when P0 is read at the end of Decu's slot; a null [referencePoint], for a run whose
 * configuration is not at hand, names both causes.
 */
export function cycleReasonText(
  reason: string | null | undefined,
  referencePoint: ReferencePoint | null,
): string | null {
  if (reason !== REFERENCE_UNAVAILABLE) return knownReasonText(reason);
  if (referencePoint === null) return UNAVAILABLE_EITHER;
  return referencePoint === DEFAULT_REFERENCE_POINT
    ? knownReasonText(reason)
    : UNAVAILABLE_AT_SLOT_CLOSE;
}
