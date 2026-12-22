import { AlertTriangle } from 'lucide-react';
import { useEffect, useState } from 'react';
import {
  ApiClientError,
  fetchAuditLogs,
  fetchChannelAdvisory,
  fetchConsentStatus,
  fetchMerchantDashboard,
  fetchOrderDetail,
} from './api/apiClient';
import { AppShell } from './components/AppShell';
import { AuditTrailPage } from './pages/AuditTrailPage';
import { ChannelAdvisoryPage } from './pages/ChannelAdvisoryPage';
import { DashboardPage } from './pages/DashboardPage';
import { OrderDetailPage } from './pages/OrderDetailPage';
import type {
  AuditLogEntry,
  ChannelAdvisoryData,
  MerchantDashboardData,
  MerchantId,
  NavScreen,
  OrderDetailData,
  ViewMode,
} from './types/revenue';
import { sanitizeUiPayload } from './utils/piiGuard';

export function App() {
  const [activeMerchantId, setActiveMerchantId] = useState<MerchantId>('MCH-018');
  const [viewMode, setViewMode] = useState<ViewMode>('accountant');
  const [activeNav, setActiveNav] = useState<NavScreen>('dashboard');

  const [dashboard, setDashboard] = useState<MerchantDashboardData | null>(null);
  const [orderDetail, setOrderDetail] = useState<OrderDetailData | null>(null);
  const [auditLogsByMerchant, setAuditLogsByMerchant] = useState<
    Partial<Record<MerchantId, AuditLogEntry[]>>
  >({});
  const [channelAdvisory, setChannelAdvisory] = useState<ChannelAdvisoryData | null>(null);
  const [consentByMerchant, setConsentByMerchant] = useState<Partial<Record<MerchantId, string>>>({});

  const [loading, setLoading] = useState<boolean>(true);
  const [errorMsg, setErrorMsg] = useState<string | null>(null);
  const [selectedOrderId, setSelectedOrderId] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    setLoading(true);
    setErrorMsg(null);
    setSelectedOrderId(null);
    setOrderDetail(null);

    Promise.all([
      fetchMerchantDashboard(activeMerchantId, activeMerchantId, viewMode),
      fetchAuditLogs(activeMerchantId),
      fetchConsentStatus(activeMerchantId),
    ])
      .then(([dashRes, logsRes, consentRes]) => {
        if (!cancelled) {
          setDashboard(dashRes);
          setAuditLogsByMerchant((prev) => ({
            ...prev,
            [activeMerchantId]: logsRes.length > 0 ? logsRes : (prev[activeMerchantId] ?? []),
          }));
          if (consentRes) {
            setConsentByMerchant((prev) => {
              const next = { ...prev };
              if (consentRes.consentGranted && consentRes.consentedBy) {
                next[activeMerchantId] = consentRes.consentedBy;
              } else {
                delete next[activeMerchantId];
              }
              return next;
            });
          }
          setLoading(false);
        }
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setErrorMsg(err instanceof Error ? err.message : 'Không thể tải dữ liệu đối soát.');
          setLoading(false);
        }
      });

    return () => {
      cancelled = true;
    };
  }, [activeMerchantId, viewMode]);

  // Independent effect for Branch 2 Channel Advisory so cold AI calls never block Dashboard (< 200ms)
  useEffect(() => {
    let cancelled = false;
    setChannelAdvisory(null);
    fetchChannelAdvisory(activeMerchantId)
      .then((advisoryRes) => {
        if (!cancelled) {
          setChannelAdvisory(advisoryRes);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setChannelAdvisory(null);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [activeMerchantId]);

  useEffect(() => {
    if (!selectedOrderId) {
      setOrderDetail(null);
      return;
    }
    let cancelled = false;
    fetchOrderDetail(activeMerchantId, selectedOrderId)
      .then((res) => {
        if (!cancelled) {
          setOrderDetail(res);
        }
      })
      .catch((err: unknown) => {
        if (!cancelled) {
          setErrorMsg(err instanceof Error ? err.message : 'Không thể tải chi tiết đơn hàng.');
        }
      });
    return () => {
      cancelled = true;
    };
  }, [activeMerchantId, selectedOrderId]);

  const handleAppendAuditLog = (entry: AuditLogEntry) => {
    const safeEntry = sanitizeUiPayload(entry);
    setAuditLogsByMerchant((prev) => ({
      ...prev,
      [safeEntry.merchantId]: [safeEntry, ...(prev[safeEntry.merchantId] ?? [])],
    }));
    // Refresh from Spring Boot immutable audit_logs if available
    void fetchAuditLogs(safeEntry.merchantId)
      .then((logs) => {
        if (logs.length > 0) {
          setAuditLogsByMerchant((prev) => ({ ...prev, [safeEntry.merchantId]: logs }));
        }
      })
      .catch(() => {
        // Keep optimistic local audit log if backend audit endpoint is unavailable
      });
  };

  const handleSimulateCrossTenant403 = async () => {
    const otherMerchant: MerchantId = activeMerchantId === 'MCH-011' ? 'MCH-018' : 'MCH-011';
    try {
      await fetchMerchantDashboard(otherMerchant, activeMerchantId, viewMode);
    } catch (err: unknown) {
      if (err instanceof ApiClientError && err.status === 403) {
        setErrorMsg(err.message);
      }
    }
  };

  const currentAuditLogs = auditLogsByMerchant[activeMerchantId] ?? [];

  return (
    <AppShell
      activeMerchantId={activeMerchantId}
      activeMerchant={dashboard?.merchant}
      onSelectMerchant={(id) => {
        setActiveMerchantId(id);
        setSelectedOrderId(null);
      }}
      viewMode={viewMode}
      onChangeViewMode={setViewMode}
      activeNav={activeNav}
      onSelectNav={(nav) => {
        setSelectedOrderId(null);
        setActiveNav(nav);
      }}
      asOfDate={dashboard?.asOfDate ?? '02/12/2026'}
      onSimulateCrossTenant403={handleSimulateCrossTenant403}
    >
      {errorMsg && (
        <div
          role="alert"
          className="mb-4 flex items-center justify-between gap-3 rounded-xl border border-red-300 bg-red-50 px-4 py-3 text-[13px] text-red-900"
        >
          <div className="flex items-center gap-2">
            <AlertTriangle className="h-4 w-4 shrink-0 text-red-700" aria-hidden="true" />
            <span>{errorMsg}</span>
          </div>
          <button
            type="button"
            onClick={() => setErrorMsg(null)}
            className="rounded-md border border-red-300 bg-white px-2.5 py-1 text-[13px] font-medium text-red-800 hover:bg-red-100"
          >
            Đóng
          </button>
        </div>
      )}

      {selectedOrderId && orderDetail ? (
        <OrderDetailPage
          key={orderDetail.orderId}
          order={orderDetail}
          viewMode={viewMode}
          onBack={() => setSelectedOrderId(null)}
          onAppendAuditLog={handleAppendAuditLog}
          onGoToAudit={() => {
            setSelectedOrderId(null);
            setActiveNav('audit');
          }}
        />
      ) : activeNav === 'dashboard' ? (
        loading || !dashboard ? (
          <div className="rounded-xl border border-slate-200 bg-white p-8 text-center text-[14px] text-slate-500">
            Đang tải dữ liệu đối soát...
          </div>
        ) : (
          <DashboardPage
            data={dashboard}
            viewMode={viewMode}
            onInspectOrder={(orderId) => setSelectedOrderId(orderId)}
          />
        )
      ) : activeNav === 'audit' ? (
        <AuditTrailPage key={activeMerchantId} logs={currentAuditLogs} />
      ) : channelAdvisory ? (
        <ChannelAdvisoryPage
          key={activeMerchantId}
          data={channelAdvisory}
          isHousehold={dashboard?.merchant.isHousehold ?? false}
          consentGrantedBy={consentByMerchant[activeMerchantId] ?? null}
          onGrantConsent={(signerName, log) => {
            setConsentByMerchant((prev) => ({ ...prev, [activeMerchantId]: signerName }));
            handleAppendAuditLog(log);
          }}
          onRevokeConsent={(log) => {
            setConsentByMerchant((prev) => {
              const next = { ...prev };
              delete next[activeMerchantId];
              return next;
            });
            handleAppendAuditLog(log);
          }}
          onGoToAudit={() => setActiveNav('audit')}
        />
      ) : (
        <div className="rounded-xl border border-slate-200 bg-white p-8 text-center text-[14px] text-slate-500">
          Đang tải dữ liệu tư vấn kênh...
        </div>
      )}
    </AppShell>
  );
}

export default App;
