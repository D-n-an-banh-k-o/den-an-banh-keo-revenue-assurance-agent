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

