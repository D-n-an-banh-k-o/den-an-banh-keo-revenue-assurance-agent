import { KeyRound, Lock, ShieldCheck, UserPlus } from 'lucide-react';
import { useState } from 'react';
import { loginApi, registerApi } from '../api/apiClient';
import { MERCHANT_OPTIONS } from '../mocks/dashboardMock';
import type { AuthRole, AuthTokenResponse } from '../types/auth';

interface LoginPageProps {
  bannerError?: string | null;
  onAuthenticated: (session: AuthTokenResponse) => void;
}

const DEMO_ACCOUNTS: Array<{
  username: string;
  label: string;
  merchantId: string;
  role: AuthRole;
}> = [
    { username: 'mch018_owner', label: 'MCH-018 • Chủ shop (OWNER)', merchantId: 'MCH-018', role: 'OWNER' },
    { username: 'mch018_acc', label: 'MCH-018 • Kế toán (ACCOUNTANT)', merchantId: 'MCH-018', role: 'ACCOUNTANT' },
    { username: 'mch011_owner', label: 'MCH-011 • Chủ shop (OWNER)', merchantId: 'MCH-011', role: 'OWNER' },
    { username: 'mch011_maker', label: 'MCH-011 • Kế toán Maker', merchantId: 'MCH-011', role: 'ACCOUNTANT' },
    { username: 'mch011_checker', label: 'MCH-011 • Checker cấp 2', merchantId: 'MCH-011', role: 'CHECKER' },
    { username: 'mch002_owner', label: 'MCH-002 • Chủ hộ Cô Ba (OWNER)', merchantId: 'MCH-002', role: 'OWNER' },
  ];

