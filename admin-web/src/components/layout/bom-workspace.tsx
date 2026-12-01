import { useState } from "react";
import { Outlet, useOutletContext } from "react-router-dom";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { useAuth } from "@/hooks/use-auth";
import { hasBomPermission } from "@/lib/bom-navigation";
import { useI18n } from "@/lib/i18n";
import { createRequestId } from "@/lib/request-id";

export type BomLine = { id: string; sku: string; name: string; model: string; package_name: string; quantity_per_set: number; reference: string; component_id?: string | null; component_label?: string; excluded?: boolean };
export const newBomLine = (): BomLine => ({ id: createRequestId(), sku: "", name: "", model: "", package_name: "", quantity_per_set: 1, reference: "" });

export function BomWorkspace() {
  const { session, identity } = useAuth();
  const { t } = useI18n();
  if (!session || !identity || !hasBomPermission(identity, "bom.read")) {
    return <Alert><AlertDescription>{t("当前账户没有查看 BOM 的权限。")}</AlertDescription></Alert>;
  }

  // The draft lives only while this workspace is mounted in the same account/session.
  return <BomWorkspaceContent key={JSON.stringify([session.apiBaseUrl, session.csrfToken, identity.server_id, identity.account_id])} />;
}

function BomWorkspaceContent() {
  const draft = useBomDraftState();
  return <Outlet context={draft} />;
}

function useBomDraftState() {
  const [projectName, setProjectName] = useState("新项目");
  const [productionSets, setProductionSets] = useState("1");
  const [lines, setLines] = useState<BomLine[]>(() => [newBomLine()]);
  const [presetName, setPresetName] = useState("");
  return { projectName, setProjectName, productionSets, setProductionSets, lines, setLines, presetName, setPresetName };
}

export function useBomDraft() {
  return useOutletContext<ReturnType<typeof useBomDraftState>>();
}
