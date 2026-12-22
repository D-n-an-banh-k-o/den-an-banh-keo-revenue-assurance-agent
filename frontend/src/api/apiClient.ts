import { MOCK_DASHBOARDS } from '../mocks/dashboardMock';
import {
  INITIAL_AUDIT_LOGS,
  MOCK_CHANNEL_ADVISORY,
  MOCK_ORDER_DETAILS,
} from '../mocks/screensMock';
import type {
  ApprovalActionResponse,
  AuditLogEntry,
  ChannelAdvisoryData,
  ConsentStatusResponse,
  MerchantDashboardData,
  MerchantId,
  OrderAiExplainResponse,
  OrderDetailData,
  TenantForbiddenError,
  VerifiedRevenueResponse,
  ViewMode,
} from '../types/revenue';
import { sanitizeUiPayload } from '../utils/piiGuard';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL as string | undefined) || 'http://localhost:8080';
// Live Spring Boot (:8080) + FastAPI AI (:8001) by default; opt-in mock only via VITE_USE_MOCK=true
const USE_MOCK = (import.meta.env.VITE_USE_MOCK as string | undefined) === 'true';

export class ApiClientError extends Error {
  readonly status: number;
  readonly code?: string;
  readonly details?: TenantForbiddenError;

  constructor(message: string, status: number, details?: TenantForbiddenError, code?: string) {
    super(message);
    this.name = 'ApiClientError';
    this.status = status;
    this.code = code ?? details?.code;
    this.details = details;
  }
}

async function parseErrorBody(response: Response): Promise<{ message?: string; code?: string }> {
  try {
    const json = (await response.json()) as Record<string, unknown>;
    return {
      message: typeof json.message === 'string' ? json.message : typeof json.detail === 'string' ? json.detail : undefined,
      code: typeof json.code === 'string' ? json.code : undefined,
    };
  } catch {
    return {};
  }
}

/**
 * Fetches merchant dashboard from Spring Boot (:8080) with strict Tenant Isolation
 * (X-Active-Merchant-Id must match URL path merchantId -> otherwise 403 Forbidden).
 */
export async function fetchMerchantDashboard(
  requestedMerchantId: MerchantId,
  activeMerchantId: MerchantId,
  viewMode: ViewMode,
): Promise<MerchantDashboardData> {
  if (USE_MOCK) {
    if (requestedMerchantId !== activeMerchantId) {
      const errPayload: TenantForbiddenError = {
        status: 403,
        code: 'TENANT_ISOLATION_403',
        message: `403 Forbidden: Truy cập chéo bị chặn. Header X-Active-Merchant-Id (${activeMerchantId}) không khớp merchant đang truy vấn (${requestedMerchantId}).`,
        activeMerchantId,
        requestedMerchantId,
      };
      throw new ApiClientError(errPayload.message, 403, errPayload);
    }
    const data = MOCK_DASHBOARDS[requestedMerchantId] ?? MOCK_DASHBOARDS['MCH-018'];
    return sanitizeUiPayload(data);
  }

  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(requestedMerchantId)}/dashboard?view_mode=${viewMode}`,
    {
      method: 'GET',
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': activeMerchantId,
      },
    },
  );

  if (!response.ok) {
    const err = await parseErrorBody(response);
    throw new ApiClientError(
      err.message ?? `Lỗi tải dữ liệu (${response.status})`,
      response.status,
      undefined,
      err.code,
    );
  }

  const raw = (await response.json()) as MerchantDashboardData;
  return sanitizeUiPayload(raw);
}

export async function fetchOrderDetail(
  merchantId: MerchantId,
  orderId: string,
): Promise<OrderDetailData> {
  if (USE_MOCK) {
    const found = MOCK_ORDER_DETAILS[orderId];
    if (!found) {
      throw new ApiClientError(`404 Not Found: Không tìm thấy đơn hàng ${orderId}.`, 404);
    }
    if (found.merchantId !== merchantId) {
      throw new ApiClientError(
        `403 Forbidden: Đơn ${orderId} không thuộc merchant đang chọn (${merchantId}).`,
        403,
      );
    }
    return sanitizeUiPayload(found);
  }
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/orders/${encodeURIComponent(orderId)}`,
    {
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
    },
  );
  if (!response.ok) {
    const err = await parseErrorBody(response);
    throw new ApiClientError(err.message ?? `Không tải được chi tiết đơn (${response.status})`, response.status, undefined, err.code);
  }
  return sanitizeUiPayload((await response.json()) as OrderDetailData);
}