export function LoginPage({ bannerError, onAuthenticated }: LoginPageProps) {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [displayName, setDisplayName] = useState('');
  const [merchantId, setMerchantId] = useState('MCH-018');
  const [role, setRole] = useState<AuthRole>('ACCOUNTANT');
  const [inviteCode, setInviteCode] = useState('DABK-MCH-018');
  const [submitting, setSubmitting] = useState(false);
  const [errorMsg, setErrorMsg] = useState<string | null>(bannerError ?? null);

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitting(true);
    setErrorMsg(null);
    try {
      const session =
        mode === 'login'
          ? await loginApi({ username: username.trim(), password })
          : await registerApi({
            username: username.trim(),
            password,
            displayName: displayName.trim(),
            merchantId,
            role,
            inviteCode: inviteCode.trim(),
          });
      onAuthenticated(session);
    } catch (err: unknown) {
      setErrorMsg(err instanceof Error ? err.message : 'Xác thực thất bại.');
    } finally {
      setSubmitting(false);
    }
  };

  const handleQuickFill = async (demoUsername: string) => {
    const demoPass = 'DabkDemo@2026';
    setMode('login');
    setUsername(demoUsername);
    setPassword(demoPass);
    setSubmitting(true);
    setErrorMsg(null);
    try {
      const session = await loginApi({ username: demoUsername, password: demoPass });
      onAuthenticated(session);
    } catch (err: unknown) {
      setErrorMsg(err instanceof Error ? err.message : 'Đăng nhập demo thất bại.');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="min-h-screen bg-slate-100 flex items-center justify-center p-4">
      <div className="w-full max-w-4xl grid grid-cols-1 lg:grid-cols-5 overflow-hidden rounded-2xl border border-slate-200 bg-white shadow-lg">
        {/* Left VPBank Branding & Security Controls Info */}
        <div className="lg:col-span-2 bg-linear-to-br from-emerald-950 via-emerald-900 to-emerald-800 p-6 text-white flex flex-col justify-between gap-6">
          <div>
            <div className="inline-flex items-center gap-2 rounded-lg bg-emerald-700/60 px-3 py-1.5 text-[12px] font-bold tracking-wide text-emerald-100 border border-emerald-500/40">
              <ShieldCheck className="h-4 w-4 text-emerald-300" />
              <span>VPBANK REVENUE ASSURANCE</span>
            </div>
            <h1 className="mt-4 text-[22px] font-bold leading-snug">
              Đối soát &amp; Bảo vệ Dòng tiền Đa kênh
            </h1>

          </div>


        </div>

        {/* Right Login / Register Form */}
        <div className="lg:col-span-3 p-6 lg:p-8 flex flex-col justify-between gap-5">
          <div>
            <div className="inline-flex rounded-xl border border-slate-200 bg-slate-100 p-1">
              <button
                type="button"
                onClick={() => {
                  setMode('login');
                  setErrorMsg(null);
                }}
                className={`inline-flex items-center gap-1.5 rounded-lg px-4 py-1.5 text-[14px] font-semibold transition-colors ${mode === 'login' ? 'bg-emerald-700 text-white shadow-xs' : 'text-slate-600 hover:text-slate-900'
                  }`}
              >
                <KeyRound className="h-4 w-4" />
                <span>Đăng nhập</span>
              </button>
              <button
                type="button"
                onClick={() => {
                  setMode('register');
                  setErrorMsg(null);
                }}
                className={`inline-flex items-center gap-1.5 rounded-lg px-4 py-1.5 text-[14px] font-semibold transition-colors ${mode === 'register' ? 'bg-slate-900 text-white shadow-xs' : 'text-slate-600 hover:text-slate-900'
                  }`}
              >
                <UserPlus className="h-4 w-4" />
                <span>Đăng ký Merchant</span>
              </button>
            </div>

            {errorMsg && (
              <div
                role="alert"
                className="mt-4 rounded-xl border border-red-300 bg-red-50 px-3.5 py-2.5 text-[13px] font-medium text-red-900"
              >
                {errorMsg}
              </div>
            )}

            <form onSubmit={handleSubmit} className="mt-4 space-y-3.5">
              <div>
                <label className="block text-[13px] font-semibold text-slate-700">
                  Tên đăng nhập
                </label>
                <input
                  type="text"
                  required
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  placeholder="vd: mch018_owner"
                  className="mt-1 w-full rounded-xl border border-slate-300 px-3.5 py-2 text-[14px] focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
                />
              </div>

              <div>
                <label className="block text-[13px] font-semibold text-slate-700">
                  Mật khẩu
                </label>
                <input
                  type="password"
                  required
                  minLength={mode === 'register' ? 8 : 1}
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="••••••••"
                  className="mt-1 w-full rounded-xl border border-slate-300 px-3.5 py-2 text-[14px] focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
                />
              </div>

              {mode === 'register' && (
                <>
                  <div>
                    <label className="block text-[13px] font-semibold text-slate-700">
                      Họ tên hiển thị (ghi vào Audit Trail / Maker-Checker)
                    </label>
                    <input
                      type="text"
                      required
                      value={displayName}
                      onChange={(e) => setDisplayName(e.target.value)}
                      placeholder="vd: Lê Thị E"
                      className="mt-1 w-full rounded-xl border border-slate-300 px-3.5 py-2 text-[14px] focus:border-emerald-700 focus:outline-none focus:ring-2 focus:ring-emerald-700/20"
                    />
                  </div>

                  <div className="grid grid-cols-1 sm:grid-cols-2 gap-3">
                    <div>
                      <label className="block text-[13px] font-semibold text-slate-700">
                        Merchant gắn cố định
                      </label>
                      <select
                        value={merchantId}
                        onChange={(e) => {
                          const next = e.target.value;
                          setMerchantId(next);
                          setInviteCode(`DABK-${next}`);
                        }}
                        className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-[14px] bg-white focus:border-emerald-700 focus:outline-none"
                      >
                        {MERCHANT_OPTIONS.map((m) => (
                          <option key={m.merchantId} value={m.merchantId}>
                            {m.merchantId} — {m.name}
                          </option>
                        ))}
                      </select>
                    </div>
                    <div>
                      <label className="block text-[13px] font-semibold text-slate-700">
                        Vai trò (RBAC)
                      </label>
                      <select
                        value={role}
                        onChange={(e) => setRole(e.target.value as AuthRole)}
                        className="mt-1 w-full rounded-xl border border-slate-300 px-3 py-2 text-[14px] bg-white focus:border-emerald-700 focus:outline-none"
                      >
                        <option value="OWNER">OWNER (Chủ shop / Cấp Consent)</option>
                        <option value="ACCOUNTANT">ACCOUNTANT (Kế toán / Maker)</option>
                        <option value="CHECKER">CHECKER (Duyệt cấp 2)</option>
                      </select>
                    </div>
                  </div>

                  <div>
                    <label className="block text-[13px] font-semibold text-slate-700">
                      Mã mời Merchant (<code>DABK-&lt;MERCHANT_ID&gt;</code>)
                    </label>
                    <input
                      type="text"
                      required
                      value={inviteCode}
                      onChange={(e) => setInviteCode(e.target.value)}
                      className="mt-1 w-full rounded-xl border border-slate-300 px-3.5 py-2 text-[14px] font-mono focus:border-emerald-700 focus:outline-none"
                    />
                  </div>
                </>
              )}

              <button
                type="submit"
                disabled={submitting}
                className="w-full inline-flex items-center justify-center gap-2 rounded-xl bg-emerald-700 px-4 py-2.5 text-[14px] font-bold text-white hover:bg-emerald-800 disabled:opacity-50"
              >
                <Lock className="h-4 w-4" />
                <span>
                  {submitting
                    ? 'Đang xử lý...'
                    : mode === 'login'
                      ? 'Đăng nhập & Nhận JWT'
                      : 'Đăng ký tài khoản gắn Merchant'}
                </span>
              </button>
            </form>
          </div>

          {/* Quick Demo Accounts */}
          <div className="border-t border-slate-200 pt-4">
            <div className="text-[12px] font-bold uppercase tracking-wide text-slate-500 mb-2">
              Đăng nhập nhanh tài khoản Demo (mật khẩu mặc định: <code>DabkDemo@2026</code>)
            </div>
            <div className="grid grid-cols-1 sm:grid-cols-2 gap-1.5">
              {DEMO_ACCOUNTS.map((acc) => (
                <button
                  key={acc.username}
                  type="button"
                  disabled={submitting}
                  onClick={() => void handleQuickFill(acc.username)}
                  className="text-left rounded-lg border border-slate-200 bg-slate-50 px-2.5 py-1.5 text-[12px] font-medium text-slate-700 hover:border-emerald-500 hover:bg-emerald-50 hover:text-emerald-900 transition-colors"
                >
                  {acc.label}
                </button>
              ))}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
