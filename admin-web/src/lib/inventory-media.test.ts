import assert from "node:assert/strict";
import test from "node:test";
import { filamentBackground, filamentColors, localPhotoKey, remoteImageUrl } from "./inventory-media.ts";

test("gradient swatches and gauges retain ordered stops", () => {
  const stops = '["#FF0000","#00FF00","#0000FF"]';
  assert.deepEqual(filamentColors(stops, "#FFFFFF"), ["#FF0000", "#00FF00", "#0000FF"]);
  assert.equal(filamentBackground(stops, "#FFFFFF"), "linear-gradient(to right, #FF0000, #00FF00, #0000FF)");
  assert.equal(filamentBackground(stops, "#FFFFFF", "to top"), "linear-gradient(to top, #FF0000, #00FF00, #0000FF)");
});

test("invalid gradients fall back without injecting CSS", () => {
  for (const value of ["bad", "{}", '["url(example)","#000000"]', '["#000000"]']) {
    assert.equal(filamentBackground(value, "#123456"), "#123456");
  }
  assert.equal(filamentBackground(null, null), "#ffffff");
});

test("local parts photos use authenticated media while remote images allow only HTTP", () => {
  const key = "a".repeat(64) + ".png";
  assert.equal(localPhotoKey("本地图片：" + key), key);
  assert.equal(remoteImageUrl("本地图片：" + key), undefined);
  assert.equal(localPhotoKey("本地图片：" + key + "invalid"), null);
  assert.equal(remoteImageUrl("javascript:alert(1)"), undefined);
  assert.equal(remoteImageUrl("https://example.com/photo.jpg"), "https://example.com/photo.jpg");
});