export async function fetchOrderAiExplain(
  merchantId: MerchantId,
  orderId: string,
  viewMode: ViewMode,
): Promise<OrderAiExplainResponse | null> {
  if (USE_MOCK) {
    return null;
  }
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/orders/${encodeURIComponent(orderId)}/explain?view_mode=${viewMode}`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
    },
  );
  if (!response.ok) {
    return null;
  }
  return sanitizeUiPayload((await response.json()) as OrderAiExplainResponse);
}

export async function approveOrderApi(
  merchantId: MerchantId,
  orderId: string,
  payload: { approver1: string; approver2?: string; note?: string },
): Promise<ApprovalActionResponse> {
  if (USE_MOCK) {
    throw new ApiClientError('Mock mode', 404);
  }
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/orders/${encodeURIComponent(orderId)}/approve`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
      body: JSON.stringify({
        approver1: payload.approver1,
        approver2: payload.approver2 || null,
        note: payload.note || '',
      }),
    },
  );
  if (!response.ok) {
    const err = await parseErrorBody(response);
    throw new ApiClientError(
      err.message ?? `Không thể phê duyệt (${response.status})`,
      response.status,
      undefined,
      err.code,
    );
  }
  return sanitizeUiPayload((await response.json()) as ApprovalActionResponse);
}

export async function fetchAuditLogs(merchantId: MerchantId): Promise<AuditLogEntry[]> {
  if (USE_MOCK) {
    return sanitizeUiPayload(INITIAL_AUDIT_LOGS[merchantId] ?? []);
  }
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/audit-logs`,
    {
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
    },
  );
  if (response.status === 404) {
    return [];
  }
  if (!response.ok) {
    const err = await parseErrorBody(response);
    throw new ApiClientError(err.message ?? `Không tải được nhật ký kiểm toán (${response.status})`, response.status, undefined, err.code);
  }
  return sanitizeUiPayload((await response.json()) as AuditLogEntry[]);
}

export async function fetchChannelAdvisory(merchantId: MerchantId): Promise<ChannelAdvisoryData> {
  if (USE_MOCK) {
    return sanitizeUiPayload(MOCK_CHANNEL_ADVISORY[merchantId] ?? MOCK_CHANNEL_ADVISORY['MCH-018']);
  }
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/channel-recommendation`,
    {
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
    },
  );
  if (!response.ok) {
    const err = await parseErrorBody(response);
    throw new ApiClientError(err.message ?? `Không tải được tư vấn kênh (${response.status})`, response.status, undefined, err.code);
  }
  return sanitizeUiPayload((await response.json()) as ChannelAdvisoryData);
}

export async function postChannelAdvisoryGuardrailTest(
  merchantId: MerchantId,
  userPrompt: string,
): Promise<ChannelAdvisoryData> {
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/channel-recommendation`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
      body: JSON.stringify({ userPrompt }),
    },
  );
  if (!response.ok) {
    const err = await parseErrorBody(response);
    throw new ApiClientError(
      err.message ?? `Yêu cầu bị chặn (${response.status})`,
      response.status,
      undefined,
      err.code,
    );
  }
  return sanitizeUiPayload((await response.json()) as ChannelAdvisoryData);
}

export async function fetchConsentStatus(merchantId: MerchantId): Promise<ConsentStatusResponse | null> {
  if (USE_MOCK) {
    return null;
  }
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/consent`,
    {
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
    },
  );
  if (response.status === 404 || !response.ok) {
    return null;
  }
  return sanitizeUiPayload((await response.json()) as ConsentStatusResponse);
}

export async function updateConsentApi(
  merchantId: MerchantId,
  payload: { granted: boolean; consentedBy: string; explicitConfirmed: boolean; purpose?: string },
): Promise<ConsentStatusResponse> {
  if (USE_MOCK) {
    throw new ApiClientError('Mock mode', 404);
  }
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/consent`,
    {
      method: 'POST',
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
      body: JSON.stringify({
        granted: payload.granted,
        consentedBy: payload.consentedBy,
        explicitConfirmed: payload.explicitConfirmed,
        purpose: payload.purpose ?? 'VERIFIED_REVENUE_FINANCING',
      }),
    },
  );
  if (!response.ok) {
    const err = await parseErrorBody(response);
    throw new ApiClientError(err.message ?? `Không cập nhật được Consent (${response.status})`, response.status, undefined, err.code);
  }
  return sanitizeUiPayload((await response.json()) as ConsentStatusResponse);
}

export async function fetchVerifiedRevenueApi(merchantId: MerchantId): Promise<VerifiedRevenueResponse> {
  if (USE_MOCK) {
    throw new ApiClientError('403 CONSENT_REQUIRED_403 (Mock)', 403, undefined, 'CONSENT_REQUIRED_403');
  }
  const response = await fetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/verified-revenue`,
    {
      headers: {
        'Content-Type': 'application/json',
        'X-Active-Merchant-Id': merchantId,
      },
    },
  );
  if (!response.ok) {
    const err = await parseErrorBody(response);
    throw new ApiClientError(
      err.message ?? `Bị chặn xuất Verified Revenue (${response.status})`,
      response.status,
      undefined,
      err.code,
    );
  }
  return sanitizeUiPayload((await response.json()) as VerifiedRevenueResponse);
}
