import { useState } from "react";
import { Navigate, useLocation, useNavigate } from "react-router-dom";
import { LockKeyhole, Server, UserRound } from "lucide-react";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { LanguageSelect } from "@/components/language-select";
import { useAuth } from "@/hooks/use-auth";
import { serverSetupUrl } from "@/lib/clipboard";
import { loadStoredSession } from "@/lib/storage";
import { useI18n } from "@/lib/i18n";

const DEFAULT_API_BASE_URL = import.meta.env.VITE_DEFAULT_API_BASE_URL || `${window.location.protocol}//${window.location.hostname}:8787`;

export function LoginPage() {
  const { t } = useI18n();
  const navigate = useNavigate();
  const location = useLocation();
  const { login, session } = useAuth();
  const [apiBaseUrl, setApiBaseUrl] = useState(() => session?.apiBaseUrl ?? loadStoredSession()?.apiBaseUrl ?? DEFAULT_API_BASE_URL);
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [error, setError] = useState<string | null>(null);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const routeState = location.state as { from?: unknown; reason?: unknown } | null;
  const returnTo = safeReturnTo(routeState?.from);
  const sessionReason = typeof routeState?.reason === "string" ? routeState.reason : null;
  if (session) return <Navigate to={returnTo} replace />;

  async function submit(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault(); setIsSubmitting(true); setError(null);
    try {
      await login(apiBaseUrl, { username: username.trim(), password });
      navigate(returnTo, { replace: true });
    } catch (reason) { setError(reason instanceof Error ? reason.message : t("无法登录管理台。")); }
    finally { setIsSubmitting(false); }
  }

  return <div className="flex min-h-dvh items-start justify-center px-4 py-4 lg:items-center lg:py-10">
    <div className="grid w-full max-w-5xl gap-6 lg:grid-cols-[1.1fr,0.9fr]">
      <Card className="hidden border-white/70 bg-white/85 backdrop-blur lg:block">
        <CardHeader><div className="mb-2 flex justify-end"><LanguageSelect compact /></div><div className="flex items-center gap-3"><img src="/component-vault-logo.png" alt="Component Vault" width={48} height={48} className="h-12 w-12 object-contain"/><CardTitle className="text-3xl">Component Vault 管理台</CardTitle></div><CardDescription className="text-base">{t("使用账户密码连接自托管库存服务。管理员可管理账户、角色和细粒度权限。")}</CardDescription></CardHeader>
        <CardContent className="grid gap-4 text-sm text-slate-600"><div className="rounded-2xl border bg-slate-50/80 p-4"><p className="font-medium text-slate-900">{t("管理台功能")}</p><ul className="mt-3 space-y-2"><li>{t("库存和 BOM 管理")}</li><li>{t("三类库存及分类标签")}</li><li>{t("账户、设备令牌及权限管理")}</li></ul></div><div className="rounded-2xl border border-sky-100 bg-sky-50/80 p-4"><p className="font-medium text-sky-950">{t("连接地址")}</p><p className="mt-2">{t("API 默认端口为 8787，Web 管理台默认端口为 8081。")}</p></div></CardContent>
      </Card>
      <Card className="border-white/70 bg-white/92">
        <CardHeader><div className="mb-3 flex items-center justify-between lg:hidden"><img src="/component-vault-logo.png" alt="" width={36} height={36}/><LanguageSelect compact /></div><h1 className="text-xl font-semibold lg:hidden">Component Vault</h1><CardTitle>{t("账户登录")}</CardTitle><CardDescription>{t("使用管理员或普通用户账户名和密码登录。")}</CardDescription></CardHeader>
        <CardContent><form className="space-y-4" onSubmit={submit}>
          {sessionReason ? <Alert><AlertTitle>{t("需要重新登录")}</AlertTitle><AlertDescription>{sessionReason}</AlertDescription></Alert> : null}
          <label className="block space-y-2 text-sm font-medium"><span className="flex items-center gap-2"><Server className="h-4 w-4"/>{t("API 地址")}</span><Input autoComplete="url" value={apiBaseUrl} onChange={(e) => setApiBaseUrl(e.target.value)} placeholder="http://localhost:8787"/></label>
          <label className="block space-y-2 text-sm font-medium"><span className="flex items-center gap-2"><UserRound className="h-4 w-4"/>{t("用户名")}</span><Input autoComplete="username" value={username} onChange={(e) => setUsername(e.target.value)} required/></label>
          <label className="block space-y-2 text-sm font-medium"><span className="flex items-center gap-2"><LockKeyhole className="h-4 w-4"/>{t("密码")}</span><Input type="password" autoComplete="current-password" value={password} onChange={(e) => setPassword(e.target.value)} required/></label>
          {error ? <Alert variant="destructive"><AlertTitle>{t("登录失败")}</AlertTitle><AlertDescription>{error}</AlertDescription></Alert> : null}
          <Button className="w-full min-h-11" disabled={isSubmitting} type="submit">{isSubmitting ? t("正在验证…") : t("登录管理台")}</Button>
          <div className="flex justify-end text-sm">{serverSetupUrl(apiBaseUrl) ? <a className="text-teal-700 underline" href={serverSetupUrl(apiBaseUrl)} target="_blank" rel="noopener noreferrer">{t("服务端首次配置")}</a> : null}</div>
        </form></CardContent>
      </Card>
    </div>
  </div>;
}

function safeReturnTo(value: unknown) {
  if (typeof value !== "string" || !value.startsWith("/") || value.startsWith("//")) return "/dashboard";
  const parsed = new URL(value, "https://component-vault.local");
  return ["/dashboard", "/inventory", "/inventory-types", "/parts", "/bom", "/bom-presets", "/sync", "/settings"].includes(parsed.pathname) ? `${parsed.pathname}${parsed.search}${parsed.hash}` : "/dashboard";
}
