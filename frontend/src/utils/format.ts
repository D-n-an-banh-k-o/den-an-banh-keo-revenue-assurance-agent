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

const ROOT_CAUSE_LABEL_VI: Record<string, string> = {
  DUPLICATE_CAPTURE: 'Bị trừ tiền 2 lần',
  CANCEL_NOT_REFUNDED: 'Đơn hủy chưa hoàn khách',
  CHARGEBACK: 'Bị ghi nợ tranh chấp thẻ',
  FALSE_PAYMENT_SUCCESS: 'POS báo thành công nhưng chưa có tiền',
  CASH_DRAWER_SHORT: 'Tiền mặt cuối ca bị thiếu',
  COD_NOT_REMITTED: 'COD đã thu nhưng chưa nộp về',
  SETTLEMENT_LATE: 'Quá hạn quyết toán',
  PROVIDER_HOLD: 'Nhà cung cấp đang giữ tiền',
  FEE_OVERCHARGE: 'Phí cao hơn hợp đồng',
  SHIPPING_OMITTED: 'Thiếu tiền ship trong quyết toán',
  PAYOUT_NETTING: 'Bị phạt dù giao đúng hạn',
  PARTIAL_PAYMENT: 'Khách thanh toán thiếu',
  ORDER_MAPPING_ERROR: 'Gắn nhầm mã đơn',
  TRANSFER_UNMATCHED: 'Chuyển khoản chưa khớp đơn',
  REFUND_NOT_SYNCED: 'Đã hoàn tiền nhưng sổ chưa đảo',
  STALE_FEE_SCHEDULE: 'Sổ nội bộ dùng biểu phí cũ',
  FEE_NOT_ACCRUED: 'Chưa hạch toán phí cổng',
  COMMISSION_NOT_ACCRUED: 'Chưa hạch toán hoa hồng sàn',
  WITHHOLDING_NOT_ACCRUED: 'Chưa ghi khoản khấu trừ',
  PLATFORM_SUBSIDY_MISSING: 'Chưa ghi trợ giá sàn',
  IN_TRANSIT: 'Đang về đúng hạn',
  NONE: 'Khớp hoàn toàn',
};

const PRIORITY_LABEL_VI: Record<string, string> = {
  P1: 'Ưu tiên 1',
  P2: 'Ưu tiên 2',
  P3: 'Sổ sách',
  P4: 'Theo dõi',
};

export function formatRootCauseBadge(priorityTier: string, rootCauseCode: string): string {
  const priorityLabel = PRIORITY_LABEL_VI[priorityTier] ?? priorityTier;
  const causeLabel = ROOT_CAUSE_LABEL_VI[rootCauseCode] ?? rootCauseCode;
  return `${priorityLabel} • ${causeLabel}`;
}

export function formatChannelProviderOnly(channelOrProvider: string): string {
  const parts = channelOrProvider
    .split('•')
    .map((p) => p.trim())
    .filter(Boolean);
  if (parts.length >= 2) {
    return `${parts[0]} • ${parts[1]}`;
  }
  return channelOrProvider;
}

export function formatMaskedDisplay(
  value: string | undefined,
  kind: 'buyer' | 'account' | 'phone' | 'address' = 'account',
): string {
  const trimmed = (value ?? '').trim();
  if (!trimmed || trimmed === '[ACCOUNT_MASKED]') {
    return '•••• (Đã bảo mật)';
  }
  if (trimmed === '[BUYER_NAME_MASKED]') {
    return 'Đã ẩn danh';
  }
  if (trimmed === '[PHONE_MASKED]') {
    return 'SĐT đã ẩn danh';
  }
  if (trimmed === '[ADDRESS_MASKED]') {
    return 'Địa chỉ đã ẩn danh';
  }
  return kind === 'account' ? trimmed : trimmed;
}

export function humanizeOverviewSummary(text: string): string {
  if (!text) return '';
  return text
    .replace(/\[BUYER_NAME_MASKED\]/g, '(Đã ẩn danh)')
    .replace(/\[ACCOUNT_MASKED\]/g, '•••• (Đã bảo mật)')
    .replace(/\[PHONE_MASKED\]/g, '(SĐT ẩn danh)')
    .replace(/\[ADDRESS_MASKED\]/g, '(Địa chỉ ẩn danh)')
    .replace(/\[Assumption\]/gi, '')
    .replace(/\s*\(RULE-\d+\)/gi, '')
    .replace(/(\d{4})-(\d{2})-(\d{2})/g, '$3/$2/$1')
    .replace(/(chênh lệch|dự kiến|\+1 ngày ân hạn)=/gi, '$1 ')
    .replace(/(-?\d{4,})\s*VND\b/g, (_, numStr: string) => {
      const n = Number(numStr);
      return Number.isFinite(n) ? formatVnd(n) : `${numStr}đ`;
    })
    .replace(/\s{2,}/g, ' ')
    .trim();
}

export function humanizeCtaLabel(label: string): string {
  return label.replace(/\s*\(→\s*Màn\s*\d+\)/gi, '').trim();
}

