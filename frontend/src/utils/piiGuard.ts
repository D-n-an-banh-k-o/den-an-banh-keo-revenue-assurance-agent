/**
 * UI-layer Zero-PII defense-in-depth guard.
 * Ensures only the 4 standardized masked tokens appear on screen and strips any accidental raw PII.
 */

export const PII_TOKENS = {
  BUYER_NAME: '[BUYER_NAME_MASKED]',
  PHONE: '[PHONE_MASKED]',
  ADDRESS: '[ADDRESS_MASKED]',
  ACCOUNT: '[ACCOUNT_MASKED]',
} as const;

const RE_EMAIL = /[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}/g;
const RE_PHONE_FULL = /(?:\+84|84|0)(?:3|5|7|8|9)\d{8}\b/g;
const RE_PHONE_PARTIAL = /\b0\d{1,2}[*\-xX]{2,5}(?:[*\-xX]{2,5}|\d{3,4})\b/g;
const RE_LABELED_ACCOUNT = /\b(?:STK|TK|so tai khoan|account)\s*[:#-]?\s*\d{8,16}\b/gi;
const RE_RAW_BANK_ACCOUNT = /\b\d{10,16}\b(?!\s*(?:VND|vnd|đ|d)\b)/g;

const SAFE_ID_KEYS = new Set([
  'end_to_end_id',
  'bank_ref',
  'provider_txn_id',
  'timestamp',
  'created_at',
  'updated_at',
  'computed_at',
]);

const PII_KEY_MAP: Record<string, string> = {
  customer_name: PII_TOKENS.BUYER_NAME,
  payer_name: PII_TOKENS.BUYER_NAME,
  buyerName: PII_TOKENS.BUYER_NAME,
  email: PII_TOKENS.BUYER_NAME,
  customer_email: PII_TOKENS.BUYER_NAME,
  contact_email: PII_TOKENS.BUYER_NAME,
  customer_phone: PII_TOKENS.PHONE,
  customer_phone_masked: PII_TOKENS.PHONE,
  phone: PII_TOKENS.PHONE,
  address: PII_TOKENS.ADDRESS,
  ship_city: PII_TOKENS.ADDRESS,
  ship_address: PII_TOKENS.ADDRESS,
  delivery_address: PII_TOKENS.ADDRESS,
  account_no: PII_TOKENS.ACCOUNT,
  bank_account_no: PII_TOKENS.ACCOUNT,
  payer_account_no: PII_TOKENS.ACCOUNT,
};

export function maskUiText(text: string): string {
  return text
    .replace(RE_EMAIL, PII_TOKENS.BUYER_NAME)
    .replace(RE_PHONE_FULL, PII_TOKENS.PHONE)
    .replace(RE_PHONE_PARTIAL, PII_TOKENS.PHONE)
    .replace(RE_LABELED_ACCOUNT, PII_TOKENS.ACCOUNT)
    .replace(RE_RAW_BANK_ACCOUNT, PII_TOKENS.ACCOUNT);
}

export function sanitizeUiPayload<T>(payload: T, currentKey?: string): T {
  if (payload === null || payload === undefined) {
    return payload;
  }
  if (typeof payload === 'string') {
    if (currentKey && SAFE_ID_KEYS.has(currentKey)) {
      return payload;
    }
    if (currentKey && currentKey in PII_KEY_MAP) {
      return PII_KEY_MAP[currentKey] as unknown as T;
    }
    return maskUiText(payload) as unknown as T;
  }
  if (Array.isArray(payload)) {
    return payload.map((item) => sanitizeUiPayload(item)) as unknown as T;
  }
  if (typeof payload === 'object') {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(payload as Record<string, unknown>)) {
      out[k] = sanitizeUiPayload(v, k);
    }
    return out as T;
  }
  return payload;
}

