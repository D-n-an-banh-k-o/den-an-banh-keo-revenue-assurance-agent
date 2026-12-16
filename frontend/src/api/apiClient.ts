import { MOCK_DASHBOARDS } from '../mocks/dashboardMock';
import {
  INITIAL_AUDIT_LOGS,
  MOCK_CHANNEL_ADVISORY,
  MOCK_ORDER_DETAILS,
} from '../mocks/screensMock';
import type {
  AuditLogEntry,
  ChannelAdvisoryData,
  MerchantDashboardData,
  MerchantId,
  OrderDetailData,
  TenantForbiddenError,
} from '../types/revenue';
import { sanitizeUiPayload } from '../utils/piiGuard';

const API_BASE_URL = (import.meta.env.VITE_API_BASE_URL as string | undefined) || 'http://localhost:8080';
const USE_MOCK = (import.meta.env.VITE_USE_MOCK as string | undefined) !== 'false';

export class ApiClientError extends Error {
  readonly status: number;
  readonly details?: TenantForbiddenError;

  constructor(message: string, status: number, details?: TenantForbiddenError) {
    super(message);
    this.name = 'ApiClientError';
    this.status = status;
    this.details = details;
  }
}

/**
 * Fetches merchant dashboard from Spring Boot (:8080) with strict Tenant Isolation
 * (X-Active-Merchant-Id must match URL path merchantId -> otherwise 403 Forbidden).
 */
export async function fetchMerchantDashboard(
  requestedMerchantId: MerchantId,
  activeMerchantId: MerchantId,
  viewMode: 'accountant' | 'owner',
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
    const data = MOCK_DASHBOARDS[requestedMerchantId];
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

  if (response.status === 403) {
    throw new ApiClientError(
      `403 Forbidden: Truy cập chéo merchant (${requestedMerchantId}) bị Spring Boot từ chối.`,
      403,
    );
  }
  if (!response.ok) {
    throw new ApiClientError(`Lỗi tải dữ liệu (${response.status})`, response.status);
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
    throw new ApiClientError(`Không tải được chi tiết đơn (${response.status})`, response.status);
  }
  return sanitizeUiPayload((await response.json()) as OrderDetailData);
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
  if (!response.ok) {
    throw new ApiClientError(`Không tải được nhật ký kiểm toán (${response.status})`, response.status);
  }
  return sanitizeUiPayload((await response.json()) as AuditLogEntry[]);
}

export async function fetchChannelAdvisory(merchantId: MerchantId): Promise<ChannelAdvisoryData> {
  if (USE_MOCK) {
    return sanitizeUiPayload(MOCK_CHANNEL_ADVISORY[merchantId]);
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
    throw new ApiClientError(`Không tải được tư vấn kênh (${response.status})`, response.status);
  }
  return sanitizeUiPayload((await response.json()) as ChannelAdvisoryData);
}

