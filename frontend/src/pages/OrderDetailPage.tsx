import {
  AlertTriangle,
  ArrowLeft,
  Check,
  CheckCircle2,
  Clock,
  Copy,
  Lock,
  Sparkles,
} from 'lucide-react';
import { useState } from 'react';
import type { AuditLogEntry, OrderDetailData, ViewMode } from '../types/revenue';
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
  const [note, setNote] = useState('');
  const [approvalStatus, setApprovalStatus] = useState<'PROPOSED' | 'APPROVED_SIMULATED'>('PROPOSED');
  const [conflictError, setConflictError] = useState<string | null>(null);

  const aiContent = viewMode === 'accountant' ? order.aiExplainAccountant : order.aiExplainOwner;

  const handleCopyDraft = async () => {
    try {
      await navigator.clipboard.writeText(order.draftText);
    } catch {
      // Fallback silently in non-HTTPS environments
    }
    setCopied(true);
    window.setTimeout(() => setCopied(false), 2000);
  };

  const handleSubmitApproval = () => {
    setConflictError(null);
    const a1 = approver1.trim();
    const a2 = approver2.trim();

    if (!a1) {
      setConflictError('Vui lòng nhập tên Người duyệt 1.');
      return;
    }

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

      if (a1.toLowerCase() === a2.toLowerCase()) {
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
    <div className="space-y-4">
      {/* Top Breadcrumb & Order Header */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-slate-200 bg-white px-4 py-3">
        <div className="flex flex-wrap items-center gap-3">
          <button
            type="button"
            onClick={onBack}
            className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-slate-50 px-3 py-1.5 text-[13px] font-medium text-slate-800 hover:bg-slate-100"
          >
            <ArrowLeft className="h-4 w-4" aria-hidden="true" />
            <span>Màn 1</span>
          </button>
          <span className="font-mono text-[16px] font-bold text-slate-900">{order.orderId}</span>
          <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[13px] font-medium text-slate-700">
            {order.merchantId} {order.merchantName}
          </span>
          <span
            className={`rounded-full px-2.5 py-0.5 text-[13px] font-semibold ${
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
            className={`tabular-nums text-[15px] font-bold ${
              order.openExposureVnd < 0
                ? 'text-red-700'
                : order.openExposureVnd > 0
                  ? 'text-amber-700'
                  : 'text-emerald-700'
            }`}
          >
            {order.openExposureVnd < 0
              ? `Thu thừa khách: ${formatVnd(order.openExposureVnd)}`
              : order.openExposureVnd > 0
                ? `Cần đòi: ${formatVnd(order.openExposureVnd, { showPlus: true })}`
                : 'Phơi nhiễm: 0đ'}
          </span>
          <span
            className={`rounded-full px-3 py-1 text-[13px] font-semibold ${
              approvalStatus === 'APPROVED_SIMULATED'
                ? 'bg-emerald-100 text-emerald-800'
                : order.isInTransit
                  ? 'bg-slate-100 text-slate-700'
                  : 'bg-amber-100 text-amber-900'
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

      {/* Main 2-Column Detail Layout */}
      <div className="grid grid-cols-1 gap-5 xl:grid-cols-12">
        {/* LEFT COLUMN: Zero-PII Buyer + 4/5 Layers Evidence Table */}
        <div className="space-y-4 xl:col-span-6">
          {/* Block 1: Buyer Zero-PII Tokens */}
          <section className="rounded-xl border border-amber-200 bg-amber-50/50 p-4">
            <div className="flex flex-wrap items-center justify-between gap-2">
              <h2 className="text-[14px] font-bold text-slate-900">1. NGƯỜI MUA (ZERO-PII)</h2>
              <span className="font-mono text-[13px] text-slate-600">
                {order.channelOrderRef} • {order.providerLabel}
              </span>
            </div>
            <div className="mt-3 flex flex-wrap gap-2">
              {[
                order.buyerNameMasked,
                order.buyerPhoneMasked,
                order.shipAddressMasked,
                order.accountMasked,
              ].map((tok) => (
                <span
                  key={tok}
                  className="rounded-md border border-amber-300 bg-white px-2.5 py-1 font-mono text-[13px] font-medium text-amber-900"
                >
                  {tok}
                </span>
              ))}
            </div>
          </section>

          {/* Evidence Reconciliation Table */}
          <section className="rounded-xl border border-slate-200 bg-white overflow-hidden">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-200 bg-slate-50 px-4 py-3">
              <h2 className="text-[14px] font-bold text-slate-900">
                4 NHÓM / 5 LỚP CHỨNG TỪ GỐC
              </h2>
              <span className="text-[13px] text-slate-500">Đơn • Cổng • STL • BNK • Sổ KT</span>
            </div>

            <div className="overflow-x-auto">
              <table className="w-full text-left text-[13px]">
                <thead className="border-b border-slate-200 bg-slate-50/60 text-slate-600">
                  <tr>
                    <th className="px-4 py-2.5 font-semibold">Lớp đối chiếu</th>
                    <th className="px-4 py-2.5 font-semibold">Mã chứng từ gốc</th>
                    <th className="px-4 py-2.5 font-semibold">Kỳ vọng</th>
                    <th className="px-4 py-2.5 font-semibold">Thực tế</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {order.evidenceLayers.map((row) => (
                    <tr key={row.layerName} className="align-top">
                      <td className="px-4 py-3 font-semibold text-slate-900">{row.layerName}</td>
                      <td className="px-4 py-3 font-mono text-slate-700">{row.sourceDocIds}</td>
                      <td className="px-4 py-3 tabular-nums text-slate-700">
                        {viewMode === 'accountant' ? row.expectedAccountant : row.expectedOwner}
                      </td>
                      <td
                        className={`px-4 py-3 tabular-nums font-semibold ${
                          row.highlightStatus === 'danger'
                            ? 'bg-red-50/70 text-red-700'
                            : row.highlightStatus === 'warning'
                              ? 'bg-amber-50/70 text-amber-800'
                              : 'text-emerald-700'
                        }`}
                      >
                        {viewMode === 'accountant' ? row.actualAccountant : row.actualOwner}
                      </td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>

            <div className="border-t border-slate-200 bg-slate-50/60 px-4 py-3 text-[13px] text-slate-600 space-y-1">
              <div>
                <strong className="text-slate-800">Hợp đồng áp dụng:</strong> {order.contractInfo}
              </div>
              <div>{order.ownerTeamAndSla}</div>
            </div>
          </section>
        </div>

        {/* RIGHT COLUMN: Block 2 AI Explain & Draft + Block 3 Maker-Checker Approval */}
        <div className="space-y-4 xl:col-span-6">
          {/* Block 2: AI Explain & 1-Click Draft */}
          <section className="rounded-xl border border-blue-200 bg-white p-4 space-y-3">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 pb-2.5">
              <div className="flex items-center gap-2">
                <Sparkles className="h-4 w-4 text-blue-700" aria-hidden="true" />
                <h2 className="text-[14px] font-bold text-slate-900">
                  2. AI GIẢI THÍCH &amp; BẢN NHÁP 1 CHẠM (FAST)
                </h2>
              </div>
              <span className="rounded-full bg-blue-50 px-2.5 py-0.5 text-[13px] font-semibold text-blue-800">
                Đang xem: {viewMode === 'accountant' ? 'Chế độ Kế toán' : 'Chế độ Chủ shop'}
              </span>
            </div>

            <div className="space-y-1.5 text-[13px] text-slate-800">
              <p>
                <strong>• Nguyên nhân:</strong> {aiContent.cause}
              </p>
              <p>
                <strong>• Đề xuất:</strong> {aiContent.proposal}
              </p>
            </div>

            <div className="rounded-lg border border-slate-200 bg-slate-50 p-3 font-mono text-[13px] text-slate-800 leading-relaxed">
              {order.draftText}
            </div>

            <div className="flex flex-wrap items-center gap-2.5">
              <button
                type="button"
                disabled={order.isInTransit}
                onClick={handleCopyDraft}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-white px-3.5 py-2 text-[13px] font-semibold text-slate-800 hover:bg-slate-50 disabled:cursor-not-allowed disabled:opacity-50"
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
                className="inline-flex cursor-not-allowed items-center gap-1.5 rounded-lg border border-red-200 bg-red-50 px-3.5 py-2 text-[13px] font-semibold text-red-700 opacity-85"
              >
                <Lock className="h-3.5 w-3.5" aria-hidden="true" />
                <span>Tự động hoàn tiền (Cấm — Propose-Only)</span>
              </button>
            </div>
          </section>

          {/* Block 3: Maker-Checker Approval Panel (0 / 1 / 2 levels) */}
          <section className="rounded-xl border border-slate-200 bg-white p-4 space-y-3.5">
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 pb-2.5">
              <h2 className="text-[14px] font-bold text-slate-900">
                3.{' '}
                {order.approvalRequiredLevels === 0
                  ? 'KHÓA PHÊ DUYỆT (IN_TRANSIT — 0 CẤP)'
                  : order.approvalRequiredLevels === 2
                    ? 'PHÊ DUYỆT 2 CẤP (NGƯỜI LẬP & NGƯỜI DUYỆT)'
                    : 'PHÊ DUYỆT 1 CẤP (NGƯỜI DUYỆT ĐÍCH DANH)'}
              </h2>
              {order.approvalRequiredLevels === 2 && (
                <span className="rounded-full bg-red-50 px-2.5 py-0.5 text-[13px] font-semibold text-red-700">
                  Bắt buộc 2 người khác nhau
                </span>
              )}
            </div>

            {order.isInTransit ? (
              <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-4 text-[13px] text-emerald-900 space-y-2">
                <div className="flex items-center gap-2 font-semibold">
                  <Clock className="h-4 w-4 text-emerald-700" aria-hidden="true" />
                  <span>{order.graceNote ?? 'Chưa cần hành động, chờ đến hết hạn ân hạn.'}</span>
                </div>
                <p>
                  Hệ thống khóa toàn bộ khung phê duyệt và nút tạo ticket khiếu nại theo Luật Đỏ #4 (Chống báo động giả IN_TRANSIT).
                </p>
              </div>
            ) : approvalStatus === 'APPROVED_SIMULATED' ? (
              <div className="rounded-xl border border-emerald-300 bg-emerald-50 p-4 space-y-3 text-[13px] text-emerald-950">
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
                <p className="text-[13px] text-slate-700">{order.approvalDescription}</p>

                {conflictError && (
                  <div
                    role="alert"
                    className="flex items-start gap-2 rounded-lg border border-red-300 bg-red-50 p-3 text-[13px] font-medium text-red-900"
                  >
                    <AlertTriangle className="mt-0.5 h-4 w-4 shrink-0 text-red-700" aria-hidden="true" />
                    <span>{conflictError}</span>
                  </div>
                )}

                <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                  <div>
                    <label
                      htmlFor="approver-1"
                      className="mb-1 block text-[13px] font-semibold text-slate-800"
                    >
                      Người duyệt 1 (Người lập đề xuất) *
                    </label>
                    <input
                      id="approver-1"
                      type="text"
                      value={approver1}
                      onChange={(e) => setApprover1(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 px-3 py-2 text-[14px] text-slate-900 focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
                    />
                  </div>

                  {order.approvalRequiredLevels === 2 && (
                    <div>
                      <label
                        htmlFor="approver-2"
                        className="mb-1 block text-[13px] font-semibold text-red-800"
                      >
                        Người duyệt 2 (khác Người duyệt 1) *
                      </label>
                      <input
                        id="approver-2"
                        type="text"
                        value={approver2}
                        onChange={(e) => setApprover2(e.target.value)}
                        className="w-full rounded-lg border border-red-300 px-3 py-2 text-[14px] text-slate-900 focus:border-red-600 focus:outline-none focus:ring-2 focus:ring-red-600/20"
                      />
                    </div>
                  )}
                </div>

                <div>
                  <label
                    htmlFor="approval-note"
                    className="mb-1 block text-[13px] font-semibold text-slate-800"
                  >
                    Ghi chú phê duyệt (tùy chọn)
                  </label>
                  <input
                    id="approval-note"
                    type="text"
                    value={note}
                    onChange={(e) => setNote(e.target.value)}
                    placeholder="Ví dụ: Đã đối chiếu chứng từ gốc, đồng ý tạo hồ sơ đề xuất..."
                    className="w-full rounded-lg border border-slate-300 px-3 py-2 text-[13px] text-slate-900 focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
                  />
                </div>

                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-slate-100 pt-3">
                  <span className="text-[13px] text-slate-500">
                    Chờ duyệt → Đã duyệt (Mô phỏng)
                  </span>
                  <button
                    type="button"
                    onClick={handleSubmitApproval}
                    className="rounded-lg bg-emerald-700 px-4 py-2 text-[13px] font-semibold text-white hover:bg-emerald-800"
                  >
                    ✓ Xác nhận duyệt (Mô phỏng) → Màn 3
                  </button>
                </div>
              </>
            )}
          </section>
        </div>
      </div>
    </div>
  );
}

