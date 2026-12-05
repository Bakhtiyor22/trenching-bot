import type { UseFormReturnType } from '@mantine/form';
import { canChooseReferencePoint, DEFAULT_REFERENCE_POINT, type RunFormValues } from './runForm';

/**
 * Keeps [form]'s reference point valid: the end of Decu's slot runs only on post-trade prices, so any other price
 * measure, however it is set (the select, a reset, a preset), puts the reference point back at Decu's buy.
 */
export function useReferencePointRule(form: UseFormReturnType<RunFormValues>): void {
  form.watch('priceMeasure', ({ value }) => {
    if (
      !canChooseReferencePoint(value) &&
      form.getValues().referencePoint !== DEFAULT_REFERENCE_POINT
    )
      form.setFieldValue('referencePoint', DEFAULT_REFERENCE_POINT);
  });
}
