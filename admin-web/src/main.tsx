import React from "react";
import ReactDOM from "react-dom/client";

import App from "@/App";
import { AuthProvider } from "@/hooks/use-auth";
import { I18nProvider } from "@/lib/i18n";
import { UiPreferencesProvider } from "@/lib/ui-preferences";
import "@/index.css";

ReactDOM.createRoot(document.getElementById("root")!).render(
  <React.StrictMode>
    <I18nProvider><UiPreferencesProvider><AuthProvider><App /></AuthProvider></UiPreferencesProvider></I18nProvider>
  </React.StrictMode>,
);
