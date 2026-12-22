export type MerchantId = string;

export type ViewMode = 'accountant' | 'owner';

export type NavScreen = 'dashboard' | 'audit' | 'channel';

export type BucketType = 'RED' | 'YELLOW' | 'GREEN';

export type PriorityTier = 'P1' | 'P2' | 'P3' | 'P4';

export interface MerchantOption {
  merchantId: MerchantId;
  name: string;
  businessTypeLabel: string;
  bankLabel: string;
  isHousehold: boolean;
  accountMasked: '[ACCOUNT_MASKED]';
}

export interface DashboardOrderItem {
  orderId: string;
  merchantId: MerchantId;
  bucket: BucketType;
  priorityTier: PriorityTier;
  rootCauseCode: string;
  channelOrProvider: string;
  openExposureVnd: number;
  gmvVnd: number;
  approvalRequiredLevels: 0 | 1 | 2;
  isInTransit: boolean;
  expectedPayoutDateLabel?: string;
  graceNote?: string;
  buyerNameMasked: '[BUYER_NAME_MASKED]';
  buyerPhoneMasked: '[PHONE_MASKED]';
  shipAddressMasked: '[ADDRESS_MASKED]';
  accountantSummary: string;
  ownerSummary: string;
  ctaLabelAccountant: string;
  ctaLabelOwner: string;
}

export interface NonSalesItem {
  labelAccountant: string;
  labelOwner: string;
  amountVnd: number;
  noteBadge?: string;
}

export interface AgeingBuckets {
  bucket0To7DaysCount: number;
  bucket0To7DaysVnd: number;
  bucket8To30DaysCount: number;
  bucket8To30DaysVnd: number;
  bucket31To60DaysCount: number;
  bucket31To60DaysVnd: number;
  bucketOver60DaysCount: number;
  bucketOver60DaysVnd: number;
  inTransitCount: number;
  inTransitVnd: number;
}

export interface DashboardKpiSummary {
  totalOrdersCount: number;
  totalRevenueVnd: number;
  connectedChannelsCount: number;
  redExposureVnd: number;
  redCount: number;
  yellowExposureVnd: number;
  yellowCount: number;
  yellowBreakdownLabel: string;
  greenAmountVnd: number;
  greenCount: number;
  matchRate?: number;
  effectiveFeeBps?: number;
  deductionsVnd?: number;
  avgSettlementDays?: number;
  unresolvedCount?: number;
  openExposureVnd?: number;
  customerMoneyExposureVnd?: number;
  merchantReceivableExposureVnd?: number;
  ageingBuckets?: AgeingBuckets;
}

export interface MerchantDashboardData {
  merchant: MerchantOption;
  asOfDate: string;
  kpi: DashboardKpiSummary;
  orders: DashboardOrderItem[];
  nonSalesItems: NonSalesItem[];
  nonSalesAccountMasked: '[ACCOUNT_MASKED]';
  ownerGreeting: string;
}

export interface TenantForbiddenError {
  status: 403;
  code: 'TENANT_ISOLATION_403';
  message: string;
  activeMerchantId: MerchantId;
  requestedMerchantId: MerchantId;
}

export interface EvidenceLayerRow {
  layerName: string;
  sourceDocIds: string;
  expectedAccountant: string;
  expectedOwner: string;
  actualAccountant: string;
  actualOwner: string;
  highlightStatus?: 'danger' | 'warning' | 'ok';
}

export interface OrderDetailData {
  orderId: string;
  merchantId: MerchantId;
  merchantName: string;
  channelOrderRef: string;
  providerLabel: string;
  rootCauseCode: string;
  rootCauseLabelVi: string;
  priorityTier: PriorityTier;
  openExposureVnd: number;
  isInTransit: boolean;
  graceNote?: string;
  approvalRequiredLevels: 0 | 1 | 2;
  changesBooks: boolean;
  contractInfo: string;
  ownerTeamAndSla: string;
  buyerNameMasked: '[BUYER_NAME_MASKED]';
  buyerPhoneMasked: '[PHONE_MASKED]';
  shipAddressMasked: '[ADDRESS_MASKED]';
  accountMasked: '[ACCOUNT_MASKED]';
  evidenceLayers: EvidenceLayerRow[];
  aiExplainAccountant: {
    cause: string;
    proposal: string;
  };
  aiExplainOwner: {
    cause: string;
    proposal: string;
  };
  draftText: string;
  approvalDescription: string;
}

