import { describe, expect, it } from 'vitest';
import { ApiError } from '../../api/client';
import {
  addAccountErrors,
  addRefusal,
  changeRefusal,
  projectNameError,
  renameRefusal,
} from './accountForm';

const VALID = { projectName: 'Research', projectId: 'proj-1', apiKey: 'abcdefghij-KLMNOP_1234' };
const refusal = (status: number, code: string, fields: Record<string, string> = {}) =>
  new ApiError(status, code, `backend says ${code}`, fields);

describe('add account checks', () => {
  it('accepts a valid account and trims before it checks', () => {
    expect(addAccountErrors(VALID, [])).toEqual({});
    expect(
      addAccountErrors(
        { projectName: '  Research ', projectId: ' p ', apiKey: ` ${'k'.repeat(16)} ` },
        [],
      ),
    ).toEqual({});
  });

  it('checks each field at its limits and just past them', () => {
    expect(addAccountErrors({ ...VALID, projectName: 'n'.repeat(64) }, [])).toEqual({});
    expect(addAccountErrors({ ...VALID, projectName: 'n'.repeat(65) }, []).projectName).toBe(
      'Use at most 64 characters.',
    );
    expect(addAccountErrors({ ...VALID, projectName: '   ' }, []).projectName).toBe(
      'Enter a project name.',
    );
    expect(addAccountErrors({ ...VALID, projectId: 'p'.repeat(128) }, [])).toEqual({});
    expect(addAccountErrors({ ...VALID, projectId: 'p'.repeat(129) }, []).projectId).toBe(
      'Use at most 128 characters.',
    );
    expect(addAccountErrors({ ...VALID, projectId: '' }, []).projectId).toBe(
      'Enter the Helius project id.',
    );
    expect(addAccountErrors({ ...VALID, apiKey: 'k'.repeat(16) }, [])).toEqual({});
    expect(addAccountErrors({ ...VALID, apiKey: 'k'.repeat(128) }, [])).toEqual({});
    expect(addAccountErrors({ ...VALID, apiKey: 'k'.repeat(15) }, []).apiKey).toBe(
      'An API key is 16 to 128 characters long.',
    );
    expect(addAccountErrors({ ...VALID, apiKey: 'k'.repeat(129) }, []).apiKey).toBe(
      'An API key is 16 to 128 characters long.',
    );
    expect(addAccountErrors({ ...VALID, apiKey: 'key with spaces 123' }, []).apiKey).toBe(
      'An API key has only letters, digits, hyphens and underscores.',
    );
    expect(addAccountErrors({ ...VALID, apiKey: '' }, []).apiKey).toBe('Enter the API key.');
  });

  it('refuses a name that differs from another only in case, or spans lines', () => {
    expect(projectNameError('research', ['Research'])).toMatch(/ignoring case/);
    expect(projectNameError('Re\nsearch', [])).toMatch(/on one line/);
    expect(projectNameError('Research 2', ['Research'])).toBeNull();
  });
});

describe('add refusals', () => {
  it.each<[string, number, 'projectName' | 'projectId' | 'apiKey', RegExp]>([
    ['ACCOUNT_NAME_TAKEN', 409, 'projectName', /already has this name/],
    ['ACCOUNT_KEY_TAKEN', 409, 'apiKey', /already belongs to another account/],
    ['ACCOUNT_PROJECT_TAKEN', 409, 'projectId', /already belongs to another account/],
    ['ACCOUNT_KEY_REFUSED', 422, 'apiKey', /Helius refused this API key/],
    ['ACCOUNT_WRONG_NETWORK', 422, 'apiKey', /other than Solana mainnet/],
    ['ACCOUNT_PROJECT_MISMATCH', 422, 'projectId', /does not belong to the account of this/],
  ])('puts %s next to its field', (code, status, field, text) => {
    const { fields, form } = addRefusal(refusal(status, code));
    expect(form).toBeNull();
    expect(Object.keys(fields)).toEqual([field]);
    expect(fields[field]).toMatch(text);
  });

  it.each<[string, number, RegExp]>([
    ['ACCOUNT_LIMIT_REACHED', 409, /already 20 accounts/],
    ['PROVIDER_UNAVAILABLE', 502, /could not be reached.*Nothing was saved/],
    ['SECRETS_KEY_NOT_CONFIGURED', 503, /no TRENCHING_SECRETS_KEY/],
    ['LOCAL_ACCESS_REQUIRED', 403, /browser on the server or through its SSH tunnel/],
  ])('puts %s above the form', (code, status, text) => {
    const { fields, form } = addRefusal(refusal(status, code));
    expect(fields).toEqual({});
    expect(form).toMatch(text);
  });

  it('names each invalid field with the backend reason, never a value', () => {
    const { fields, form } = addRefusal(
      refusal(400, 'VALIDATION', { apiKey: 'must be 16 to 128 characters', other: 'x' }),
    );
    expect(form).toBeNull();
    expect(fields).toEqual({
      apiKey: 'The API key is not valid. It must be 16 to 128 characters.',
    });
    // A validation answer that names no field of the form says so above it.
    expect(addRefusal(refusal(400, 'VALIDATION', { other: 'x' })).form).toBe(
      'backend says VALIDATION',
    );
  });

  it('shows anything else as the backend message', () => {
    expect(addRefusal(refusal(500, 'INTERNAL')).form).toBe('backend says INTERNAL');
    expect(addRefusal(new Error('boom')).form).toBe('boom');
  });
});

describe('rename and change refusals', () => {
  it('words a rename refusal', () => {
    expect(renameRefusal(refusal(409, 'ACCOUNT_NAME_TAKEN'))).toMatch(/already has this name/);
    expect(renameRefusal(refusal(404, 'NOT_FOUND'))).toBe('This account was removed meanwhile.');
    expect(
      renameRefusal(refusal(400, 'VALIDATION', { projectName: 'must be 1 to 64 characters' })),
    ).toBe('The name must be 1 to 64 characters.');
  });

  it('words an order that no longer matches the accounts, and the page refusals', () => {
    expect(changeRefusal(refusal(409, 'ACCOUNT_ORDER_MISMATCH'))).toMatch(
      /changed meanwhile.*move the account again/,
    );
    expect(changeRefusal(refusal(403, 'LOCAL_ACCESS_REQUIRED'))).toMatch(/SSH tunnel/);
  });
});
