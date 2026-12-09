import assert from "node:assert/strict";
import test from "node:test";
import sites from "./fixtures/service/sites.json" with { type: "json" };
import { allowSite, siteHost } from "../service/sites.ts";
import { safePhoto } from "../service/screenshot.ts";

test("그룹 차단과 플러그인이 겹치면 그룹을 먼저 보고 소유 항목은 첫 일치를 쓴다", () => {
  const url = "https://x.example.org/home?q=hidden";
  const ownedSites = [{ host: "example.org", connectorId: "first" }, { host: "x.example.org", connectorId: "second" }];
  assert.throws(() => allowSite(url, { blockedSites: ["example.org"], ownedSites }), { code: "blocked_site" });
  assert.throws(() => allowSite(url, { blockedSites: [], ownedSites }), { code: "owned_site", detail: { connectorId: "first" } });
  assert.equal(siteHost("https://user@Example.org.:443/search?q=a|b"), "example.org");
});

test("사진의 비밀 칸이나 잘린 프레임 목록은 사진을 거절한다", () => {
  for (const flags of [{ secret_filled: true }, { frames_truncated: true }, { frames: null }]) {
    assert.equal(safePhoto({ frames: [], secret_filled: false, frames_truncated: false, ...flags }, () => true), false);
  }
});

test("도구와 공유하는 견본에서 사이트 이름과 차단 및 소유 판정이 같다", () => {
  for (const entry of sites) {
    assert.equal(siteHost(entry.url), entry.host);
    if (!entry.error) assert.equal(allowSite(entry.url, entry), entry.host);
    else assert.throws(() => allowSite(entry.url, entry), { code: entry.error, detail: entry.connectorId ? { connectorId: entry.connectorId } : {} });
  }
});
