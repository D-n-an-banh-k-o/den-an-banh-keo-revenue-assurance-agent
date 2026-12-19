import type { MerchantDashboardData, ViewMode } from '../types/revenue';
import { formatVnd } from '../utils/format';
import { ActionBuckets } from '../components/ActionBuckets';

interface DashboardPageProps {
  data: MerchantDashboardData;
  viewMode: ViewMode;
  onInspectOrder: (orderId: string) => void;
}

export function DashboardPage({ data, viewMode, onInspectOrder }: DashboardPageProps) {
  const { kpi, nonSalesItems, nonSalesAccountMasked } = data;
  const customerMoneyVnd = kpi.customerMoneyExposureVnd ?? kpi.redExposureVnd;
  const merchantReceivableVnd = kpi.merchantReceivableExposureVnd ?? kpi.yellowExposureVnd;

  return (
    <div className="flex flex-col gap-5">
      {/* Owner mode greeting banner (Màn 1B) */}
      {viewMode === 'owner' && (
        <div className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-emerald-200 bg-emerald-50/70 px-4 py-3">
          <p className="text-[14px] font-medium text-emerald-950">{data.ownerGreeting}</p>
          <span className="rounded-full bg-emerald-100 px-3 py-1 text-[13px] font-semibold text-emerald-800">
            Ngôn ngữ đơn giản
          </span>
        </div>
      )}

      {/* KPI Summary Cards */}
      {viewMode === 'accountant' ? (
        <section
          aria-label="Chỉ số tổng quan"
          className="grid grid-cols-1 gap-3.5 sm:grid-cols-2 xl:grid-cols-4"
        >
          <div className="rounded-xl border border-slate-200 bg-white p-4">
            <div className="text-[13px] text-slate-500">
              Tổng doanh thu ({kpi.totalOrdersCount} đơn)
            </div>
            <div className="mt-1 tabular-nums text-[22px] font-bold text-slate-900">
              {formatVnd(kpi.totalRevenueVnd)}
            </div>
            <div className="mt-1 text-[13px] text-slate-500">
              Đang kết nối {kpi.connectedChannelsCount} kênh bán
            </div>
          </div>

          <div className="rounded-xl border border-red-200 bg-white p-4">
            <div className="flex items-center gap-1.5 text-[13px] font-medium text-red-800">
              <span className="h-2 w-2 rounded-full bg-red-600" aria-hidden="true" />
              <span>Giỏ Đỏ (Nợ hoàn khách P1)</span>
            </div>
            <div className="mt-1 tabular-nums text-[22px] font-bold text-red-700">
              {formatVnd(customerMoneyVnd)}
            </div>
            <div className="mt-1 text-[13px] text-slate-500">
              {kpi.redCount} đơn nợ hoàn tiền khách (tách riêng)
            </div>
          </div>

          <div className="rounded-xl border border-amber-200 bg-white p-4">
            <div className="flex items-center gap-1.5 text-[13px] font-medium text-amber-800">
              <span className="h-2 w-2 rounded-full bg-amber-500" aria-hidden="true" />
              <span>Giỏ Vàng (Phải thu về shop)</span>
            </div>
            <div className="mt-1 tabular-nums text-[22px] font-bold text-amber-700">
              {formatVnd(merchantReceivableVnd, { showPlus: true })}
            </div>
            <div className="mt-1 text-[13px] text-slate-500">{kpi.yellowBreakdownLabel}</div>
          </div>

          <div className="rounded-xl border border-emerald-200 bg-white p-4">
            <div className="flex items-center gap-1.5 text-[13px] font-medium text-emerald-800">
              <span className="h-2 w-2 rounded-full bg-emerald-600" aria-hidden="true" />
              <span>Giỏ Xanh (Đang về)</span>
            </div>
            <div className="mt-1 tabular-nums text-[22px] font-bold text-emerald-700">
              {formatVnd(kpi.greenAmountVnd)}
            </div>
            <div className="mt-1 text-[13px] text-slate-500">
              Đang về đúng hạn • Chưa cần xử lý
            </div>
          </div>
        </section>
      ) : (
        <section aria-label="Tóm tắt cho Chủ shop" className="grid grid-cols-1 gap-4 md:grid-cols-3">
          <div className="rounded-xl border border-slate-200 border-t-4 border-t-red-500 bg-white p-4">
            <div className="flex items-center gap-1.5 text-[13px] font-medium text-red-800">
              <span className="h-2 w-2 rounded-full bg-red-600" aria-hidden="true" />
              <span>Tiền cần hoàn khách</span>
            </div>
            <div className="mt-1 tabular-nums text-[22px] font-bold text-red-700">
              {formatVnd(customerMoneyVnd)}
            </div>
            <div className="mt-1 text-[13px] text-slate-500">
              {kpi.redCount === 0 ? 'Không có đơn thu trùng' : `${kpi.redCount} đơn ưu tiên hoàn ngay`}
            </div>
          </div>

          <div className="rounded-xl border border-slate-200 border-t-4 border-t-amber-500 bg-white p-4">
            <div className="flex items-center gap-1.5 text-[13px] font-medium text-amber-800">
              <span className="h-2 w-2 rounded-full bg-amber-500" aria-hidden="true" />
              <span>Việc cần kiểm tra</span>
            </div>
            <div className="mt-1 text-[22px] font-bold text-amber-700">
              {kpi.yellowCount} đơn cần xem
            </div>
            <div className="mt-1 text-[13px] text-slate-500">{kpi.yellowBreakdownLabel}</div>
          </div>

          <div className="rounded-xl border border-slate-200 border-t-4 border-t-emerald-600 bg-white p-4">
            <div className="flex items-center gap-1.5 text-[13px] font-medium text-emerald-800">
              <span className="h-2 w-2 rounded-full bg-emerald-600" aria-hidden="true" />
              <span>Tiền đang về tài khoản</span>
            </div>
            <div className="mt-1 text-[22px] font-bold text-emerald-700">Đúng hạn</div>
            <div className="mt-1 text-[13px] text-slate-500">Chưa cần khiếu nại</div>
          </div>
        </section>
      )}

      {/* 3 Action Buckets (Màn 1A) or Priority List (Màn 1B) */}
      <ActionBuckets orders={data.orders} viewMode={viewMode} onInspectOrder={onInspectOrder} />

      {/* Non-Sales Cashflow Separation Bar */}
      <section
        aria-label="Tiền không phải doanh thu bán hàng"
        className="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-amber-300 bg-amber-50/70 px-4 py-3 text-[13px]"
      >
        <div className="flex flex-wrap items-center gap-3">
          <span className="font-bold uppercase tracking-wide text-amber-950">
            {viewMode === 'owner'
              ? 'Tiền không phải bán hàng (đã tách riêng):'
              : 'Tiền không phải doanh thu bán hàng:'}
          </span>
          {nonSalesItems.map((item) => (
            <span
              key={item.labelAccountant}
              className="inline-flex items-center gap-1.5 rounded-lg border border-amber-200 bg-white px-2.5 py-1 text-[13px] text-slate-800"
            >
              <span>{viewMode === 'owner' ? item.labelOwner : item.labelAccountant}:</span>
              <strong className="tabular-nums font-semibold text-slate-900">
                {formatVnd(item.amountVnd, { showPlus: item.amountVnd > 0 })}
              </strong>
              {item.noteBadge && (
                <span className="rounded bg-amber-100 px-1.5 py-0.5 text-[13px] font-medium text-amber-900">
                  {item.noteBadge}
                </span>
              )}
            </span>
          ))}
        </div>
        <div className="flex items-center gap-2 text-[13px] text-slate-600">
          <span>Đã tách khỏi doanh thu •</span>
          <span className="rounded border border-amber-300 bg-white px-2 py-0.5 font-mono text-[13px] text-amber-900">
            {nonSalesAccountMasked}
          </span>
        </div>
      </section>
    </div>
  );
}

