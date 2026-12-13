import { ApiError, errorMessage } from '../../api/client';
import { MAX_ACCOUNTS } from '../solana/rpcAccounts';

/** The backend's field limits (plan 2026-12-10, Rule 1). */
export const NAME_MAX = 64;
export const PROJECT_ID_MAX = 128;
export const KEY_MIN = 16;
export const KEY_MAX = 128;
const KEY_PATTERN = /^[A-Za-z0-9_-]+$/;
// eslint-disable-next-line no-control-regex
const CONTROL_CHARS = /[\u0000-\u001f\u007f]/;

export type AccountField = 'projectName' | 'projectId' | 'apiKey';
export type AccountFieldErrors = Partial<Record<AccountField, string>>;

export interface AddAccountValues {
  projectName: string;
  projectId: string;
  apiKey: string;
}

const TAKEN_NAME = 'Another account already has this name. Names are compared ignoring case.';

/** What is wrong with a project name, or null; `others` are the names of the other accounts. */
export function projectNameError(value: string, others: string[]): string | null {
  const name = value.trim();
  if (name.length === 0) return 'Enter a project name.';
  if (name.length > NAME_MAX) return `Use at most ${NAME_MAX} characters.`;
  if (CONTROL_CHARS.test(name)) return 'Use letters, digits and punctuation only, on one line.';
  if (others.some((other) => other.trim().toLowerCase() === name.toLowerCase())) return TAKEN_NAME;
  return null;
}

/**
 * The checks the backend makes before it asks Helius, made here first so a typo is caught without a request. The
 * backend checks again and stays the authority.
 */
export function addAccountErrors(
  values: AddAccountValues,
  existingNames: string[],
): AccountFieldErrors {
  const errors: AccountFieldErrors = {};
  const name = projectNameError(values.projectName, existingNames);
  if (name) errors.projectName = name;
  const projectId = values.projectId.trim();
  if (projectId.length === 0) errors.projectId = 'Enter the Helius project id.';
  else if (projectId.length > PROJECT_ID_MAX)
    errors.projectId = `Use at most ${PROJECT_ID_MAX} characters.`;
  const apiKey = values.apiKey.trim();
  if (apiKey.length === 0) errors.apiKey = 'Enter the API key.';
  else if (apiKey.length < KEY_MIN || apiKey.length > KEY_MAX)
    errors.apiKey = `An API key is ${KEY_MIN} to ${KEY_MAX} characters long.`;
  else if (!KEY_PATTERN.test(apiKey))
    errors.apiKey = 'An API key has only letters, digits, hyphens and underscores.';
  return errors;
}

/** Where a refusal belongs: next to one or more fields, or above the form. */
export interface Refusal {
  fields: AccountFieldErrors;
  form: string | null;
}

const FIELD_WORDS: Record<AccountField, string> = {
  projectName: 'The project name is not valid.',
  projectId: 'The project id is not valid.',
  apiKey: 'The API key is not valid.',
};

const KNOWN_FIELDS = Object.keys(FIELD_WORDS) as AccountField[];

/** A 400 `VALIDATION`: each named field gets the backend's reason, which names the field and never its value. */
function validationRefusal(error: ApiError): Refusal {
  const fields: AccountFieldErrors = {};
  for (const field of KNOWN_FIELDS) {
    const reason = error.fields[field];
    if (reason) fields[field] = `${FIELD_WORDS[field]} It ${reason}.`.replace(/\.\.$/, '.');
  }
  return Object.keys(fields).length > 0
    ? { fields, form: null }
    : { fields, form: errorMessage(error) };
}

/** Refusals that are about the page, not a field; shared by every change to the accounts. */
function pageRefusal(code: string): string | null {
  switch (code) {
    case 'SECRETS_KEY_NOT_CONFIGURED':
      return 'The server has no TRENCHING_SECRETS_KEY, so accounts cannot be added or changed. Nothing was saved.';
    case 'LOCAL_ACCESS_REQUIRED':
      return 'Accounts can only be changed from a browser on the server or through its SSH tunnel, not through the public preview. Nothing was saved.';
    default:
      return null;
  }
}

/** An add's refusal in plain words, placed next to the field it is about. */
export function addRefusal(error: unknown): Refusal {
  if (!(error instanceof ApiError)) return { fields: {}, form: errorMessage(error) };
  const page = pageRefusal(error.code);
  if (page) return { fields: {}, form: page };
  switch (error.code) {
    case 'VALIDATION':
      return validationRefusal(error);
    case 'ACCOUNT_NAME_TAKEN':
      return { fields: { projectName: TAKEN_NAME }, form: null };
    case 'ACCOUNT_KEY_TAKEN':
      return { fields: { apiKey: 'This API key already belongs to another account.' }, form: null };
    case 'ACCOUNT_PROJECT_TAKEN':
      return {
        fields: { projectId: 'This project id already belongs to another account.' },
        form: null,
      };
    case 'ACCOUNT_KEY_REFUSED':
      return {
        fields: {
          apiKey:
            'Helius refused this API key. Check it in the Helius dashboard; it may have been replaced or deleted.',
        },
        form: null,
      };
    case 'ACCOUNT_WRONG_NETWORK':
      return {
        fields: {
          apiKey:
            'This key answers for a network other than Solana mainnet, so the bot cannot use it.',
        },
        form: null,
      };
    case 'ACCOUNT_PROJECT_MISMATCH':
      return {
        fields: {
          projectId:
            'Helius says this project id does not belong to the account of this API key. Use the project id shown next to the key in the Helius dashboard.',
        },
        form: null,
      };
    case 'ACCOUNT_LIMIT_REACHED':
      return {
        fields: {},
        form: `There are already ${MAX_ACCOUNTS} accounts, the most the bot keeps. Remove one before adding another.`,
      };
    case 'PROVIDER_UNAVAILABLE':
      return {
        fields: {},
        form: 'Helius could not be reached to check the key. Nothing was saved; try again in a moment.',
      };
    default:
      return { fields: {}, form: errorMessage(error) };
  }
}

/** A rename's refusal in plain words: about the name, or about the page. */
export function renameRefusal(error: unknown): string {
  if (!(error instanceof ApiError)) return errorMessage(error);
  const page = pageRefusal(error.code);
  if (page) return page;
  if (error.code === 'ACCOUNT_NAME_TAKEN') return TAKEN_NAME;
  if (error.code === 'VALIDATION' && error.fields.projectName)
    return `The name ${error.fields.projectName}.`;
  if (error.status === 404) return 'This account was removed meanwhile.';
  return errorMessage(error);
}

/** A reorder's or removal's refusal in plain words. */
export function changeRefusal(error: unknown): string {
  if (!(error instanceof ApiError)) return errorMessage(error);
  const page = pageRefusal(error.code);
  if (page) return page;
  if (error.code === 'ACCOUNT_ORDER_MISMATCH')
    return 'The accounts changed meanwhile, so the order was not saved. The list has been reloaded; move the account again.';
  return errorMessage(error);
}
