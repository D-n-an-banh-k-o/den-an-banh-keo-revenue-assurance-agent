/**
 * Format integer VND amount in standard Vietnamese dot-separated format:
 * e.g. 13508000 -> "13.508.000đ", -922807 -> "-922.807đ", 418460 -> "+418.460đ" (when showPlus=true).
 */
export function formatVnd(amount: number, options?: { showPlus?: boolean }): string {
  const absFormatted = Math.abs(Math.trunc(amount)).toLocaleString('de-DE');
  if (amount < 0) {
    return `-${absFormatted}đ`;
  }
  if (amount > 0 && options?.showPlus) {
    return `+${absFormatted}đ`;
  }
  return `${absFormatted}đ`;
}

/**
 * Format ISO-8601 audit timestamp into compact Vietnamese "dd/MM/yyyy HH:mm:ss".
 * Preserves friendly labels such as "Vừa xong" or pre-formatted strings.
 */
export function formatAuditTimestamp(iso: string): string {
  if (!iso) return '';
  const m = iso.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}:\d{2}:\d{2})/);
  if (m) {
    return `${m[3]}/${m[2]}/${m[1]} ${m[4]}`;
  }
  return iso;
}

