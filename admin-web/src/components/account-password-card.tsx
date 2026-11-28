import { useState, type FormEvent } from "react";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from "@/components/ui/card";
import { Input } from "@/components/ui/input";
import { useAuth } from "@/hooks/use-auth";
import { ApiError, postJson } from "@/lib/api";

export function AccountPasswordCard() {
  const { session, identity, logout } = useAuth();
  const [current, setCurrent] = useState("");
  const [next, setNext] = useState("");
  const [confirm, setConfirm] = useState("");
  const [message, setMessage] = useState<string | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [busy, setBusy] = useState(false);
  if (identity?.role === "admin") return <Card><CardHeader><CardTitle>管理员密码</CardTitle><CardDescription>管理员密码在服务端首次配置页中修改，可通过“服务端配置”链接进入。</CardDescription></CardHeader></Card>;
  async function submit(event: FormEvent) {
    event.preventDefault(); setError(null); setMessage(null);
    if (next.length < 10 || next !== confirm) { setError("新密码至少 10 个字符，且两次输入必须一致。"); return; }
    if (!session) return;
    setBusy(true);
    try {
      await postJson(session, "/auth/password", { current_password: current, new_password: next });
      setCurrent(""); setNext(""); setConfirm("");
      setMessage("密码已更新。为了安全，当前浏览器会话和全部设备令牌均已撤销，请使用新密码重新登录。");
      setTimeout(() => logout(), 800);
    } catch (reason) { if (reason instanceof ApiError && reason.status === 401) setError("当前密码不正确。"); else setError(reason instanceof Error ? reason.message : "密码修改失败。"); }
    finally { setBusy(false); }
  }
  return <Card><CardHeader><CardTitle>修改登录密码</CardTitle><CardDescription>修改后会撤销该账户所有设备令牌及其他浏览器会话，需要重新登录并重新签发设备令牌。</CardDescription></CardHeader><CardContent className="space-y-3"><form className="grid gap-2 sm:grid-cols-3" onSubmit={submit}><Input type="password" autoComplete="current-password" value={current} onChange={(e) => setCurrent(e.target.value)} placeholder="当前密码" required/><Input type="password" autoComplete="new-password" minLength={10} value={next} onChange={(e) => setNext(e.target.value)} placeholder="新密码（至少 10 位）" required/><Input type="password" autoComplete="new-password" value={confirm} onChange={(e) => setConfirm(e.target.value)} placeholder="再次输入新密码" required/><Button className="sm:col-span-3" type="submit" disabled={busy}>{busy ? "正在修改…" : "更新密码"}</Button></form>{message ? <Alert><AlertDescription>{message}</AlertDescription></Alert> : null}{error ? <Alert variant="destructive"><AlertDescription>{error}</AlertDescription></Alert> : null}</CardContent></Card>;
}
