import { createContext, useContext, useEffect, useMemo, useState, type PropsWithChildren } from "react";

import {
  FILAMENT_INVENTORY_KEY,
  loadFilamentInventoryPreferenceFrom,
  saveFilamentInventoryPreferenceFrom,
} from "./filament-preference.ts";

type UiPreferencesContextValue = {
  filamentInventoryEnabled: boolean;
  setFilamentInventoryEnabled: (enabled: boolean) => void;
};

const UiPreferencesContext = createContext<UiPreferencesContextValue>({
  filamentInventoryEnabled: false,
  setFilamentInventoryEnabled: () => {},
});

export function UiPreferencesProvider({ children }: PropsWithChildren) {
  const [filamentInventoryEnabled, setEnabledState] = useState<boolean>(() =>
    loadFilamentInventoryPreferenceFrom(() => window.localStorage),
  );

  useEffect(() => {
    const onStorage = (event: StorageEvent) => {
      if (event.key === FILAMENT_INVENTORY_KEY) {
        setEnabledState(event.newValue === "true");
      }
    };
    window.addEventListener("storage", onStorage);
    return () => window.removeEventListener("storage", onStorage);
  }, []);

  const value = useMemo<UiPreferencesContextValue>(
    () => ({
      filamentInventoryEnabled,
      setFilamentInventoryEnabled: (enabled: boolean) => {
        saveFilamentInventoryPreferenceFrom(enabled, () => window.localStorage);
        setEnabledState(enabled);
      },
    }),
    [filamentInventoryEnabled],
  );

  return <UiPreferencesContext.Provider value={value}>{children}</UiPreferencesContext.Provider>;
}

export function useUiPreferences() {
  return useContext(UiPreferencesContext);
}
