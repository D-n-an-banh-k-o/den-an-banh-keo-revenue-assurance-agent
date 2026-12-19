import {
  AlertTriangle,
  ArrowLeft,
  Check,
  CheckCircle2,
  Clock,
  Copy,
  Lock,
} from 'lucide-react';
import { useEffect, useState } from 'react';
import { ApiClientError, approveOrderApi, fetchOrderAiExplain } from '../api/apiClient';
import type { AuditLogEntry, OrderAiExplainResponse, OrderDetailData, ViewMode } from '../types/revenue';
import { formatVnd } from '../utils/format';

interface OrderDetailPageProps {
  order: OrderDetailData;
  viewMode: ViewMode;
  onBack: () => void;
  onAppendAuditLog: (entry: AuditLogEntry) => void;
  onGoToAudit: () => void;
}

export function OrderDetailPage({
  order,
  viewMode,
  onBack,
  onAppendAuditLog,
  onGoToAudit,
}: OrderDetailPageProps) {
  const [copied, setCopied] = useState(false);
  const [approver1, setApprover1] = useState('Nguyễn Minh A');
  const [approver2, setApprover2] = useState(order.approvalRequiredLevels === 2 ? 'Trần Thị B' : '');
  const [note, setNote] = useState(
    order.orderId === 'ORD-00373'
      ? 'Đã đối chiếu sao kê BNK-000512, đồng ý tạo hồ sơ hoàn tiền VNPAY.'
      : '',
  );
  const [approvalStatus, setApprovalStatus] = useState<'PROPOSED' | 'APPROVED_SIMULATED'>('PROPOSED');
  const [conflictError, setConflictError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);
  const [liveAi, setLiveAi] = useState<OrderAiExplainResponse | null>(null);
  const [aiLoading, setAiLoading] = useState(false);

  useEffect(() => {
    let cancelled = false;
    setAiLoading(true);
    fetchOrderAiExplain(order.merchantId, order.orderId, viewMode)
      .then((res) => {
        if (!cancelled) {
          setLiveAi(res);
          setAiLoading(false);
        }
      })
      .catch(() => {
        if (!cancelled) {
          setLiveAi(null);
          setAiLoading(false);
        }
      });
    return () => {
      cancelled = true;
    };
  }, [order.merchantId, order.orderId, viewMode]);

  const fallbackAi = viewMode === 'accountant' ? order.aiExplainAccountant : order.aiExplainOwner;
  const aiContent = liveAi
    ? { cause: liveAi.causeVi, proposal: liveAi.proposalVi }
    : fallbackAi;
  const activeDraftText = liveAi?.draftText || order.draftText;

  const handleCopyDraft = async () => {
    try {
      await navigator.clipboard.writeText(activeDraftText);
    } catch {
      // Ignore clipboard error in non-HTTPS contexts
    }
    setCopied(true);
    window.setTimeout(() => setCopied(false), 2000);
  };

  const handleSubmitApproval = async () => {
    if (submitting) return;
    setConflictError(null);
    const a1 = approver1.trim();
    const a2 = approver2.trim();

    if (!a1) {
      setConflictError('Vui lòng nhập tên Người duyệt 1.');
      return;
    }

    setSubmitting(true);
    try {
      const apiRes = await approveOrderApi(order.merchantId, order.orderId, {
        approver1: a1,
        approver2: order.approvalRequiredLevels === 2 ? a2 : undefined,
        note: note.trim(),
      });
      setApprovalStatus('APPROVED_SIMULATED');
      onAppendAuditLog({
        logId: apiRes.auditLogId ?? `AUD-${Math.floor(1000 + Math.random() * 9000)}`,
        merchantId: order.merchantId,
        timestamp: 'Vừa xong',
        targetId: order.orderId,
        status: 'APPROVED_SIMULATED',
        statusLabel: 'Đã duyệt (Mô phỏng)',
        evidenceSummary: order.evidenceLayers.map((l) => l.sourceDocIds).slice(1, 3).join(', '),
        approverSummary:
          order.approvalRequiredLevels === 2 ? `${a1} → ${a2} ✓` : `${a1} ✓ (1 cấp)`,
        controlNote: `Đạt ${order.approvalRequiredLevels} cấp duyệt`,
        rawJson: {
          order_id: order.orderId,
          status: apiRes.status,
          exposure: order.openExposureVnd,
          approver_1: a1,
          ...(order.approvalRequiredLevels === 2 ? { approver_2: a2 } : {}),
          ...(note.trim() ? { note: note.trim() } : {}),
          buyer: order.buyerNameMasked,
          account: order.accountMasked,
        },
      });
      setSubmitting(false);
      return;
    } catch (err: unknown) {
      if (err instanceof ApiClientError && err.status === 409) {
        setConflictError(err.message);
        onAppendAuditLog({
          logId: `AUD-${Math.floor(1000 + Math.random() * 9000)}`,
          merchantId: order.merchantId,
          timestamp: 'Vừa xong',
          targetId: order.orderId,
          status: 'BLOCKED_409',
          statusLabel: 'Bị chặn 409 Conflict (Backend)',
          evidenceSummary: order.evidenceLayers.map((l) => l.sourceDocIds).slice(0, 2).join(', '),
          approverSummary: `${a1}${a2 ? ` → ${a2}` : ''}`,
          controlNote: 'Chặn lỗi 409 từ Spring Boot',
          rawJson: {
            order_id: order.orderId,
            status: 'BLOCKED_409',
            message: err.message,
            approver_1: a1,
            approver_2: a2 || null,
            buyer: order.buyerNameMasked,
            account: order.accountMasked,
          },
        });
        setSubmitting(false);
        return;
      }
      // If backend /approve is not yet merged (404) or in mock mode, run local Maker-Checker simulation below
      if (!(err instanceof ApiClientError && err.status === 404)) {
        setConflictError(err instanceof Error ? err.message : 'Lỗi kết nối khi duyệt đơn.');
        setSubmitting(false);
        return;
      }
    }
    setSubmitting(false);

    if (order.approvalRequiredLevels === 2) {
      if (!a2) {
        setConflictError(
          'HTTP 409 Conflict: Hành động cần duyệt 2 cấp (> 1.000.000đ hoặc có sửa sổ sách). Thiếu tên Người duyệt 2.',
        );
        onAppendAuditLog({
          logId: `AUD-${Math.floor(1000 + Math.random() * 9000)}`,
          merchantId: order.merchantId,
          timestamp: 'Vừa xong',
          targetId: order.orderId,
          status: 'BLOCKED_409',
          statusLabel: 'Bị chặn (Thiếu người duyệt 2)',
          evidenceSummary: order.evidenceLayers.map((l) => l.sourceDocIds).slice(0, 2).join(', '),
          approverSummary: `${a1} → Thiếu cấp 2!`,
          controlNote: 'Chặn lỗi 409',
          rawJson: {
            order_id: order.orderId,
            status: 'BLOCKED_409',
            reason: 'missing approver_2',
            approver_1: a1,
            buyer: order.buyerNameMasked,
            account: order.accountMasked,
          },
        });
        return;
      }

      if (a1.replace(/\s+/g, ' ').toLowerCase() === a2.replace(/\s+/g, ' ').toLowerCase()) {
        setConflictError(
          'HTTP 409 Conflict: Người duyệt 2 bắt buộc phải KHÁC Người duyệt 1 (Chốt chặn Maker-Checker). Đã ghi nhận vào Nhật ký Kiểm toán.',
        );
        onAppendAuditLog({
          logId: `AUD-${Math.floor(1000 + Math.random() * 9000)}`,
          merchantId: order.merchantId,
          timestamp: 'Vừa xong',
          targetId: order.orderId,
          status: 'BLOCKED_409',
          statusLabel: 'Bị chặn (Trùng người duyệt)',
          evidenceSummary: order.evidenceLayers.map((l) => l.sourceDocIds).slice(0, 2).join(', '),
          approverSummary: `${a1} → Trùng tên!`,
          controlNote: 'Chặn lỗi 409',
          rawJson: {
            order_id: order.orderId,
            status: 'BLOCKED_409',
            reason: 'approver_2 must differ from approver_1',
            approver_1: a1,
            approver_2: a2,
            buyer: order.buyerNameMasked,
            account: order.accountMasked,
          },
        });
        return;
      }
    }

    setApprovalStatus('APPROVED_SIMULATED');
    onAppendAuditLog({
      logId: `AUD-${Math.floor(1000 + Math.random() * 9000)}`,
      merchantId: order.merchantId,
      timestamp: 'Vừa xong',
      targetId: order.orderId,
      status: 'APPROVED_SIMULATED',
      statusLabel: 'Đã duyệt (Mô phỏng)',
      evidenceSummary: order.evidenceLayers.map((l) => l.sourceDocIds).slice(1, 3).join(', '),
      approverSummary:
        order.approvalRequiredLevels === 2 ? `${a1} → ${a2} ✓` : `${a1} ✓ (1 cấp)`,
      controlNote: `Đạt ${order.approvalRequiredLevels} cấp duyệt`,
      rawJson: {
        order_id: order.orderId,
        status: 'APPROVED_SIMULATED',
        exposure: order.openExposureVnd,
        approver_1: a1,
        ...(order.approvalRequiredLevels === 2 ? { approver_2: a2 } : {}),
        ...(note.trim() ? { note: note.trim() } : {}),
        buyer: order.buyerNameMasked,
        account: order.accountMasked,
      },
    });
  };

  return (
    <div className="flex flex-col gap-5">
      {/* Top Breadcrumb & Order Header (larger, matching Wireframe) */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white px-5 py-3.5 shadow-2xs">
        <div className="flex flex-wrap items-center gap-3">
          <button
            type="button"
            onClick={onBack}
            className="inline-flex items-center gap-2 rounded-xl border border-slate-300 bg-white px-4 py-2 text-[14px] font-semibold text-slate-800 shadow-2xs hover:bg-slate-50"
          >
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            <span>Màn 1</span>
          </button>
          <span className="font-mono text-[18px] font-bold text-slate-900">{order.orderId}</span>
          <span className="rounded-full bg-blue-50 border border-blue-200 px-3 py-1 text-[13px] font-semibold text-blue-800">
            {order.merchantId} {order.merchantName}
          </span>
          <span
            className={`rounded-full px-3 py-1 text-[13px] font-semibold ${
              order.priorityTier === 'P1'
                ? 'bg-red-100 text-red-800'
                : order.priorityTier === 'P4'
                  ? 'bg-emerald-100 text-emerald-800'
                  : 'bg-amber-100 text-amber-900'
            }`}
          >
            {order.rootCauseLabelVi}
          </span>
        </div>

        <div className="flex flex-wrap items-center gap-3">
          <span
            className={`tabular-nums rounded-full border px-4 py-1.5 text-[14px] font-bold ${
              order.openExposureVnd < 0
                ? 'border-red-200 bg-red-50 text-red-700'
                : order.openExposureVnd > 0
                  ? 'border-amber-200 bg-amber-50 text-amber-800'
                  : 'border-emerald-200 bg-emerald-50 text-emerald-800'
            }`}
          >
            {order.openExposureVnd < 0
              ? `Thu thừa khách: ${formatVnd(order.openExposureVnd)}`
              : order.openExposureVnd > 0
                ? `Cần đòi: ${formatVnd(order.openExposureVnd, { showPlus: true })}`
                : 'Phơi nhiễm: 0đ'}
          </span>
          <span
            className={`rounded-full px-4 py-1.5 text-[13px] font-bold ${
              approvalStatus === 'APPROVED_SIMULATED'
                ? 'bg-emerald-700 text-white'
                : order.isInTransit
                  ? 'bg-slate-200 text-slate-700'
                  : 'bg-slate-900 text-white'
            }`}
          >
            {approvalStatus === 'APPROVED_SIMULATED'
              ? 'Đã duyệt (Mô phỏng)'
              : order.isInTransit
                ? 'Trong hạn (Khóa duyệt)'
                : 'Đang chờ duyệt'}
          </span>
        </div>
      </div>

      {/* Main 2-Column Detail Layout (natural height, no giant empty bottom void) */}
      <div className="grid grid-cols-1 items-start gap-5 xl:grid-cols-12">
        {/* LEFT COLUMN: Block 1 Zero-PII Buyer + Evidence Table */}
        <div className="flex min-w-0 flex-col gap-4 xl:col-span-6">
          {/* Block 1: Buyer Zero-PII Tokens (ALL 4 tokens on 1 clean row) */}
          <section className="rounded-xl border-2 border-amber-300 bg-amber-50/70 p-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2.5">
                <span className="inline-flex h-6 w-6 items-center justify-center rounded-full bg-amber-600 text-[13px] font-bold text-white">
                  1
                </span>
                <h2 className="text-[14px] font-bold text-amber-950">NGƯỜI MUA (ZERO-PII)</h2>
              </div>
              <span className="rounded-md border border-slate-200 bg-white px-2.5 py-0.5 font-mono text-[13px] font-medium text-slate-700">
                {order.channelOrderRef} • {order.providerLabel}
              </span>
            </div>

            <div className="mt-3 flex flex-nowrap items-center gap-2 overflow-x-auto pb-0.5">
              {[
                order.buyerNameMasked,
                order.buyerPhoneMasked,
                order.shipAddressMasked,
                order.accountMasked,
              ].map((tok) => (
                <span
                  key={tok}
                  className="shrink-0 whitespace-nowrap rounded-md border border-dashed border-amber-500 bg-white px-2.5 py-1 font-mono text-[13px] font-semibold text-amber-950"
                >
                  {tok}
                </span>
              ))}
            </div>
          </section>

          {/* Evidence Reconciliation Table (natural compact height) */}
          <section className="overflow-hidden rounded-xl border border-slate-200 bg-white">
            <div>
              <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 bg-slate-50 px-5 py-3.5">
                <h2 className="text-[14px] font-bold text-slate-900">
                  4 NHÓM / 5 LỚP CHỨNG TỪ GỐC
                </h2>
                <span className="rounded-full bg-slate-200/70 px-3 py-0.5 text-[13px] font-medium text-slate-700">
                  {viewMode === 'accountant'
                    ? 'Đơn • Cổng • STL • BNK • Sổ KT'
                    : 'Đơn hàng • Thanh toán • Ngân hàng • Theo dõi'}
                </span>
              </div>

              <div className="overflow-x-auto">
                <table className="w-full text-left text-[13px]">
                  <thead className="border-b border-slate-200 bg-slate-50/70 text-slate-600">
                    <tr>
                      <th className="px-4 py-3 font-semibold">Lớp đối chiếu</th>
                      <th className="px-4 py-3 font-semibold">Mã chứng từ gốc</th>
                      <th className="px-4 py-3 font-semibold">Kỳ vọng</th>
                      <th className="px-4 py-3 font-semibold">Thực tế</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {order.evidenceLayers.map((row) => (
                      <tr
                        key={row.layerName}
                        className={`align-middle ${
                          row.highlightStatus === 'danger' ? 'bg-red-50/30' : ''
                        }`}
                      >
                        <td className="px-4 py-4 font-semibold text-slate-900">{row.layerName}</td>
                        <td className="px-4 py-4 font-mono text-slate-700">{row.sourceDocIds}</td>
                        <td className="px-4 py-4 tabular-nums text-slate-700">
                          {viewMode === 'accountant' ? row.expectedAccountant : row.expectedOwner}
                        </td>
                        <td className="px-4 py-4 tabular-nums">
                          {row.highlightStatus === 'danger' ? (
                            <span className="inline-block rounded-full bg-red-100 px-3 py-1 font-bold text-red-700">
                              {viewMode === 'accountant' ? row.actualAccountant : row.actualOwner}
                            </span>
                          ) : row.highlightStatus === 'warning' ? (
                            <span className="inline-block rounded-full bg-amber-100 px-3 py-1 font-bold text-amber-900">
                              {viewMode === 'accountant' ? row.actualAccountant : row.actualOwner}
                            </span>
                          ) : (
                            <span className="inline-block rounded-full bg-emerald-100 px-3 py-1 font-bold text-emerald-800">
                              {viewMode === 'accountant' ? row.actualAccountant : row.actualOwner}
                            </span>
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>

            <div className="m-4 rounded-xl border border-slate-200 bg-slate-50 px-4 py-3 text-[13px] text-slate-700 space-y-1">
              <div>
                <strong className="text-slate-900">Hợp đồng áp dụng:</strong> {order.contractInfo}
              </div>
              <div>{order.ownerTeamAndSla}</div>
            </div>
          </section>
        </div>

        {/* RIGHT COLUMN: Block 2 AI Explain (Blue tinted) + Block 3 Approval (Red tinted) */}
        <div className="flex min-w-0 flex-col gap-4 xl:col-span-6">
          {/* Block 2: AI Explain & 1-Click Draft (Blue tinted card matching Wireframe) */}
          <section className="rounded-xl border-2 border-blue-400 bg-blue-50/55 p-4 space-y-3.5">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <div className="flex items-center gap-2.5">
                <span className="inline-flex h-6 w-6 items-center justify-center rounded-full bg-amber-600 text-[13px] font-bold text-white">
                  2
                </span>
                <h2 className="text-[14px] font-bold text-blue-900">
                  AI GIẢI THÍCH &amp; BẢN NHÁP 1 CHẠM (FAST)
                </h2>
              </div>
              <div className="flex flex-wrap items-center gap-1.5">
                {liveAi && (
                  <span className="rounded-full border border-emerald-200 bg-emerald-50 px-2.5 py-0.5 text-[12px] font-semibold text-emerald-800">
                    {liveAi.modelUsed} • {liveAi.cached ? 'Cache Hit' : `${liveAi.latencyMs}ms`}
                  </span>
                )}
                {aiLoading && (
                  <span className="rounded-full border border-blue-200 bg-white px-2.5 py-0.5 text-[12px] text-blue-700">
                    Đang gọi AI...
                  </span>
                )}
                <span className="rounded-full border border-blue-200 bg-blue-100 px-3 py-0.5 text-[13px] font-semibold text-blue-900">
                  Đang xem: {viewMode === 'accountant' ? 'Chế độ Kế toán' : 'Chế độ Chủ shop'}
                </span>
              </div>
            </div>

            <div className="rounded-xl border border-blue-200/80 bg-white p-3.5 space-y-1.5 text-[13px] text-slate-800">
              <p>
                <strong>• Nguyên nhân:</strong> {aiContent.cause}
              </p>
              <p>
                <strong>• Đề xuất:</strong> {aiContent.proposal}
              </p>
            </div>

            <div className="rounded-xl border border-dashed border-blue-400 bg-white p-3.5 font-mono text-[13px] text-slate-800 leading-relaxed">
              {activeDraftText}
            </div>

            <div className="flex flex-wrap items-center gap-3">
              <button
                type="button"
                disabled={order.isInTransit}
                onClick={handleCopyDraft}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-4 py-2 text-[13px] font-semibold text-slate-900 shadow-2xs hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50"
              >
                {copied ? (
                  <>
                    <Check className="h-4 w-4 text-emerald-600" aria-hidden="true" />
                    <span>Đã sao chép bản nháp</span>
                  </>
                ) : (
                  <>
                    <Copy className="h-4 w-4" aria-hidden="true" />
                    <span>Sao chép bản nháp</span>
                  </>
                )}
              </button>

              <button
                type="button"
                disabled
                aria-disabled="true"
                className="inline-flex cursor-not-allowed items-center gap-1.5 rounded-lg border border-dashed border-slate-300 bg-slate-100/90 px-4 py-2 text-[13px] font-medium text-slate-500"
              >
                <Lock className="h-3.5 w-3.5 text-amber-600" aria-hidden="true" />
                <span>Tự động thực thi / hoàn tiền (Cấm — Propose-Only)</span>
              </button>
            </div>
          </section>

          {/* Block 3: Maker-Checker Approval Panel (natural height) */}
          <section
            className={`flex flex-col justify-between rounded-xl border-2 p-4 space-y-4 ${
              order.isInTransit
                ? 'border-emerald-300 bg-emerald-50/50'
                : order.approvalRequiredLevels === 2
                  ? 'border-red-400 bg-red-50/40'
                  : 'border-amber-400 bg-amber-50/40'
            }`}
          >
            <div className="space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <div className="flex items-center gap-2.5">
                  <span className="inline-flex h-6 w-6 items-center justify-center rounded-full bg-amber-600 text-[13px] font-bold text-white">
                    3
                  </span>
                  <h2
                    className={`text-[14px] font-bold ${
                      order.isInTransit
                        ? 'text-emerald-900'
                        : order.approvalRequiredLevels === 2
                          ? 'text-red-900'
                          : 'text-amber-950'
                    }`}
                  >
                    {order.approvalRequiredLevels === 0
                      ? 'KHÓA PHÊ DUYỆT (IN_TRANSIT — 0 CẤP)'
                      : order.approvalRequiredLevels === 2
                        ? 'PHÊ DUYỆT 2 CẤP (NGƯỜI LẬP & NGƯỜI DUYỆT)'
                        : 'PHÊ DUYỆT 1 CẤP (NGƯỜI DUYỆT ĐÍCH DANH)'}
                  </h2>
                </div>
                {order.approvalRequiredLevels === 2 && (
                  <span className="rounded-full bg-red-100 px-3 py-0.5 text-[13px] font-semibold text-red-800">
                    Bắt buộc 2 người khác nhau
                  </span>
                )}
              </div>

              {order.isInTransit ? (
                <div className="rounded-xl border border-emerald-200 bg-white p-4 text-[13px] text-emerald-900 space-y-2">
                  <div className="flex items-center gap-2 font-semibold">
                    <Clock className="h-4 w-4 text-emerald-700" aria-hidden="true" />
                    <span>{order.graceNote ?? 'Chưa cần hành động, chờ đến hết hạn ân hạn.'}</span>
                  </div>
                  <p>
                    Hệ thống khóa toàn bộ khung phê duyệt và nút tạo ticket khiếu nại theo Luật Đỏ #4 (Chống báo động giả IN_TRANSIT).
                  </p>
                </div>
              ) : approvalStatus === 'APPROVED_SIMULATED' ? (
                <div className="rounded-xl border border-emerald-300 bg-white p-4 space-y-3 text-[13px] text-emerald-950">
                  <div className="flex items-center gap-2 font-bold text-[14px] text-emerald-800">
                    <CheckCircle2 className="h-5 w-5" aria-hidden="true" />
                    <span>Đã duyệt (Mô phỏng) — APPROVED_SIMULATED</span>
                  </div>
                  <p>
                    Đề xuất đã được ghi nhận bất biến vào Nhật ký Kiểm toán (Màn 3). Hệ thống không tự chuyển tiền hay sửa sổ gốc (Propose-Only).
                  </p>
                  <button
                    type="button"
                    onClick={onGoToAudit}
                    className="rounded-lg bg-emerald-700 px-4 py-2 text-[13px] font-semibold text-white hover:bg-emerald-800"
                  >
                    Xem bản ghi tại Màn 3 (Nhật ký Kiểm toán) →
                  </button>
                </div>
              ) : (
                <>
                  <div className="rounded-xl border border-red-200/80 bg-white p-3.5 text-[13px] text-slate-800 space-y-1">
                    <p>
                      <strong>Nội dung cần duyệt:</strong> {order.approvalDescription}
                    </p>
                    {order.approvalRequiredLevels === 2 && (
                      <p className="italic text-red-700">
                        *Cần 2 người xác nhận vì có điều chỉnh sổ sách (hoặc khoản tiền trên 1.000.000đ).
                      </p>
                    )}
                  </div>

                  {conflictError && (
                    <div
                      role="alert"
                      className="flex items-start gap-2 rounded-lg border border-red-400 bg-red-100 p-3 text-[13px] font-medium text-red-900"
                    >
                      <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-red-700" aria-hidden="true" />
                      <span>{conflictError}</span>
                    </div>
                  )}

                  <div className="grid grid-cols-1 gap-3.5 sm:grid-cols-2">
                    <div>
                      <label
                        htmlFor="approver-1"
                        className="mb-1.5 block text-[13px] font-semibold text-slate-800"
                      >
                        Người duyệt 1 (Người lập đề xuất) *
                      </label>
                      <input
                        id="approver-1"
                        type="text"
                        value={approver1}
                        onChange={(e) => setApprover1(e.target.value)}
                        className="w-full rounded-xl border border-slate-300 bg-white px-3.5 py-2.5 text-[14px] font-semibold text-slate-900 focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
                      />
                    </div>

                    {order.approvalRequiredLevels === 2 && (
                      <div>
                        <label
                          htmlFor="approver-2"
                          className="mb-1.5 block text-[13px] font-semibold text-red-800"
                        >
                          Người duyệt 2 (khác Người duyệt 1) *
                        </label>
                        <input
                          id="approver-2"
                          type="text"
                          value={approver2}
                          onChange={(e) => setApprover2(e.target.value)}
                          className="w-full rounded-xl border-2 border-red-400 bg-white px-3.5 py-2.5 text-[14px] font-semibold text-slate-900 focus:border-red-600 focus:outline-none focus:ring-2 focus:ring-red-600/20"
                        />
                      </div>
                    )}
                  </div>

                  <div>
                    <label
                      htmlFor="approval-note"
                      className="mb-1.5 block text-[13px] font-semibold text-slate-800"
                    >
                      Ghi chú phê duyệt (tùy chọn)
                    </label>
                    <input
                      id="approval-note"
                      type="text"
                      value={note}
                      onChange={(e) => setNote(e.target.value)}
                      placeholder="Ví dụ: Đã đối chiếu chứng từ gốc, đồng ý tạo hồ sơ đề xuất..."
                      className="w-full rounded-xl border border-slate-300 bg-white px-3.5 py-2.5 text-[13px] text-slate-900 focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
                    />
                  </div>
                </>
              )}
            </div>

            {!order.isInTransit && approvalStatus !== 'APPROVED_SIMULATED' && (
              <div className="flex flex-wrap items-center justify-between gap-3 border-t border-red-200/70 pt-3.5">
                <span className="rounded-full bg-white border border-slate-200 px-3.5 py-1.5 text-[13px] font-medium text-slate-700">
                  Chờ duyệt → Đã duyệt (Mô phỏng)
                </span>
                <button
                  type="button"
                  onClick={handleSubmitApproval}
                  className="rounded-xl bg-emerald-700 px-5 py-2.5 text-[14px] font-bold text-white shadow-xs hover:bg-emerald-800"
                >
                  ✓ Xác nhận duyệt (Mô phỏng) → Màn 3
                </button>
              </div>
            )}
          </section>
        </div>
      </div>
    </div>
  );
}
