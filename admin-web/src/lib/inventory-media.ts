const hexColor = /^#[0-9a-fA-F]{6}$/;

export function filamentColors(stopsJson: string | null | undefined, primary: string | null): string[] {
  try {
    const stops: unknown = JSON.parse(stopsJson ?? "null");
    if (Array.isArray(stops) && stops.length >= 2 && stops.length <= 16 &&
        stops.every((color) => typeof color === "string" && hexColor.test(color))) return stops;
  } catch { /* Legacy or malformed gradients fall back to the primary color. */ }
  return [primary && hexColor.test(primary) ? primary : "#ffffff"];
}

export function filamentBackground(stopsJson: string | null | undefined, primary: string | null, direction = "to right"): string {
  const colors = filamentColors(stopsJson, primary);
  return colors.length > 1 ? `linear-gradient(${direction}, ${colors.join(", ")})` : colors[0];
}

export function localPhotoKey(value: string | null): string | null {
  return /本地图片：[ \t]*([0-9a-f]{64}\.(?:png|jpg))(?=$|[\s；;])/.exec(value ?? "")?.[1] ?? null;
}

export function remoteImageUrl(value: string | null): string | undefined {
  return /^https?:\/\//i.test(value ?? "") ? value! : undefined;
}
