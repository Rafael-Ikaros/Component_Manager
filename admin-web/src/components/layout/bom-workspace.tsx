import { useState } from "react";
import { NavLink, Outlet, useOutletContext } from "react-router-dom";
import { Alert, AlertDescription } from "@/components/ui/alert";
import { useAuth } from "@/hooks/use-auth";
import { BOM_PATH, BOM_PRESETS_PATH, hasBomPermission } from "@/lib/bom-navigation";
import { useI18n } from "@/lib/i18n";
import { createRequestId } from "@/lib/request-id";
import { cn } from "@/lib/utils";

export type BomLine = { id: string; sku: string; name: string; model: string; package_name: string; quantity_per_set: number; reference: string; component_id?: string | null; excluded?: boolean };
export const newBomLine = (): BomLine => ({ id: createRequestId(), sku: "", name: "", model: "", package_name: "", quantity_per_set: 1, reference: "" });

const sections = [
  { to: BOM_PATH, label: "配料" },
  { to: BOM_PRESETS_PATH, label: "预设" },
] as const;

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
  const { t } = useI18n();
  const draft = useBomDraftState();
  return <>
    <nav aria-label={t("BOM 分区")} className="mb-4 grid grid-cols-2 gap-1 rounded-xl border bg-card p-1 lg:hidden">
      {sections.map(({ to, label }) => (
        <NavLink key={to} to={to} className={({ isActive }) => cn(
          "flex min-h-11 items-center justify-center rounded-lg px-2 text-sm font-medium focus-visible:outline focus-visible:outline-2 focus-visible:outline-ring",
          isActive ? "bg-primary text-primary-foreground" : "text-muted-foreground hover:bg-muted",
        )}>
          {t(label)}
        </NavLink>
      ))}
    </nav>
    <Outlet context={draft} />
  </>;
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
