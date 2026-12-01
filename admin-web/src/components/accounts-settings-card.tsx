import { useMemo, useState, type FormEvent } from "react";
import { Alert, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { useAuth } from "@/hooks/use-auth";
import { ApiError, deleteJson, patchJson, postJson, putJson, requestJson } from "@/lib/api";
import { copyText } from "@/lib/clipboard";
import type { AccountPermission, AccountRole, ManagedAccount } from "@/lib/types";

const permissionLabels: Array<[AccountPermission, string]> = [
  ["inventory.read", "查看库存"], ["inventory.write", "入库、出库及编辑库存"], ["inventory.delete", "删除库存记录"],
  ["categories.manage", "管理库存分类和自动分类规则"], ["bom.read", "查看 BOM"], ["bom.write", "导入及编辑 BOM"],
  ["bom.issue", "执行 BOM 配料及批量出库"], ["backup.export", "导出库存备份"], ["backup.restore", "合并导入及完整恢复备份"],
  ["audit.read", "查看同步审计和冲突记录"],
];
const roleLabels: Record<Exclude<AccountRole, "admin">, string> = { user: "标准用户", manager: "库存管理员", operator: "库存操作员", viewer: "只读用户" };
type CreatedAccount = ManagedAccount & { api_token: string; initial_password: string };
type DeviceToken = { token_id: string; label: string; active: boolean; created_at: string; last_used_at: string | null };

export function AccountsSettingsCard() {
  const { session, logout } = useAuth();
  const resource = useAdminResource<ManagedAccount[]>("/admin-api/accounts");
  const warehouse = useAdminResource<{ shared: boolean; generation: number }>("/admin-api/accounts/warehouse-access");
  const [name, setName] = useState("");
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [role, setRole] = useState<Exclude<AccountRole, "admin">>("user");
  const [permissions, setPermissions] = useState<AccountPermission[]>([]);
  const [drafts, setDrafts] = useState<Record<string, { name: string; username: string; role: Exclude<AccountRole, "admin">; permissions: AccountPermission[] }>>({});
  const [passwordDrafts, setPasswordDrafts] = useState<Record<string, string>>({});
  const [tokens, setTokens] = useState<Record<string, DeviceToken[]>>({});
  const [visibleTokens, setVisibleTokens] = useState<string | null>(null);
  const [adminTokens, setAdminTokens] = useState<DeviceToken[]>([]);
  const [adminTokensVisible, setAdminTokensVisible] = useState(false);
  const [issued, setIssued] = useState<CreatedAccount | null>(null);
  const [rotatedToken, setRotatedToken] = useState<string | null>(null);
  const [copied, setCopied] = useState(false);
  const [busy, setBusy] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);
  const [deleteTarget, setDeleteTarget] = useState<ManagedAccount | null>(null);
  const [deleteName, setDeleteName] = useState("");

  const accounts = resource.data ?? [];
  const defaultPermissions = useMemo(() => ({
    viewer: ["inventory.read", "bom.read", "backup.export"],
    operator: ["inventory.read", "inventory.write", "bom.read", "bom.write", "bom.issue", "backup.export"],
    manager: ["inventory.read", "inventory.write", "inventory.delete", "categories.manage", "bom.read", "bom.write", "bom.issue", "backup.export", "backup.restore"],
    user: ["inventory.read", "inventory.write", "categories.manage", "bom.read", "bom.write", "bom.issue", "backup.export", "backup.restore"],
  } as Record<Exclude<AccountRole, "admin">, AccountPermission[]>), []);

  async function act(key: string, operation: () => Promise<unknown>, success: string) {
    setBusy(key); setError(null); setNotice(null);
    try { await operation(); setNotice(success); await resource.reload(); }
    catch (caught) { if (caught instanceof ApiError && caught.status === 401) { logout(); return; } setError(caught instanceof Error ? caught.message : "账户操作失败。"); }
    finally { setBusy(null); }
  }

  function accountDraft(account: ManagedAccount) {
    return drafts[account.account_id] ?? { name: account.name, username: account.username, role: account.role, permissions: account.permissions };
  }

  function updateDraft(account: ManagedAccount, patch: Partial<ReturnType<typeof accountDraft>>) {
    setDrafts((previous) => ({ ...previous, [account.account_id]: { ...accountDraft(account), ...patch } }));
  }

  function create(event: FormEvent) {
    event.preventDefault();
    if (!session) return;
    if (!name.trim() || username.trim().length < 3) { setError("请填写账户显示名称和至少 3 个字符的登录用户名。"); return; }
    void act("create", async () => {
      const created = await postJson<CreatedAccount>(session, "/admin-api/accounts", {
        name: name.trim(), username: username.trim(), password: password || undefined,
        role, permissions: permissions.length ? permissions : defaultPermissions[role],
      });
      setIssued(created); setCopied(false); setName(""); setUsername(""); setPassword(""); setPermissions([]); setRole("user");
    }, "账户已创建。请立即保存初始密码和设备令牌。");
  }

  async function loadTokens(accountId: string) {
    if (!session) return;
    try { const result = await requestJson<DeviceToken[]>(session, `/admin-api/accounts/${encodeURIComponent(accountId)}/tokens`); setTokens((prev) => ({ ...prev, [accountId]: result })); setVisibleTokens(accountId); }
    catch (reason) { setError(reason instanceof Error ? reason.message : "无法读取设备令牌。"); }
  }

  async function loadAdminTokens() {
    if (!session) return;
    try { setAdminTokens(await requestJson<DeviceToken[]>(session, "/admin-api/accounts/admin/tokens")); setAdminTokensVisible(true); }
    catch (reason) { setError(reason instanceof Error ? reason.message : "无法读取管理员设备令牌。"); }
  }

  return <Card className="bg-white/90">
    <CardHeader><CardTitle>账户与权限管理</CardTitle><CardDescription>使用用户名和密码登录。角色用于快速套用权限模板，勾选项决定实际 API 访问范围。管理员账户保留服务端配置的专用身份。</CardDescription></CardHeader>
    <CardContent className="space-y-5">
      {resource.error ? <Alert variant="destructive"><AlertTitle>无法读取账户</AlertTitle><AlertDescription>{resource.error} <Button size="sm" variant="outline" onClick={() => void resource.reload()}>重试</Button></AlertDescription></Alert> : null}
      {notice ? <Alert><AlertDescription>{notice}</AlertDescription></Alert> : null}
      {error ? <Alert variant="destructive"><AlertDescription>{error}</AlertDescription></Alert> : null}
      <section className="space-y-2 rounded-xl border p-3">
        <h3 className="font-semibold">账号仓库互通</h3>
        <label className="flex items-center gap-2 text-sm"><input type="checkbox" role="switch" checked={warehouse.data?.shared ?? true} disabled={!warehouse.data || busy !== null} onChange={(event) => {
          if (!session) return;
          const shared = event.target.checked;
          if (!window.confirm(shared
            ? "开启后，所有账号与管理员共同管理同一仓库。已有独立仓库将保留，不会自动合并；可使用 PACK 合并导入。确认开启？"
            : "关闭后，各账号切回自己的独立仓库；原有共享仓库保留给管理员。确认关闭？")) return;
          void act("warehouse", async () => { await putJson(session, "/admin-api/accounts/warehouse-access", { shared }); await warehouse.reload(); }, "仓库互通设置已保存，请刷新库存页面。正在确认的手机端传输需重新检查。");
        }}/>所有账号共用仓库（默认开启）</label>
        <p className="text-xs text-muted-foreground">开启时，网页与 Android 均访问同一仓库，并继续遵守各账号权限。关闭时，各账号库存、照片、流水及 BOM 独立存储。切换不会删除或自动合并已有数据。</p>
        {warehouse.error ? <p className="text-sm text-destructive">{warehouse.error} <Button size="sm" variant="outline" onClick={() => void warehouse.reload()}>重试</Button></p> : null}
      </section>
      <section className="space-y-2 rounded-xl border p-3">
        <div className="flex flex-wrap items-center justify-between gap-2"><div><h3 className="font-semibold">管理员设备令牌</h3><p className="text-xs text-muted-foreground">管理员 Android 登录后会获得独立令牌，可单独撤销，不影响 Web 管理员密码。</p></div><Button type="button" size="sm" variant="outline" onClick={() => adminTokensVisible ? setAdminTokensVisible(false) : void loadAdminTokens()}>{adminTokensVisible ? "收起" : "查看设备令牌"}</Button></div>
        {adminTokensVisible ? <div className="space-y-2">{adminTokens.map((token) => <div key={token.token_id} className="flex flex-wrap items-center justify-between gap-2 border-t pt-2 text-xs"><span>{token.label} · {token.active ? "有效" : "已撤销"} · {token.last_used_at ?? "尚未使用"}</span>{token.active ? <Button size="sm" variant="destructive" onClick={() => { if (!session) return; void act(token.token_id, () => deleteJson(session, `/admin-api/accounts/admin/tokens/${encodeURIComponent(token.token_id)}`), "管理员设备令牌已撤销。").then(() => void loadAdminTokens()); }}>撤销</Button> : null}</div>)}{adminTokens.length === 0 ? <p className="text-xs text-muted-foreground">尚无管理员设备令牌。</p> : null}</div> : null}
      </section>

      <form className="space-y-3 rounded-xl border p-3" onSubmit={create}>
        <h3 className="font-semibold">创建账户</h3>
        <div className="grid gap-2 sm:grid-cols-2">
          <label className="space-y-1 text-sm">显示名称<Input value={name} onChange={(e) => setName(e.target.value)} required maxLength={120}/></label>
          <label className="space-y-1 text-sm">登录用户名<Input value={username} onChange={(e) => setUsername(e.target.value)} required minLength={3} maxLength={120} autoComplete="off"/></label>
          <label className="space-y-1 text-sm">初始密码（留空自动生成）<Input type="password" value={password} onChange={(e) => setPassword(e.target.value)} minLength={10} maxLength={256} autoComplete="new-password"/></label>
          <label className="space-y-1 text-sm">角色模板<select className="min-h-10 w-full rounded-md border bg-background px-3" value={role} onChange={(e) => { const next = e.target.value as typeof role; setRole(next); setPermissions(defaultPermissions[next]); }}><option value="user">标准用户</option><option value="manager">库存管理员</option><option value="operator">库存操作员</option><option value="viewer">只读用户</option></select></label>
        </div>
        <fieldset className="space-y-2"><legend className="text-sm font-medium">细粒度权限</legend><div className="grid gap-2 sm:grid-cols-2">{permissionLabels.map(([permission, label]) => <label key={permission} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={permissions.includes(permission)} onChange={(e) => setPermissions((previous) => e.target.checked ? [...previous, permission] : previous.filter((value) => value !== permission))}/>{label}</label>)}</div></fieldset>
        <Button type="submit" disabled={busy !== null}>创建账户</Button>
      </form>

      {issued ? <Alert><AlertTitle>账户已创建，请保存以下一次性凭据</AlertTitle><AlertDescription className="space-y-2"><p>用户名：<strong>{issued.username}</strong></p><p>初始密码：<code className="break-all">{issued.initial_password}</code></p><p>设备 API Token：<code className="break-all">{issued.api_token}</code></p><Button size="sm" variant="outline" onClick={async () => setCopied(await copyText(`用户名：${issued.username}\n初始密码：${issued.initial_password}\n设备 API Token：${issued.api_token}`))}>{copied ? "已复制" : "复制全部凭据"}</Button><Button size="sm" variant="ghost" onClick={() => setIssued(null)}>关闭</Button></AlertDescription></Alert> : null}
      {rotatedToken ? <Alert><AlertTitle>新设备令牌仅显示一次</AlertTitle><AlertDescription className="space-y-2"><code className="block break-all">{rotatedToken}</code><Button size="sm" variant="outline" onClick={async () => setCopied(await copyText(rotatedToken))}>{copied ? "已复制" : "复制令牌"}</Button><Button size="sm" variant="ghost" onClick={() => setRotatedToken(null)}>关闭</Button></AlertDescription></Alert> : null}

      {accounts.length === 0 ? <p className="text-sm text-muted-foreground">暂无普通用户账户。</p> : null}
      <div className="space-y-3">{accounts.map((account) => {
        const draft = accountDraft(account);
        return <div key={account.account_id} className="space-y-3 rounded-xl border p-3 sm:p-4">
          <div className="flex flex-wrap items-center justify-between gap-2"><div><p className="font-semibold">{account.name}</p><p className="text-xs text-muted-foreground">{account.username} · {roleLabels[account.role]} · {account.account_id}</p></div><span className="text-xs">{account.active ? "已启用" : "已停用"}</span></div>
          <div className="grid gap-2 sm:grid-cols-2">
            <label className="space-y-1 text-sm">显示名称<Input value={draft.name} onChange={(e) => updateDraft(account, { name: e.target.value })}/></label>
            <label className="space-y-1 text-sm">登录用户名<Input value={draft.username} onChange={(e) => updateDraft(account, { username: e.target.value })}/></label>
            <label className="space-y-1 text-sm">角色模板<select className="min-h-10 rounded-md border bg-background px-3" value={draft.role} onChange={(e) => updateDraft(account, { role: e.target.value as typeof draft.role })}><option value="user">标准用户</option><option value="manager">库存管理员</option><option value="operator">库存操作员</option><option value="viewer">只读用户</option></select></label>
          </div>
          <fieldset className="space-y-2"><legend className="text-sm font-medium">权限</legend><div className="grid gap-2 sm:grid-cols-2">{permissionLabels.map(([permission, label]) => <label key={permission} className="flex items-center gap-2 text-sm"><input type="checkbox" checked={draft.permissions.includes(permission)} onChange={(e) => updateDraft(account, { permissions: e.target.checked ? [...draft.permissions, permission] : draft.permissions.filter((value) => value !== permission) })}/>{label}</label>)}</div></fieldset>
          <div className="flex flex-wrap gap-2"><Button size="sm" disabled={busy !== null} onClick={() => { if (!session) return; void act(account.account_id, () => patchJson(session, `/admin-api/accounts/${encodeURIComponent(account.account_id)}`, { name: draft.name, username: draft.username, role: draft.role, permissions: draft.permissions }), "账户资料和权限已保存。"); }}>保存资料与权限</Button><Button size="sm" variant="outline" disabled={busy !== null} onClick={() => { if (!session) return; void act(account.account_id, () => patchJson(session, `/admin-api/accounts/${encodeURIComponent(account.account_id)}`, { active: !account.active }), account.active ? "账户已停用。" : "账户已启用。"); }}>{account.active ? "停用" : "启用"}</Button><Button size="sm" variant="outline" onClick={() => void loadTokens(account.account_id)}>设备令牌</Button><Button size="sm" variant="outline" onClick={() => { const next = window.prompt("输入新密码，至少 10 个字符"); if (!next) return; if (!session) return; void act(account.account_id, () => postJson(session, `/admin-api/accounts/${encodeURIComponent(account.account_id)}/reset-password`, { password: next }), "密码已重置，旧会话和设备令牌已撤销。"); }}>重置密码</Button><Button size="sm" variant="outline" onClick={() => { if (!session || !window.confirm("轮换旧版 API Token？现有设备应改为用户名密码重新登录。")) return; void act(account.account_id, async () => { const result = await postJson<{ api_token: string }>(session, `/admin-api/accounts/${encodeURIComponent(account.account_id)}/rotate-key`, {}); setRotatedToken(result.api_token); setCopied(false); }, "API Token 已轮换。"); }}>轮换旧 Token</Button><Button size="sm" variant="destructive" onClick={() => { setDeleteTarget(account); setDeleteName(""); }}>删除</Button></div>
          {visibleTokens === account.account_id ? <div className="rounded-lg bg-slate-50 p-3"><p className="mb-2 text-sm font-medium">设备令牌</p>{(tokens[account.account_id] ?? []).map((token) => <div key={token.token_id} className="flex flex-wrap items-center justify-between gap-2 border-b py-2 text-xs"><span>{token.label} · {token.active ? "有效" : "已撤销"} · {token.last_used_at ?? "尚未使用"}</span>{token.active ? <Button size="sm" variant="destructive" onClick={() => { if (!session) return; void act(token.token_id, () => deleteJson(session, `/admin-api/accounts/${encodeURIComponent(account.account_id)}/tokens/${encodeURIComponent(token.token_id)}`), "设备令牌已撤销。").then(() => void loadTokens(account.account_id)); }}>撤销</Button> : null}</div>)}{(tokens[account.account_id] ?? []).length === 0 ? <p className="text-xs text-muted-foreground">没有签发过设备令牌。</p> : null}</div> : null}
          {deleteTarget?.account_id === account.account_id ? <div className="space-y-2 rounded-lg border border-red-200 bg-red-50 p-3 text-sm"><p>删除会永久清除该账户凭据与独立仓库；共享仓库中的库存和照片会保留。</p><Input value={deleteName} onChange={(e) => setDeleteName(e.target.value)} placeholder={`输入 ${account.name} 确认`}/><div className="flex gap-2"><Button size="sm" variant="destructive" disabled={deleteName !== account.name || busy !== null} onClick={() => { if (!session) return; void act(account.account_id, async () => { await deleteJson(session, `/admin-api/accounts/${encodeURIComponent(account.account_id)}`); setDeleteTarget(null); }, "账户已删除。"); }}>永久删除</Button><Button size="sm" variant="outline" onClick={() => setDeleteTarget(null)}>取消</Button></div></div> : null}
          <p className="text-xs text-muted-foreground">已保存权限：{draft.permissions.join("、") || "无"}</p>
        </div>;
      })}</div>
    </CardContent>
  </Card>;
}
