import { BrowserRouter, Navigate, Route, Routes } from "react-router-dom";

import { AppShell } from "@/components/layout/app-shell";
import { BomWorkspace } from "@/components/layout/bom-workspace";
import { ProtectedRoute } from "@/components/routing/protected-route";
import { BomPresetsPage } from "@/pages/bom-presets-page";
import { BomManagementPage } from "@/pages/bom-management-page";
import { DashboardPage } from "@/pages/dashboard-page";
import { InventoryPage } from "@/pages/inventory-page";
import { InventoryTypesPage } from "@/pages/inventory-types-page";
import { LoginPage } from "@/pages/login-page";
import { SettingsPage } from "@/pages/settings-page";
import { SyncPage } from "@/pages/sync-page";
import { BOM_PATH, BOM_PRESETS_PATH } from "@/lib/bom-navigation";
import { useUiPreferences } from "@/lib/ui-preferences";

function FilamentInventoryRoute() {
  const { filamentInventoryEnabled } = useUiPreferences();
  return filamentInventoryEnabled
    ? <InventoryTypesPage key="filament" initialTab="filament" />
    : <Navigate to="/inventory" replace />;
}

export default function App() {
  return (
    <BrowserRouter>
      <Routes>
        <Route path="/login" element={<LoginPage />} />
        <Route element={<ProtectedRoute />}>
          <Route element={<AppShell />}>
            <Route index element={<Navigate to="/dashboard" replace />} />
            <Route path="/dashboard" element={<DashboardPage />} />
            <Route path="/inventory" element={<InventoryPage />} />
            <Route path="/inventory-types" element={<FilamentInventoryRoute />} />
            <Route path="/parts" element={<InventoryTypesPage key="misc" initialTab="misc" />} />
            <Route element={<BomWorkspace />}>
              <Route path={BOM_PATH} element={<BomManagementPage />} />
              <Route path={BOM_PRESETS_PATH} element={<BomPresetsPage />} />
            </Route>
            <Route path="/sync" element={<SyncPage />} />
            <Route path="/settings" element={<SettingsPage />} />
          </Route>
        </Route>
        <Route path="*" element={<Navigate to="/dashboard" replace />} />
      </Routes>
    </BrowserRouter>
  );
}
