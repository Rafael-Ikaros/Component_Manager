import { useEffect, useRef, useState } from "react";
import { Outlet, useOutletContext } from "react-router-dom";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { useAuth } from "@/hooks/use-auth";
import { fetchIdentity } from "@/lib/api";
import { hasBomPermission } from "@/lib/bom-navigation";
import { useI18n } from "@/lib/i18n";
import type { BomLine } from "@/lib/bom-preset-draft";
import { loadPendingRequest, pendingStorageKey } from "@/lib/pending-request";
import { createRequestId } from "@/lib/request-id";
import type { AdminSession } from "@/lib/types";

export type BomIssueReceipt = {
  project_name: string;
  replayed: boolean;
  issued: Array<{ sku: string; name: string; quantity: number; remaining: number }>;
  movement_count?: number;
};

export const newBomLine = (): BomLine => ({ id: createRequestId(), sku: "", name: "", model: "", package_name: "", quantity_per_set: 1, reference: "" });

export function BomWorkspace() {
  const { session, identity } = useAuth();
  const { t } = useI18n();
  if (!session || !identity || !hasBomPermission(identity, "bom.read")) {
    return <Alert><AlertDescription>{t("当前账户没有查看 BOM 的权限。")}</AlertDescription></Alert>;
  }

  return <BomWorkspaceContent
    key={JSON.stringify([session.apiBaseUrl, session.csrfToken, identity.server_id, identity.account_id])}
    session={session} serverId={identity.server_id} accountId={identity.account_id}
  />;
}

function BomWorkspaceContent({ session, serverId, accountId }: { session: AdminSession; serverId: string; accountId: string }) {
  const { t } = useI18n();
  const [scope, setScope] = useState<string | null>(null);
  const [error, setError] = useState<{ message: string } | "scope_mismatch" | null>(null);
  useEffect(() => {
    let active = true;
    void fetchIdentity(session).then((identity) => {
      if (!active) return;
      if (identity.server_id !== serverId || identity.account_id !== accountId || !identity.inventory_scope) {
        setError("scope_mismatch");
        return;
      }
      setScope(identity.inventory_scope);
    }).catch((reason) => {
      if (active) setError({ message: reason instanceof Error ? reason.message : String(reason) });
    });
    return () => { active = false; };
  }, [session, serverId, accountId]);
  if (!scope) {
    return <Alert><AlertDescription>{error === "scope_mismatch"
      ? t("无法确认当前库存范围，请重新加载页面。")
      : error?.message ?? t("正在确认当前库存范围…")}</AlertDescription></Alert>;
  }
  const issueStorageKey = pendingStorageKey(session.apiBaseUrl, "bom-issue", JSON.stringify([serverId, accountId, scope]));
  return <ScopedBomWorkspace key={issueStorageKey} issueStorageKey={issueStorageKey} scope={scope} />;
}

function ScopedBomWorkspace({ issueStorageKey, scope }: { issueStorageKey: string; scope: string }) {
  const draft = useBomDraftState(issueStorageKey);
  return <Outlet context={{ ...draft, scope }} />;
}

function useBomDraftState(issueStorageKey: string) {
  const { t } = useI18n();
  const [projectName, setProjectName] = useState<string | null>(null);
  const [productionSets, setProductionSets] = useState("1");
  const [lines, setLines] = useState<BomLine[]>(() => [newBomLine()]);
  const [presetName, setPresetName] = useState("");
  const [pendingIssue, setPendingIssue] = useState(() => loadPendingRequest(issueStorageKey));
  const [issueReceipt, setIssueReceipt] = useState<BomIssueReceipt | null>(null);
  const issueInFlight = useRef(false);
  return {
    issueStorageKey, pendingIssue, setPendingIssue, issueReceipt, setIssueReceipt, issueInFlight,
    projectName: projectName ?? t("新项目"), setProjectName, productionSets, setProductionSets, lines, setLines, presetName, setPresetName,
  };
}

export function useBomDraft() {
  return useOutletContext<ReturnType<typeof useBomDraftState> & { scope: string }>();
}
