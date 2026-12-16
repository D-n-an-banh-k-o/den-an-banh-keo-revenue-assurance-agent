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
import { MERCHANT_OPTIONS } from '../mocks/dashboardMock';
import type { MerchantId, NavScreen, ViewMode } from '../types/revenue';

interface AppShellProps {
  activeMerchantId: MerchantId;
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
    MERCHANT_OPTIONS.find((m) => m.merchantId === activeMerchantId) ?? MERCHANT_OPTIONS[0];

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
        label: '2. Nhật ký KT',
        icon: <BookOpenCheck className="h-4 w-4 shrink-0" />,
        trailing: <Lock className="h-3.5 w-3.5 text-amber-600 shrink-0" aria-label="Chỉ đọc" />,
      },
      {
        id: 'channel',
        label: '3. Kênh & VPBank',
        icon: <BarChart3 className="h-4 w-4 shrink-0" />,
      },
    ];

  return (
    <div className="min-h-screen flex flex-col bg-slate-50 text-slate-900 text-[14px]">
      {/* Fixed Top Header Bar (1-click Merchant Switcher & View Mode Toggle) */}
      <header className="sticky top-0 z-30 border-b border-slate-200 bg-white shadow-2xs">
        <div className="mx-auto flex max-w-[1440px] flex-wrap items-center justify-between gap-4 px-5 py-4 lg:px-8">
          {/* Brand */}
          <div className="flex items-center gap-3.5">
            <div className="flex h-11 w-11 items-center justify-center rounded-xl bg-emerald-700 font-bold text-white text-[16px] tracking-tight">
              VP
            </div>
            <div>
              <div className="font-bold text-slate-900 text-[17px] leading-tight">
                Revenue Assurance
              </div>
              <div className="text-[13px] text-slate-500">
                Đối soát &amp; Bảo vệ Dòng tiền
              </div>
            </div>
          </div>

          {/* 1-Click Merchant Switcher */}
          <div className="flex items-center gap-2">
            <label htmlFor="merchant-switcher" className="sr-only">
              Chọn Merchant đang xem
            </label>
            <div className="relative">
              <select
                id="merchant-switcher"
                value={activeMerchantId}
                onChange={(e) => onSelectMerchant(e.target.value as MerchantId)}
                className="appearance-none rounded-xl border border-slate-300 bg-slate-50 py-2.5 pl-4 pr-10 text-[14px] font-semibold text-slate-900 hover:border-emerald-600 focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
              >
                {MERCHANT_OPTIONS.map((m) => (
                  <option key={m.merchantId} value={m.merchantId}>
                    {m.merchantId} — {m.name} ({m.businessTypeLabel})
                  </option>
                ))}
              </select>
              <ChevronDown
                className="pointer-events-none absolute right-3 top-1/2 h-4 w-4 -translate-y-1/2 text-slate-500"
                aria-hidden="true"
              />
            </div>
          </div>

          {/* Right Controls: View Mode Toggle + Guard Badges */}
          <div className="flex flex-wrap items-center gap-3">
            {/* View Mode Toggle: Chủ shop / Kế toán */}
            <div
              role="group"
              aria-label="Chế độ hiển thị"
              className="inline-flex rounded-xl border border-slate-200 bg-slate-100 p-1"
            >
              <button
                type="button"
                onClick={() => onChangeViewMode('owner')}
                aria-pressed={viewMode === 'owner'}
                className={`rounded-lg px-4 py-2 text-[14px] font-semibold transition-colors ${viewMode === 'owner'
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
                className={`rounded-lg px-4 py-2 text-[14px] font-semibold transition-colors ${viewMode === 'accountant'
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
              title="Bấm để kiểm tra chặn truy cập chéo 403 Forbidden"
              className="inline-flex items-center gap-1.5 rounded-full border border-emerald-200 bg-emerald-50 px-3.5 py-1.5 text-[13px] font-semibold text-emerald-800 hover:bg-emerald-100"
            >
              <UserCheck className="h-4 w-4" aria-hidden="true" />
              <span>Tenant: {activeMerchantId} (403 Guard)</span>
            </button>

            <span className="inline-flex items-center gap-1.5 rounded-full border border-amber-200 bg-amber-50 px-3.5 py-1.5 text-[13px] font-semibold text-amber-800">
              <ShieldCheck className="h-4 w-4" aria-hidden="true" />
              <span>Zero-PII ON</span>
            </span>

            <span className="text-[14px] text-slate-600">
              Tính đến: <strong className="font-semibold text-slate-900">{asOfDate}</strong>
            </span>
          </div>
        </div>
      </header>

      {/* Body Layout: Left Sidebar + Main Content */}
      <div className="mx-auto flex w-full max-w-[1440px] flex-1 flex-col gap-5 px-4 py-5 lg:flex-row lg:px-6">
        {/* Left Sidebar */}
        <aside className="flex w-full shrink-0 flex-col justify-between gap-4 lg:w-56">
          <nav aria-label="Điều hướng chính" className="rounded-xl border border-slate-200 bg-white p-2">
            <ul className="space-y-1">
              {navItems.map((item) => {
                const isActive = activeNav === item.id;
                return (
                  <li key={item.id}>
                    <button
                      type="button"
                      onClick={() => onSelectNav(item.id)}
                      aria-current={isActive ? 'page' : undefined}
                      className={`flex w-full items-center justify-between rounded-lg px-3 py-2.5 text-left text-[13px] font-medium transition-colors ${isActive
                        ? 'bg-emerald-50 text-emerald-800 font-semibold'
                        : 'text-slate-700 hover:bg-slate-50 hover:text-slate-900'
                        }`}
                    >
                      <span className="flex items-center gap-2.5">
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
          <div className="rounded-xl border border-slate-200 bg-white p-3.5 text-[13px] text-slate-700">
            <div className="flex items-center gap-1.5 font-semibold text-slate-900">
              <AlertOctagon className="h-4 w-4 text-emerald-700 shrink-0" aria-hidden="true" />
              <span>{viewMode === 'owner' ? 'Chế độ Chủ shop' : 'Chốt chặn #5'}</span>
            </div>
            <p className="mt-1.5 text-[13px] text-slate-600 leading-relaxed">
              {viewMode === 'owner'
                ? 'Ẩn toàn bộ mã TK (112, 131, 3387, 642), dùng ngôn ngữ đời thường.'
                : `Khóa phạm vi theo ${currentMerchant.merchantId}. Truy vấn chéo trả 403.`}
            </p>
            <div className="mt-2.5 flex items-center justify-between gap-2 border-t border-slate-100 pt-2 text-[13px]">
              <span className="text-slate-500">STK:</span>
              <span className="rounded border border-amber-300 bg-amber-50 px-2 py-0.5 font-mono text-[13px] text-amber-900">
                {currentMerchant.accountMasked}
              </span>
            </div>
          </div>
        </aside>

        {/* Main Content Area */}
        <main className="min-w-0 flex-1">{children}</main>
      </div>
    </div>
  );
}

