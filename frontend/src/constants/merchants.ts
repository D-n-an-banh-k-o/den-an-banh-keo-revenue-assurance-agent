import type { MerchantOption } from '../types/revenue';

export const MERCHANT_OPTIONS: MerchantOption[] = [
  {
    merchantId: 'MCH-011',
    name: 'Denim Dust Studio',
    businessTypeLabel: 'SME • Vietcombank',
    bankLabel: 'Vietcombank',
    isHousehold: false,
    accountMasked: '[ACCOUNT_MASKED]',
  },
  {
    merchantId: 'MCH-018',
    name: 'Organic Góc Bếp',
    businessTypeLabel: 'SME • TPBank',
    bankLabel: 'TPBank',
    isHousehold: false,
    accountMasked: '[ACCOUNT_MASKED]',
  },
  {
    merchantId: 'MCH-002',
    name: 'Bún Bò Cô Ba',
    businessTypeLabel: 'Hộ KD • Techcombank',
    bankLabel: 'Techcombank',
    isHousehold: true,
    accountMasked: '[ACCOUNT_MASKED]',
  },
];
