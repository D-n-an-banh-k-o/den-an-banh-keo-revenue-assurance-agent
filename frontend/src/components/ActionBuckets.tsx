import { CheckCircle2, Clock, Lock } from 'lucide-react';
import type { DashboardOrderItem, ViewMode } from '../types/revenue';
import {
  formatChannelProviderOnly,
  formatMaskedDisplay,
  formatRootCauseBadge,
  formatVnd,
  humanizeCtaLabel,
  humanizeOverviewSummary,
} from '../utils/format';

interface ActionBucketsProps {
  orders: DashboardOrderItem[];
  viewMode: ViewMode;
  onInspectOrder: (orderId: string) => void;
}

export function ActionBuckets({ orders, viewMode, onInspectOrder }: ActionBucketsProps) {
  const redOrders = orders.filter((o) => o.bucket === 'RED');
  const yellowOrders = orders.filter((o) => o.bucket === 'YELLOW');
  const greenOrders = orders.filter((o) => o.bucket === 'GREEN');

  // Chế độ Chủ shop (Màn 1B): danh sách dọc đơn giản, ẩn 100% mã TK kế toán
  if (viewMode === 'owner') {
    const actionableOrders = [...redOrders, ...yellowOrders];
    return (
      <section aria-label="Việc cần kiểm tra" className="flex flex-1 flex-col">
        <div className="flex flex-1 flex-col justify-between rounded-xl border border-amber-200 border-l-4 border-l-amber-500 bg-white p-5">
          <div>
            <div className="mb-4 flex flex-wrap items-center justify-between gap-2 border-b border-slate-100 pb-3">
              <div className="flex items-center gap-2">
                <span className="h-2.5 w-2.5 rounded-full bg-amber-500" aria-hidden="true" />
                <h2 className="text-[15px] font-bold text-amber-950">
                  VIỆC CẦN KIỂM TRA ({actionableOrders.length} ĐƠN)
                </h2>
              </div>
              <span className="rounded-full bg-amber-50 border border-amber-200 px-3 py-0.5 text-[13px] font-medium text-amber-900">
                Ưu tiên từ trên xuống
              </span>
            </div>

            {actionableOrders.length === 0 ? (
              <div className="rounded-lg border border-emerald-200 bg-emerald-50 p-4 text-[13px] text-emerald-800">
                Không có đơn sai lệch cần xử lý ngay.
              </div>
            ) : (
              <div className="space-y-3">
                {actionableOrders.map((order) => (
                  <article
                    key={order.orderId}
                    className="flex flex-col justify-between gap-3 rounded-xl border border-amber-200 bg-amber-50/25 p-4 sm:flex-row sm:items-center"
                  >
                    <div className="space-y-1.5">
                      <div className="flex flex-wrap items-center gap-2">
                        <span className="font-mono text-[14px] font-bold text-slate-900">
                          {order.orderId}
                        </span>
                        <span
                          className={`rounded-full px-2.5 py-0.5 text-[13px] font-semibold ${
                            order.bucket === 'RED'
                              ? 'bg-red-100 text-red-800'
                              : 'bg-amber-100 text-amber-900'
                          }`}
                        >
                          {formatChannelProviderOnly(order.channelOrProvider)}
                        </span>
                        <span className="tabular-nums text-[13px] font-semibold text-slate-800">
                          {formatVnd(order.openExposureVnd, { showPlus: true })}
                        </span>
                      </div>
                      <p className="text-[13px] text-slate-700 leading-relaxed">
                        • Khách hàng{' '}
                        <span className="rounded border border-dashed border-amber-400 bg-amber-50 px-1.5 py-0.5 text-[13px] font-semibold text-amber-900">
                          {formatMaskedDisplay(order.buyerNameMasked, 'buyer')}
                        </span>
                        : {humanizeOverviewSummary(order.ownerSummary)}
                      </p>
                    </div>

                    <button
                      type="button"
                      onClick={() => onInspectOrder(order.orderId)}
                      className="shrink-0 rounded-lg bg-slate-900 px-4 py-2 text-[13px] font-semibold text-white hover:bg-slate-800"
                    >
                      {humanizeCtaLabel(order.ctaLabelOwner)}
                    </button>
                  </article>
                ))}
              </div>
            )}

            {greenOrders.length > 0 && (
              <div className="mt-4 rounded-xl border border-emerald-200 bg-emerald-50/70 p-4">
                <div className="mb-2 flex items-center justify-between gap-2">
                  <span className="text-[13px] font-semibold text-emerald-900">
                    Tiền đang về tài khoản ({greenOrders.length} đơn)
                  </span>
                  <span className="text-[13px] text-emerald-800">Chưa cần khiếu nại</span>
                </div>
                {greenOrders.map((order) => (
                  <div
                    key={order.orderId}
                    className="flex flex-wrap items-center justify-between gap-3 border-t border-emerald-200/70 pt-2.5 text-[13px]"
                  >
                    <div>
                      <span className="font-mono font-semibold text-slate-900">{order.orderId}</span>{' '}
                      <span className="text-slate-700">— {order.ownerSummary}</span>
                      {order.graceNote && (
                        <div className="mt-0.5 text-[13px] font-medium text-emerald-800">
                          {humanizeOverviewSummary(order.graceNote)}
                        </div>
                      )}
                    </div>
                    <button
                      type="button"
                      disabled
                      aria-disabled="true"
                      className="inline-flex cursor-not-allowed items-center gap-1.5 rounded-lg border border-slate-300 bg-slate-100 px-3 py-1.5 text-[13px] font-medium text-slate-500"
                    >
                      <Lock className="h-3.5 w-3.5" aria-hidden="true" />
                      <span>{humanizeCtaLabel(order.ctaLabelOwner)}</span>
                    </button>
                  </div>
                ))}
              </div>
            )}
          </div>

          <div className="mt-5 flex flex-wrap items-center justify-between gap-2 border-t border-slate-100 pt-3 text-[13px] text-slate-500">
            <span>*Đơn cần điều chỉnh sổ sách cần 2 người xác nhận (Chủ hộ &amp; Kế toán dịch vụ).</span>
          </div>
        </div>
      </section>
    );
  }

  // Chế độ Kế toán (Màn 1A): 3 Giỏ Hành động song song (Đỏ P1 / Vàng P2–P3 / Xanh IN_TRANSIT)
  return (
    <section aria-label="3 Giỏ Hành động" className="grid flex-1 grid-cols-1 items-start gap-4 xl:grid-cols-3">
      {/* GIỎ ĐỎ — Ưu tiên 1 (Hoàn tiền khách trước) */}
      <div className="flex flex-col rounded-xl border border-red-200 bg-white">
        <div className="flex items-center justify-between border-b border-red-100 bg-red-50/70 px-4 py-3 rounded-t-xl">
          <div className="flex items-center gap-2">
            <span className="h-2.5 w-2.5 rounded-full bg-red-600" aria-hidden="true" />
            <h2 className="text-[14px] font-bold text-red-900">GIỎ ĐỎ — Ưu tiên 1</h2>
          </div>
          <span className="rounded-full bg-red-100 px-2.5 py-0.5 text-[13px] font-semibold text-red-800">
            {redOrders.length} đơn • Hoàn khách trước
          </span>
        </div>

        <div className="flex flex-1 flex-col gap-3 p-4 xl:max-h-[min(540px,calc(100vh-360px))] xl:overflow-y-auto">
          {redOrders.length === 0 ? (
            <div className="flex flex-1 flex-col items-center justify-center rounded-lg border border-dashed border-slate-200 bg-slate-50/50 p-6 text-center">
              <CheckCircle2 className="h-6 w-6 text-emerald-600" aria-hidden="true" />
              <p className="mt-2 text-[14px] font-semibold text-slate-800">
                Không có đơn thu thừa tiền khách
              </p>
              <p className="mt-1 text-[13px] text-slate-500">
                Các đơn thu trùng hoặc hủy chưa hoàn sẽ luôn được ghim ưu tiên số 1 tại đây.
              </p>
            </div>
          ) : (
            redOrders.map((order) => (
              <article
                key={order.orderId}
                className="rounded-xl border border-red-200 bg-red-50/40 p-3.5 space-y-2.5"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-mono text-[14px] font-bold text-slate-900">
                    {order.orderId}
                  </span>
                  <span className="tabular-nums text-[14px] font-bold text-red-700">
                    {formatVnd(order.openExposureVnd)}
                  </span>
                </div>
                <div className="flex flex-wrap items-center gap-2 text-[13px]">
                  <span className="rounded bg-red-100 px-2 py-0.5 font-semibold text-red-800">
                    {formatRootCauseBadge(order.priorityTier, order.rootCauseCode)}
                  </span>
                  <span className="text-slate-600">{formatChannelProviderOnly(order.channelOrProvider)}</span>
                </div>
                <p className="text-[13px] text-slate-700">{humanizeOverviewSummary(order.accountantSummary)}</p>
                <div className="flex items-center justify-between text-[13px] text-slate-600">
                  <span>Khách hàng: {formatMaskedDisplay(order.buyerNameMasked, 'buyer')}</span>
                  <span className="font-medium text-red-800">
                    Duyệt {order.approvalRequiredLevels} cấp
                  </span>
                </div>
                <button
                  type="button"
                  onClick={() => onInspectOrder(order.orderId)}
                  className="w-full rounded-lg bg-red-700 px-3 py-2 text-[13px] font-semibold text-white hover:bg-red-800"
                >
                  {humanizeCtaLabel(order.ctaLabelAccountant)}
                </button>
              </article>
            ))
          )}
        </div>
      </div>

      {/* GIỎ VÀNG — Quá hạn & Lệch sổ */}
      <div className="flex flex-col rounded-xl border border-amber-200 bg-white">
        <div className="flex items-center justify-between border-b border-amber-100 bg-amber-50/70 px-4 py-3 rounded-t-xl">
          <div className="flex items-center gap-2">
            <span className="h-2.5 w-2.5 rounded-full bg-amber-500" aria-hidden="true" />
            <h2 className="text-[14px] font-bold text-amber-950">GIỎ VÀNG — Cần xử lý</h2>
          </div>
          <span className="rounded-full bg-amber-100 px-2.5 py-0.5 text-[13px] font-semibold text-amber-900">
            {yellowOrders.length} đơn quá hạn / lệch sổ
          </span>
        </div>

        <div className="flex flex-1 flex-col gap-3 p-4 xl:max-h-[min(540px,calc(100vh-360px))] xl:overflow-y-auto">
          {yellowOrders.length === 0 ? (
            <div className="flex flex-1 flex-col items-center justify-center rounded-lg border border-dashed border-slate-200 bg-slate-50/50 p-6 text-center text-[13px] text-slate-500">
              Không có đơn quá hạn hoặc lệch sổ sách.
            </div>
          ) : (
            yellowOrders.map((order) => (
              <article
                key={order.orderId}
                className="rounded-xl border border-slate-200 bg-slate-50/50 p-3.5 space-y-2.5"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-mono text-[14px] font-bold text-slate-900">
                    {order.orderId}
                  </span>
                  <span
                    className={`tabular-nums text-[14px] font-bold ${
                      order.openExposureVnd > 0 ? 'text-amber-700' : 'text-slate-700'
                    }`}
                  >
                    {order.openExposureVnd === 0
                      ? '0đ (Lệch sổ)'
                      : formatVnd(order.openExposureVnd, { showPlus: true })}
                  </span>
                </div>
                <div className="flex flex-wrap items-center gap-2 text-[13px]">
                  <span
                    className={`rounded px-2 py-0.5 font-semibold ${
                      order.priorityTier === 'P2'
                        ? 'bg-amber-100 text-amber-900'
                        : 'bg-purple-100 text-purple-900'
                    }`}
                  >
                    {formatRootCauseBadge(order.priorityTier, order.rootCauseCode)}
                  </span>
                  <span className="text-slate-600">{formatChannelProviderOnly(order.channelOrProvider)}</span>
                </div>
                <p className="text-[13px] text-slate-700">{humanizeOverviewSummary(order.accountantSummary)}</p>
                <div className="flex items-center justify-between text-[13px] text-slate-600">
                  <span>Khách hàng: {formatMaskedDisplay(order.buyerNameMasked, 'buyer')}</span>
                  <span className="font-medium text-slate-800">
                    Duyệt {order.approvalRequiredLevels} cấp
                  </span>
                </div>
                <button
                  type="button"
                  onClick={() => onInspectOrder(order.orderId)}
                  className="w-full rounded-lg bg-slate-900 px-3 py-2 text-[13px] font-semibold text-white hover:bg-slate-800"
                >
                  {humanizeCtaLabel(order.ctaLabelAccountant)}
                </button>
              </article>
            ))
          )}
        </div>
      </div>

      {/* GIỎ XANH — Đang chờ quyết toán (khóa cứng nút khiếu nại) */}
      <div className="flex flex-col rounded-xl border border-emerald-200 bg-white">
        <div className="flex items-center justify-between border-b border-emerald-100 bg-emerald-50/70 px-4 py-3 rounded-t-xl">
          <div className="flex items-center gap-2">
            <span className="h-2.5 w-2.5 rounded-full bg-emerald-600" aria-hidden="true" />
            <h2 className="text-[14px] font-bold text-emerald-950">GIỎ XANH — Đang về</h2>
          </div>
          <span className="rounded-full bg-emerald-100 px-2.5 py-0.5 text-[13px] font-semibold text-emerald-900">
            {greenOrders.length} đơn • Đang chờ về
          </span>
        </div>

        <div className="flex flex-1 flex-col gap-3 p-4 xl:max-h-[min(540px,calc(100vh-360px))] xl:overflow-y-auto">
          {greenOrders.length === 0 ? (
            <div className="flex flex-1 flex-col items-center justify-center rounded-lg border border-dashed border-slate-200 bg-slate-50/50 p-6 text-center text-[13px] text-slate-500">
              Không có đơn đang chờ quyết toán.
            </div>
          ) : (
            greenOrders.map((order) => (
              <article
                key={order.orderId}
                className="rounded-xl border border-emerald-200 bg-emerald-50/40 p-3.5 space-y-2.5"
              >
                <div className="flex items-center justify-between gap-2">
                  <span className="font-mono text-[14px] font-bold text-slate-900">
                    {order.orderId}
                  </span>
                  <span className="tabular-nums text-[14px] font-bold text-emerald-700">
                    {formatVnd(order.openExposureVnd)}
                  </span>
                </div>
                <div className="flex flex-wrap items-center gap-2 text-[13px]">
                  <span className="rounded bg-emerald-100 px-2 py-0.5 font-semibold text-emerald-900">
                    Đang về bình thường
                  </span>
                  <span className="text-slate-600">{formatChannelProviderOnly(order.channelOrProvider)}</span>
                </div>
                <div className="flex items-start gap-2 rounded-lg bg-white/80 p-2.5 text-[13px] text-emerald-900 border border-emerald-200/70">
                  <Clock className="mt-0.5 h-4 w-4 shrink-0 text-emerald-700" aria-hidden="true" />
                  <span>{humanizeOverviewSummary(order.graceNote ?? 'Chưa cần hành động, chờ đến hạn quyết toán.')}</span>
                </div>
                <button
                  type="button"
                  disabled
                  aria-disabled="true"
                  className="flex w-full cursor-not-allowed items-center justify-center gap-1.5 rounded-lg border border-slate-300 bg-slate-100 px-3 py-2 text-[13px] font-medium text-slate-500"
                >
                  <Lock className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>{humanizeCtaLabel(order.ctaLabelAccountant)}</span>
                </button>
              </article>
            ))
          )}
        </div>
      </div>
    </section>
  );
}

