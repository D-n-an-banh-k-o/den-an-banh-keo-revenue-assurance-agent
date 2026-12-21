import { MOCK_DASHBOARDS } from '../mocks/dashboardMock';
import {
  INITIAL_AUDIT_LOGS,
  MOCK_CHANNEL_ADVISORY,
  MOCK_ORDER_DETAILS,
} from '../mocks/screensMock';
import type { AuthTokenResponse, LoginPayload, RegisterPayload } from '../types/auth';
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
export const USE_MOCK_API = (import.meta.env.VITE_USE_MOCK as string | undefined) === 'true';

// Keep Access JWT strictly in memory (never localStorage) to mitigate XSS token theft
let accessTokenMemory: string | null = null;
let inflightRefresh: Promise<AuthTokenResponse | null> | null = null;
let onUnauthorizedHandler: ((message?: string) => void) | null = null;

export function setUnauthorizedHandler(handler: ((message?: string) => void) | null): void {
  onUnauthorizedHandler = handler;
}

export function clearAuthMemory(): void {
  accessTokenMemory = null;
}

export function getAccessToken(): string | null {
  return accessTokenMemory;
}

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
 * Single-flight refresh lock so concurrent 401 responses trigger at most one
 * /api/auth/refresh call (prevents false refresh token reuse detection).
 */
export async function refreshSessionApi(): Promise<AuthTokenResponse | null> {
  if (USE_MOCK_API) {
    return null;
  }
  if (inflightRefresh) {
    return inflightRefresh;
  }
  inflightRefresh = (async () => {
    try {
      const res = await fetch(`${API_BASE_URL}/api/auth/refresh`, {
        method: 'POST',
        credentials: 'include',
        headers: { 'Content-Type': 'application/json' },
      });
      if (!res.ok) {
        accessTokenMemory = null;
        return null;
      }
      const data = sanitizeUiPayload((await res.json()) as AuthTokenResponse);
      accessTokenMemory = data.accessToken;
      return data;
    } catch {
      accessTokenMemory = null;
      return null;
    } finally {
      inflightRefresh = null;
    }
  })();
  return inflightRefresh;
}

export async function loginApi(payload: LoginPayload): Promise<AuthTokenResponse> {
  const res = await fetch(`${API_BASE_URL}/api/auth/login`, {
    method: 'POST',
    credentials: 'include',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  });
  if (!res.ok) {
    const err = await parseErrorBody(res);
    throw new ApiClientError(err.message ?? `Đăng nhập thất bại (${res.status})`, res.status, undefined, err.code);
  }
  const data = sanitizeUiPayload((await res.json()) as AuthTokenResponse);
  accessTokenMemory = data.accessToken;
  return data;
}

export async function registerApi(payload: RegisterPayload): Promise<AuthTokenResponse> {
  const res = await fetch(`${API_BASE_URL}/api/auth/register`, {
    method: 'POST',
    credentials: 'include',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(payload),
  });
  if (!res.ok) {
    const err = await parseErrorBody(res);
    throw new ApiClientError(err.message ?? `Đăng ký thất bại (${res.status})`, res.status, undefined, err.code);
  }
  const data = sanitizeUiPayload((await res.json()) as AuthTokenResponse);
  accessTokenMemory = data.accessToken;
  return data;
}

export async function logoutApi(): Promise<void> {
  try {
    await fetch(`${API_BASE_URL}/api/auth/logout`, {
      method: 'POST',
      credentials: 'include',
      headers: {
        'Content-Type': 'application/json',
        ...(accessTokenMemory ? { Authorization: `Bearer ${accessTokenMemory}` } : {}),
      },
    });
  } finally {
    accessTokenMemory = null;
  }
}

export async function logoutAllApi(): Promise<void> {
  try {
    await fetch(`${API_BASE_URL}/api/auth/logout-all`, {
      method: 'POST',
      credentials: 'include',
      headers: {
        'Content-Type': 'application/json',
        ...(accessTokenMemory ? { Authorization: `Bearer ${accessTokenMemory}` } : {}),
      },
    });
  } finally {
    accessTokenMemory = null;
  }
}

async function authorizedFetch(url: string, init: RequestInit = {}): Promise<Response> {
  const buildHeaders = (): Record<string, string> => {
    const base: Record<string, string> = {
      'Content-Type': 'application/json',
      ...(init.headers as Record<string, string> | undefined),
    };
    if (accessTokenMemory) {
      base['Authorization'] = `Bearer ${accessTokenMemory}`;
    }
    return base;
  };

  let response = await fetch(url, {
    ...init,
    credentials: 'include',
    headers: buildHeaders(),
  });

  if (response.status === 401) {
    const refreshed = await refreshSessionApi();
    if (refreshed) {
      response = await fetch(url, {
        ...init,
        credentials: 'include',
        headers: buildHeaders(),
      });
    } else {
      const err = await parseErrorBody(response);
      accessTokenMemory = null;
      onUnauthorizedHandler?.(err.message ?? 'Phiên đăng nhập đã hết hạn hoặc bị thu hồi.');
      throw new ApiClientError(
        err.message ?? '401 Unauthorized: Phiên đăng nhập đã hết hạn hoặc bị thu hồi.',
        401,
        undefined,
        err.code ?? 'UNAUTHORIZED_401',
      );
    }
  }

  return response;
}

/**
 * Fetches merchant dashboard from Spring Boot (:8080) with strict Tenant Isolation.
 */
export async function fetchMerchantDashboard(
  requestedMerchantId: MerchantId,
  activeMerchantId: MerchantId,
  viewMode: ViewMode,
): Promise<MerchantDashboardData> {
  if (USE_MOCK_API) {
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

  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(requestedMerchantId)}/dashboard?view_mode=${viewMode}`,
    {
      method: 'GET',
      headers: {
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
  if (USE_MOCK_API) {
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
  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/orders/${encodeURIComponent(orderId)}`,
    {
      headers: {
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
  if (USE_MOCK_API) {
    return null;
  }
  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/orders/${encodeURIComponent(orderId)}/explain?view_mode=${viewMode}`,
    {
      method: 'POST',
      headers: {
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
  if (USE_MOCK_API) {
    throw new ApiClientError('Mock mode', 404);
  }
  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/orders/${encodeURIComponent(orderId)}/approve`,
    {
      method: 'POST',
      headers: {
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
  if (USE_MOCK_API) {
    return sanitizeUiPayload(INITIAL_AUDIT_LOGS[merchantId] ?? []);
  }
  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/audit-logs`,
    {
      headers: {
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
  if (USE_MOCK_API) {
    return sanitizeUiPayload(MOCK_CHANNEL_ADVISORY[merchantId] ?? MOCK_CHANNEL_ADVISORY['MCH-018']);
  }
  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/channel-recommendation`,
    {
      headers: {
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

export async function fetchConsentStatus(merchantId: MerchantId): Promise<ConsentStatusResponse | null> {
  if (USE_MOCK_API) {
    return null;
  }
  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/consent`,
    {
      headers: {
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
  if (USE_MOCK_API) {
    throw new ApiClientError('Mock mode', 404);
  }
  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/consent`,
    {
      method: 'POST',
      headers: {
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
  if (USE_MOCK_API) {
    throw new ApiClientError('403 CONSENT_REQUIRED_403 (Mock)', 403, undefined, 'CONSENT_REQUIRED_403');
  }
  const response = await authorizedFetch(
    `${API_BASE_URL}/api/merchants/${encodeURIComponent(merchantId)}/verified-revenue`,
    {
      headers: {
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
