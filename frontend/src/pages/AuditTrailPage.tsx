import { ChevronDown, ChevronUp, Code2, Download, Lock, Search, ShieldCheck } from 'lucide-react';
import { useMemo, useState } from 'react';
import type { AuditEventStatus, AuditLogEntry } from '../types/revenue';
import { formatAuditTimestamp } from '../utils/format';
import { sanitizeUiPayload } from '../utils/piiGuard';

const STATUS_LABEL_VI_MAP: Record<string, string> = {
  APPROVED_SIMULATED: 'Đã duyệt (Mô phỏng)',
  PENDING_SECOND_APPROVAL: 'Chờ người duyệt cấp 2',
  PROPOSED: 'Đề xuất chờ duyệt',
  REJECTED: 'Đã từ chối',
  BLOCKED_409: 'Bị chặn duyệt (409)',
  CONSENT_GRANTED: 'Đã đồng ý chia sẻ doanh thu',
  CONSENT_REVOKED: 'Đã rút lại quyền chia sẻ',
  AI_DRAFT: 'AI tạo bản nháp',
  RECON_DONE: 'Hoàn tất đối soát',
  AUTH_LOGIN: 'Đăng nhập hệ thống',
  AUTH_LOGOUT_REVOKED: 'Đăng xuất (Thu hồi phiên)',
  AUTH_REGISTERED: 'Đăng ký tài khoản',
  AUTH_REFRESH_REUSE_REVOKED: 'Cảnh báo dùng lại phiên (Đã khóa)',
  AUTH_REVOKE_ALL: 'Đăng xuất tất cả thiết bị',
};

const CONTROL_NOTE_VI_MAP: Record<string, string> = {
  AUTH_LOGIN: 'Xác thực phiên hợp lệ',
  AUTH_LOGOUT_REVOKED: 'Đã thu hồi phiên đăng nhập',
  AUTH_REGISTERED: 'Tạo tài khoản mới',
  AUTH_REFRESH_REUSE_REVOKED: 'Khóa phiên do tái sử dụng token',
  AUTH_REVOKE_ALL: 'Thu hồi toàn bộ phiên đang mở',
};

const RE_UPPER_SNAKE = /^[A-Z][A-Z0-9_]{2,}$/;

function humanizeStatusLabel(status: string, statusLabel?: string): string {
  if (statusLabel && !RE_UPPER_SNAKE.test(statusLabel.trim())) {
    return statusLabel;
  }
  return STATUS_LABEL_VI_MAP[status] ?? STATUS_LABEL_VI_MAP[statusLabel ?? ''] ?? 'Sự kiện hệ thống';
}

function humanizeControlNote(status: string, controlNote?: string): string {
  const trimmed = (controlNote ?? '').trim();
  if (!trimmed) return CONTROL_NOTE_VI_MAP[status] ?? 'Ghi nhận tự động';
  if (RE_UPPER_SNAKE.test(trimmed)) {
    return CONTROL_NOTE_VI_MAP[trimmed] ?? CONTROL_NOTE_VI_MAP[status] ?? 'Kiểm soát hệ thống';
  }
  return trimmed.replace(/\bSYSTEM_GUARD\b/g, 'Hệ thống tự động chặn');
}

function humanizeApproverSummary(summary?: string): string {
  const trimmed = (summary ?? '').trim();
  if (!trimmed) return '—';
  return trimmed.replace(/\bSYSTEM_GUARD\b/g, 'Hệ thống tự động chặn');
}

interface AuditTrailPageProps {
  logs: AuditLogEntry[];
}

