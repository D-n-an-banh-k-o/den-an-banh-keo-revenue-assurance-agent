import {
  AlertOctagon,
  BarChart3,
  BookOpenCheck,
  ChevronDown,
  Lock,
  ShieldCheck,
  Store,
  UserCheck,
} from 'lucide-react';
import type { ReactNode } from 'react';
import { MERCHANT_OPTIONS } from '../constants/merchants';
import type { MerchantId, MerchantOption, NavScreen, ViewMode } from '../types/revenue';
import { formatMaskedDisplay } from '../utils/format';

interface AppShellProps {
  activeMerchantId: MerchantId;
  activeMerchant?: MerchantOption;
  onSelectMerchant: (id: MerchantId) => void;
  viewMode: ViewMode;
  onChangeViewMode: (mode: ViewMode) => void;
  activeNav: NavScreen;
  onSelectNav: (nav: NavScreen) => void;
  asOfDate: string;
  onSimulateCrossTenant403: () => void;
  children: ReactNode;
}

export function AppShell({
  activeMerchantId,
  activeMerchant,
  onSelectMerchant,
  viewMode,
  onChangeViewMode,
  activeNav,
  onSelectNav,
  asOfDate,
  onSimulateCrossTenant403,
  children,
}: AppShellProps) {
  const currentMerchant =
    activeMerchant ??
    MERCHANT_OPTIONS.find((m) => m.merchantId === activeMerchantId) ??
    MERCHANT_OPTIONS[0];

  const navItems: Array<{
    id: NavScreen;
    label: string;
    icon: ReactNode;
    trailing?: ReactNode;
  }> = [
    {
      id: 'dashboard',
      label: '1. Tổng quan',
      icon: <Store className="h-4 w-4 shrink-0" />,
    },
    {
      id: 'audit',
      label: '2. Nhật ký Kiểm toán',
      icon: <BookOpenCheck className="h-4 w-4 shrink-0" />,
      trailing: <Lock className="h-4 w-4 text-amber-600 shrink-0" aria-label="Chỉ đọc" />,
    },
    {
      id: 'channel',
      label: '3. Kênh & VPBank',
      icon: <BarChart3 className="h-4 w-4 shrink-0" />,
    },
  ];

  return (
    <div className="min-h-screen flex flex-col overflow-x-clip bg-slate-100/70 text-slate-900 text-[15px] lg:h-screen lg:overflow-hidden">
      {/* Full-Width Top Header Bar (sticky on mobile, fixed flex row on desktop so sidebar never overlaps even when header wraps) */}
      <header className="sticky top-0 z-30 shrink-0 border-b border-slate-200 bg-white shadow-2xs lg:static">
        <div className="flex w-full flex-wrap items-center justify-between gap-3 px-4 py-3.5 lg:px-6">
          {/* Brand */}
          <div className="flex items-center gap-3 shrink-0">
            <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-emerald-700 font-bold text-white text-[16px] tracking-tight">
              VP
            </div>
            <div>
              <div className="font-bold text-slate-900 text-[17px] leading-tight">
                Quản lý Dòng tiền
              </div>
              <div className="text-[13px] text-slate-500">
                Đối soát &amp; Bảo vệ Doanh thu
              </div>
            </div>
          </div>

          {/* 1-Click Merchant Switcher */}
          <div className="flex items-center min-w-0">
            <label htmlFor="merchant-switcher" className="sr-only">
              Chọn Merchant đang xem
            </label>
            <div className="relative">
              <select
                id="merchant-switcher"
                value={activeMerchantId}
                onChange={(e) => onSelectMerchant(e.target.value as MerchantId)}
                className="appearance-none rounded-xl border-2 border-emerald-600/70 bg-emerald-50/40 py-2 pl-3.5 pr-9 text-[14px] font-semibold text-slate-900 hover:border-emerald-700 focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
              >
                {MERCHANT_OPTIONS.map((m) => (
                  <option key={m.merchantId} value={m.merchantId}>
                    {m.merchantId} — {m.name} ({m.businessTypeLabel})
                  </option>
                ))}
              </select>
              <ChevronDown
                className="pointer-events-none absolute right-2.5 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-600"
                aria-hidden="true"
              />
            </div>
          </div>

          {/* Right Controls: View Mode Toggle + Guard Badges */}
          <div className="flex flex-wrap items-center gap-2.5">
            {/* View Mode Toggle: Chủ shop / Kế toán */}
            <div
              role="group"
              aria-label="Chế độ hiển thị"
              className="inline-flex rounded-xl border border-slate-200 bg-slate-100 p-0.5"
            >
              <button
                type="button"
                onClick={() => onChangeViewMode('owner')}
                aria-pressed={viewMode === 'owner'}
                className={`rounded-lg px-3.5 py-1.5 text-[14px] font-semibold transition-colors ${
                  viewMode === 'owner'
                    ? 'bg-emerald-700 text-white shadow-xs'
                    : 'text-slate-700 hover:text-slate-900'
                }`}
              >
                Chủ shop {viewMode === 'owner' ? '✓' : ''}
              </button>
              <button
                type="button"
                onClick={() => onChangeViewMode('accountant')}
                aria-pressed={viewMode === 'accountant'}
                className={`rounded-lg px-3.5 py-1.5 text-[14px] font-semibold transition-colors ${
                  viewMode === 'accountant'
                    ? 'bg-slate-900 text-white shadow-xs'
                    : 'text-slate-700 hover:text-slate-900'
                }`}
              >
                Kế toán {viewMode === 'accountant' ? '✓' : ''}
              </button>
            </div>

            {/* Tenant Isolation (403 Guard) & Zero-PII Badges */}
            <button
              type="button"
              onClick={onSimulateCrossTenant403}
              title="Bấm để kiểm tra cơ chế chặn xem chéo giữa các cửa hàng"
              className="inline-flex items-center gap-1.5 rounded-full border border-emerald-300 bg-emerald-50 px-3 py-1.5 text-[13px] font-semibold text-emerald-800 hover:bg-emerald-100"
            >
              <UserCheck className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>Cửa hàng: {activeMerchantId} (Khóa xem chéo)</span>
            </button>

            <span className="inline-flex items-center gap-1.5 rounded-full border border-amber-300 bg-amber-50 px-3 py-1.5 text-[13px] font-semibold text-amber-900">
              <ShieldCheck className="h-4 w-4 shrink-0" aria-hidden="true" />
              <span>Ẩn thông tin nhạy cảm: BẬT</span>
            </span>

            <span className="whitespace-nowrap text-[13px] text-slate-600">
              Tính đến: <strong className="font-semibold text-slate-900">{asOfDate}</strong>
            </span>
          </div>
        </div>
      </header>

      {/* Body Layout: Independent scrollable Left Sidebar + Main Content on desktop */}
      <div className="flex w-full flex-1 flex-col lg:min-h-0 lg:flex-row">
        {/* Left Sidebar (immune to header wrapping at 1024px–1440px / 110%–150% zoom) */}
        <aside className="flex w-full shrink-0 flex-col justify-between gap-6 border-b border-slate-200 bg-white p-4 lg:w-72 lg:border-b-0 lg:border-r lg:overflow-y-auto">
          <nav aria-label="Điều hướng chính">
            <ul className="space-y-2">
              {navItems.map((item) => {
                const isActive = activeNav === item.id;
                return (
                  <li key={item.id}>
                    <button
                      type="button"
                      onClick={() => onSelectNav(item.id)}
                      aria-current={isActive ? 'page' : undefined}
                      className={`flex w-full items-center justify-between rounded-xl px-4 py-3.5 text-left text-[15px] font-semibold transition-colors ${
                        isActive
                          ? 'bg-emerald-50 text-emerald-800 border border-emerald-200 shadow-2xs'
                          : 'text-slate-700 hover:bg-slate-50 hover:text-slate-900'
                      }`}
                    >
                      <span className="flex items-center gap-3">
                        {item.icon}
                        <span>{item.label}</span>
                      </span>
                      {item.trailing}
                    </button>
                  </li>
                );
              })}
            </ul>
          </nav>

          {/* Bottom Guardrail Summary Card */}
          <div className="rounded-xl border border-dashed border-slate-300 bg-slate-50/80 p-4 text-[14px] text-slate-700">
            <div className="flex items-center gap-2 font-bold text-slate-900 text-[15px]">
              <AlertOctagon className="h-4 w-4 text-emerald-700 shrink-0" aria-hidden="true" />
              <span>{viewMode === 'owner' ? 'Chế độ Chủ shop' : 'Bảo vệ dữ liệu cửa hàng'}</span>
            </div>
            <p className="mt-2 text-[13px] text-slate-600 leading-relaxed">
              {viewMode === 'owner'
                ? 'Ẩn toàn bộ mã tài khoản kế toán, dùng ngôn ngữ đời thường.'
                : `Chỉ hiển thị dữ liệu của ${currentMerchant.merchantId}, tự động chặn xem chéo cửa hàng khác.`}
            </p>
            <div className="mt-3 flex items-center justify-between gap-2 border-t border-slate-200 pt-2.5 text-[13px]">
              <span className="font-medium text-slate-500">Số TK:</span>
              <span className="rounded border border-dashed border-amber-400 bg-amber-50 px-2 py-0.5 text-[13px] font-semibold text-amber-900">
                {formatMaskedDisplay(currentMerchant.accountMasked, 'account')}
              </span>
            </div>
          </div>
        </aside>

        {/* Main Content Area */}
        <main className="min-w-0 flex-1 p-5 lg:overflow-y-auto lg:p-6">{children}</main>
      </div>
    </div>
  );
}