export type AuditEventStatus =
  | 'APPROVED_SIMULATED'
  | 'PENDING_SECOND_APPROVAL'
  | 'PROPOSED'
  | 'REJECTED'
  | 'BLOCKED_409'
  | 'AI_DRAFT'
  | 'CONSENT_GRANTED'
  | 'CONSENT_REVOKED'
  | 'RECON_DONE'
  | 'AUTH_LOGIN'
  | 'AUTH_LOGOUT_REVOKED'
  | 'AUTH_REGISTERED'
  | 'AUTH_REFRESH_REUSE_REVOKED'
  | 'AUTH_REVOKE_ALL'
  | string;

export interface AuditLogEntry {
  logId: string;
  merchantId: MerchantId;
  timestamp: string;
  targetId: string;
  status: AuditEventStatus;
  statusLabel: string;
  evidenceSummary: string;
  approverSummary: string;
  controlNote: string;
  rawJson: Record<string, unknown>;
}

export interface ChannelErrorMetric {
  channelLabel: string;
  errorRatePercent: number;
  barColor: 'red' | 'amber' | 'blue';
}

export interface VpbankProductCard {
  id: string;
  name: string;
  badge: string;
  feeHighlight: string;
  feeSubtext: string;
  description: string;
  whatWouldMakeVpbankBetterVi?: string;
}

export interface ChannelRecommendationBadge {
  channelCode: string;
  action: 'GIU' | 'DOI' | 'THEM' | 'BO';
  rationaleVi: string;
  kpiSnapshot: string;
}

export interface PaymentRailRisk {
  railCode: 'CARD_POS_ECOMP' | 'COD_MARKETPLACE' | 'QR_BANK_TRANSFER';
  railNameVi: string;
  riskLevel: 'LOW' | 'MEDIUM' | 'HIGH';
  analysisVi: string;
}

export interface ChannelAdvisoryData {
  merchantId: MerchantId;
  nonSalesFilteredLabel: string;
  verifiedRevenueVnd: number | null;
  channelErrors: ChannelErrorMetric[];
  aiRecommendation: string;
  vpbankProducts: VpbankProductCard[];
  neobizMigrationNote: string;
  channelRecommendations?: ChannelRecommendationBadge[];
  threePaymentRailsRisk?: PaymentRailRisk[];
  dataGapsAndAssumptions?: string[];
  modelUsed?: string;
  cached?: boolean;
  fallbackUsed?: boolean;
  latencyMs?: number;
  guardrailBlocked?: boolean;
  guardrailCode?: string | null;
  guardrailMessageVi?: string | null;
}

export interface OrderAiExplainResponse {
  orderId: string;
  merchantId: MerchantId;
  viewMode: ViewMode;
  proposalStatus: 'PROPOSED' | 'NO_ACTION';
  causeVi: string;
  proposalVi: string;
  draftText: string;
  evidenceRefs: string[];
  requiredAttachments?: string[];
  modelUsed: string;
  cached: boolean;
  fallbackUsed: boolean;
  latencyMs: number;
}

export interface ApprovalActionResponse {
  requestId?: string;
  merchantId: MerchantId;
  orderId: string;
  status: string;
  requiredLevels: number;
  approver1?: string;
  approver2?: string;
  note?: string;
  auditLogId?: string;
}

export interface ConsentStatusResponse {
  consentId?: string | null;
  merchantId: MerchantId;
  consentGranted: boolean;
  consentedBy?: string | null;
  purpose?: string | null;
  consentedAt?: string | null;
  status: string;
}

export interface VerifiedRevenueResponse {
  merchantId: MerchantId;
  merchantName: string;
  asOfDate: string;
  consentId: string;
  consentedBy: string;
  consentedAt: string;
  verifiedSalesGmvVnd: number;
  verifiedSalesBankInflowVnd: number;
  netVerifiedRevenueVnd?: number;
  excludedNonSalesAbsoluteVnd: number;
  excludedCapitalInjectionVnd: number;
  salesOrdersCount: number;
  matchRate: number;
  settledMatchRate?: number;
  customerMoneyExposureVnd?: number;
  accountMasked: string;
  piiMasked: boolean;
}

