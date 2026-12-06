import { useState, type FormEvent } from "react";
import { Button } from "@/components/ui/button";
import { Input } from "@/components/ui/input";
import { useAdminResource } from "@/hooks/use-admin-resource";
import { formatCount, useI18n } from "@/lib/i18n";

export type BomCandidate = { id: string; sku: string; name: string; model: string; package_name: string; quantity: number; location: string };

export function BomComponentPicker({ candidates, onSelect, onCancel }: {
  candidates: BomCandidate[];
  onSelect: (candidate: BomCandidate) => void;
  onCancel: () => void;
}) {
  const { t, locale } = useI18n();
  const [query, setQuery] = useState("");
  const [submitted, setSubmitted] = useState("");
  const search = useAdminResource<{ items: BomCandidate[] }>(
    submitted ? `/admin-api/bom/candidates?q=${encodeURIComponent(submitted)}` : null,
  );
  const items = submitted ? (search.data?.items ?? []) : candidates;
  function submit(event: FormEvent) {
    event.preventDefault();
    const term = query.trim();
    if (term && submitted === term) void search.reload();
    else setSubmitted(term);
  }

  return <div className="min-w-0 space-y-2 rounded-md border p-2">
    <form className="flex flex-wrap items-end gap-2" onSubmit={submit}>
      <label className="min-w-0 flex-1 space-y-1 text-xs">
        <span>{t("搜索库存元件")}</span>
        <Input value={query} onChange={(event) => setQuery(event.target.value)} maxLength={200}
          placeholder={t("料号、型号、名称或封装")} autoFocus />
      </label>
      <Button type="submit" size="sm" variant="outline" disabled={!query.trim()}>{t("搜索")}</Button>
      <Button type="button" size="sm" variant="ghost" onClick={onCancel}>{t("关闭")}</Button>
    </form>
    {submitted && search.loading ? <p role="status" className="text-xs">{t("正在搜索…")}</p> : null}
    {submitted && search.error ? <p role="alert" className="text-xs text-destructive">{search.error}</p> : null}
    {submitted && search.data && !search.loading && !items.length ? <p role="status" className="text-xs">{t("没有找到库存元件。")}</p> : null}
    {!submitted && candidates.length ? <p className="text-xs text-muted-foreground">{t("有多条精确匹配，请核对后选择。")}</p> : null}
    <ul className="max-h-64 space-y-1 overflow-y-auto">
      {items.map((item) => <li key={item.id}>
        <Button type="button" variant="outline" onClick={() => onSelect(item)}
          className="h-auto min-h-11 w-full flex-col items-start whitespace-normal break-all text-left">
          <span>{item.sku} · {item.name}</span>
          <span className="text-xs font-normal text-muted-foreground">
            {[item.model, item.package_name, t("库存 {count}").replace("{count}", formatCount(item.quantity, locale))].filter(Boolean).join(" · ")}
          </span>
        </Button>
      </li>)}
    </ul>
  </div>;
}