export function AuditTrailPage({ logs }: AuditTrailPageProps) {
  const [statusFilter, setStatusFilter] = useState<'ALL' | AuditEventStatus>('ALL');
  const [searchQuery, setSearchQuery] = useState('');
  const [selectedLogId, setSelectedLogId] = useState<string | null>(logs[0]?.logId ?? null);
  const [showRawJson, setShowRawJson] = useState(false);

  const filteredLogs = useMemo(() => {
    return logs.filter((item) => {
      const matchStatus = statusFilter === 'ALL' || item.status === statusFilter;
      const q = searchQuery.trim().toLowerCase();
      const matchQuery =
        !q ||
        item.targetId.toLowerCase().includes(q) ||
        item.logId.toLowerCase().includes(q) ||
        (item.evidenceSummary ?? '').toLowerCase().includes(q);
      return matchStatus && matchQuery;
    });
  }, [logs, statusFilter, searchQuery]);

  const activeLog =
    filteredLogs.find((l) => l.logId === selectedLogId) ?? filteredLogs[0] ?? null;

  const handleExportJson = () => {
    const safeData = sanitizeUiPayload(filteredLogs);
    const blob = new Blob([JSON.stringify(safeData, null, 2)], { type: 'application/json' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = 'audit-trail-zero-pii.json';
    a.click();
    URL.revokeObjectURL(url);
  };

  const getStatusBadgeClass = (status: AuditEventStatus): string => {
    switch (status) {
      case 'APPROVED_SIMULATED':
      case 'CONSENT_GRANTED':
        return 'bg-emerald-100 text-emerald-800';
      case 'BLOCKED_409':
      case 'CONSENT_REVOKED':
      case 'REJECTED':
        return 'bg-red-100 text-red-800';
      case 'AI_DRAFT':
        return 'bg-blue-100 text-blue-800';
      case 'AUTH_LOGIN':
      case 'AUTH_REGISTERED':
        return 'bg-sky-100 text-sky-800';
      case 'AUTH_LOGOUT_REVOKED':
      case 'AUTH_REFRESH_REUSE_REVOKED':
      case 'AUTH_REVOKE_ALL':
      case 'PENDING_SECOND_APPROVAL':
        return 'bg-amber-100 text-amber-900';
      default:
        return 'bg-slate-100 text-slate-700';
    }
  };

  return (
    <div className="flex flex-col gap-4">
      {/* Read-Only Banner (Chốt chặn #3: 0 nút Sửa / 0 nút Xóa) */}
      <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-purple-200 bg-white px-4 py-3">
        <div className="flex flex-wrap items-center gap-2.5">
          <span className="inline-flex items-center gap-1.5 rounded-full bg-purple-100 px-3 py-1 text-[13px] font-semibold text-purple-900">
            <Lock className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Chỉ đọc (Không Sửa / Không Xóa — INSERT-only)</span>
          </span>
          <span className="inline-flex items-center gap-1.5 rounded-full bg-amber-50 border border-amber-200 px-3 py-1 text-[13px] font-semibold text-amber-900">
            <ShieldCheck className="h-3.5 w-3.5" aria-hidden="true" />
            <span>Zero-PII Log Filter: ACTIVE</span>
          </span>
        </div>

        <button
          type="button"
          onClick={handleExportJson}
          className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-slate-50 px-3.5 py-2 text-[13px] font-semibold text-slate-800 hover:bg-slate-100"
        >
          <Download className="h-4 w-4" aria-hidden="true" />
          <span>Xuất nhật ký (Đã ẩn PII)</span>
        </button>
      </div>

      {/* Filter Bar */}
      <div className="flex flex-wrap items-center gap-3 rounded-xl border border-slate-200 bg-white p-3.5">
        <div className="flex items-center gap-2">
          <label htmlFor="audit-status-filter" className="text-[13px] font-medium text-slate-700">
            Trạng thái:
          </label>
          <select
            id="audit-status-filter"
            value={statusFilter}
            onChange={(e) => setStatusFilter(e.target.value as 'ALL' | AuditEventStatus)}
            className="rounded-lg border border-slate-300 bg-slate-50 px-3 py-1.5 text-[13px] text-slate-900 focus:border-emerald-700 focus:outline-none"
          >
            <option value="ALL">Tất cả</option>
            <option value="APPROVED_SIMULATED">Đã duyệt (Mô phỏng)</option>
            <option value="PENDING_SECOND_APPROVAL">Chờ người duyệt cấp 2</option>
            <option value="BLOCKED_409">Bị chặn duyệt (409)</option>
            <option value="AI_DRAFT">AI tạo bản nháp</option>
            <option value="CONSENT_GRANTED">Đã đồng ý chia sẻ doanh thu</option>
            <option value="CONSENT_REVOKED">Đã rút lại quyền chia sẻ</option>
            <option value="AUTH_LOGIN">Đăng nhập hệ thống</option>
            <option value="RECON_DONE">Hoàn tất đối soát</option>
          </select>
        </div>

        <div className="relative flex-1 min-w-[220px]">
          <Search
            className="pointer-events-none absolute left-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-400"
            aria-hidden="true"
          />
          <input
            type="text"
            value={searchQuery}
            onChange={(e) => setSearchQuery(e.target.value)}
            placeholder="Tìm mã đơn (vd: ORD-00373) hoặc mã chứng từ..."
            className="w-full rounded-lg border border-slate-300 bg-slate-50 py-1.5 pl-9 pr-3 text-[13px] text-slate-900 focus:border-emerald-700 focus:outline-none"
          />
        </div>
      </div>

      {/* Immutable Audit Table (0 Edit buttons, 0 Delete buttons) */}
      <div className="overflow-hidden rounded-xl border border-slate-200 bg-white">
        <div className="overflow-x-auto">
          <table className="w-full text-left text-[13px]">
            <thead className="border-b border-slate-200 bg-slate-50 text-slate-600">
              <tr>
                <th className="px-4 py-3 font-semibold">Log ID</th>
                <th className="px-4 py-3 font-semibold">Thời điểm</th>
                <th className="px-4 py-3 font-semibold">Đối tượng</th>
                <th className="px-4 py-3 font-semibold">Trạng thái sự kiện</th>
                <th className="px-4 py-3 font-semibold">Chứng từ gốc (evidence_records)</th>
                <th className="px-4 py-3 font-semibold">Người duyệt 1 / 2</th>
                <th className="px-4 py-3 font-semibold">Kiểm soát</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {filteredLogs.length === 0 ? (
                <tr>
                  <td colSpan={7} className="px-4 py-8 text-center text-slate-500">
                    Không có bản ghi nhật ký phù hợp bộ lọc.
                  </td>
                </tr>
              ) : (
                filteredLogs.map((log) => {
                  const isSelected = activeLog?.logId === log.logId;
                  return (
                    <tr
                      key={log.logId}
                      onClick={() => setSelectedLogId(log.logId)}
                      className={`cursor-pointer transition-colors ${
                        isSelected
                          ? 'bg-emerald-50 border-l-4 border-l-emerald-600'
                          : 'hover:bg-slate-50'
                      }`}
                    >
                      <td className="whitespace-nowrap px-4 py-3 font-mono font-semibold text-slate-900">
                        {log.logId}
                      </td>
                      <td className="whitespace-nowrap px-4 py-3 tabular-nums text-slate-600">
                        {formatAuditTimestamp(log.timestamp)}
                      </td>
                      <td className="whitespace-nowrap px-4 py-3 font-mono font-semibold text-slate-900">
                        {log.targetId}
                      </td>
                      <td className="px-4 py-3">
                        <span
                          className={`inline-block whitespace-nowrap rounded-full px-2.5 py-0.5 text-[13px] font-semibold ${getStatusBadgeClass(
                            log.status,
                          )}`}
                        >
                          {humanizeStatusLabel(log.status, log.statusLabel)}
                        </span>
                      </td>
                      <td className="px-4 py-3 font-mono text-slate-700">{log.evidenceSummary}</td>
                      <td className="px-4 py-3 text-slate-800">
                        {humanizeApproverSummary(log.approverSummary)}
                      </td>
                      <td className="px-4 py-3 font-medium text-slate-700">
                        {humanizeControlNote(log.status, log.controlNote)}
                      </td>
                    </tr>
                  );
                })
              )}
            </tbody>
          </table>
        </div>
      </div>

      {/* Bottom Read-Only Structured Audit Detail (Collapsed Raw JSON on demand) */}
      {activeLog && (
        <section className="rounded-xl border border-slate-200 bg-white p-4 space-y-3 shadow-2xs">
          <div className="flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 pb-3">
            <div className="flex flex-wrap items-center gap-2.5">
              <span className="font-mono text-[14px] font-bold text-slate-900">
                {activeLog.logId}
              </span>
              <span className="text-slate-300">•</span>
              <span className="font-mono text-[13px] font-semibold text-slate-700">
                Đối tượng: {activeLog.targetId}
              </span>
              <span
                className={`inline-block rounded-full px-2.5 py-0.5 text-[13px] font-semibold ${getStatusBadgeClass(
                  activeLog.status,
                )}`}
              >
                {humanizeStatusLabel(activeLog.status, activeLog.statusLabel)}
              </span>
            </div>

            <div className="flex items-center gap-2">
              <span className="inline-flex items-center gap-1 rounded-md bg-slate-100 px-2.5 py-1 text-[12px] font-medium text-slate-600">
                <Lock className="h-3.5 w-3.5 text-purple-700" aria-hidden="true" />
                <span>Chỉ đọc (Không PUT/DELETE)</span>
              </span>
              <button
                type="button"
                aria-expanded={showRawJson}
                onClick={() => setShowRawJson((v) => !v)}
                className="inline-flex items-center gap-1.5 rounded-lg border border-slate-300 bg-slate-50 px-3 py-1 text-[12px] font-semibold text-slate-700 hover:bg-slate-100"
              >
                <Code2 className="h-3.5 w-3.5" aria-hidden="true" />
                <span>{showRawJson ? 'Ẩn JSON gốc' : 'Xem JSON gốc'}</span>
                {showRawJson ? (
                  <ChevronUp className="h-3.5 w-3.5" aria-hidden="true" />
                ) : (
                  <ChevronDown className="h-3.5 w-3.5" aria-hidden="true" />
                )}
              </button>
            </div>
          </div>

          <div className="grid grid-cols-1 gap-3 text-[13px] md:grid-cols-3">
            <div className="min-w-0 rounded-lg border border-slate-200 bg-slate-50/70 p-3">
              <div className="text-[12px] font-medium text-slate-500">Người duyệt 1 / 2</div>
              <div className="mt-1 font-semibold text-slate-900">
                {humanizeApproverSummary(activeLog.approverSummary)}
              </div>
              <div className="mt-0.5 text-[12px] text-slate-500">
                Thời điểm: {formatAuditTimestamp(activeLog.timestamp)}
              </div>
            </div>

            <div className="min-w-0 rounded-lg border border-slate-200 bg-slate-50/70 p-3">
              <div className="text-[12px] font-medium text-slate-500">Kiểm soát &amp; Chốt chặn</div>
              <div className="mt-1 font-semibold text-slate-900">
                {humanizeControlNote(activeLog.status, activeLog.controlNote)}
              </div>
              <div className="mt-0.5 text-[12px] text-slate-500">
                Merchant: <span className="font-mono">{activeLog.merchantId}</span> • Zero-PII
              </div>
            </div>

            <div className="min-w-0 rounded-lg border border-slate-200 bg-slate-50/70 p-3">
              <div className="text-[12px] font-medium text-slate-500">Chứng từ gốc (evidence_records)</div>
              <div className="mt-1 font-mono text-[12px] font-semibold text-slate-800 break-words">
                {activeLog.evidenceSummary}
              </div>
            </div>
          </div>

          {showRawJson && (
            <pre className="rounded-lg border border-slate-800 bg-slate-900 p-3.5 text-[12px] leading-relaxed text-emerald-300 font-mono overflow-x-auto">
              {JSON.stringify(sanitizeUiPayload(activeLog.rawJson ?? {}), null, 2)}
            </pre>
          )}
        </section>
      )}
    </div>
  );
}

