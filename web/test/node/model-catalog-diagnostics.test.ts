import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType, type ReactNode } from "react";
import type { GroupModelCatalog } from "@fos/admin/lib/model-settings.ts";
import { answerRequests, loadMounted, mount } from "./mounted-screen.ts";

/** 실제 관리자 화면에서 목록의 제외 이유와 다시 읽기 결과를 본다. 네이티브 select 의 선택 동작은 브라우저 검사가 본다. */
const { ModelAdminPanel } = loadMounted<{
  ModelAdminPanel: ComponentType;
}>("packages/admin/src/components/admin/model-admin-panel.tsx", {
  "@fos/shared/components/ui/native-select.tsx": {
    NativeSelect: ({ children }: { children?: ReactNode }) =>
      createElement("div", null, children),
  },
});

const TIERS = [
  {
    tier: "MEDIUM",
    label: "Medium",
    provider: "synthetic",
    model: "retired-model",
    reasoningEffort: "medium",
  },
  {
    tier: "HIGH",
    label: "High",
    provider: null,
    model: null,
    reasoningEffort: null,
  },
];

const CATALOG: GroupModelCatalog = {
  providers: [
    {
      provider: "synthetic",
      name: "Synthetic",
      models: ["listed-model"],
      reasoning: {},
      unpricedModels: [],
    },
  ],
  reasoningEfforts: ["medium", "high"],
  diagnostics: {
    profileCount: 3,
    cacheReadProfiles: 1,
    refreshReplyProfiles: 1,
    staleProfiles: 1,
    excludedModels: [
      {
        provider: "synthetic",
        model: "retired-model",
        reason: "HIDDEN",
        offeringProfiles: 3,
      },
      {
        provider: "synthetic",
        model: "new-model",
        reason: "NOT_IN_ALL_PROFILES",
        offeringProfiles: 1,
      },
      {
        provider: "personal",
        model: "only-personal",
        reason: "PERSONAL_CATEGORY",
        offeringProfiles: 3,
      },
    ],
    unauthenticatedProviders: [{ provider: "personal", profileCount: 1 }],
  },
};

async function open(t: TestContext, initial: GroupModelCatalog | null) {
  let catalog = initial;
  let status: "REFRESHED" | "FAILED" = "REFRESHED";
  const asked = answerRequests(t, ({ path, method }) => {
    if (path === "/api/admin/model-catalog/refresh" && method === "POST") {
      return { status, refreshedAt: null };
    }
    // 저장이나 실제 제공자 호출은 절대 허용하지 않는다.
    assert.equal(method, "GET");
    switch (path) {
      case "/api/admin/model-catalog":
        return { catalog };
      case "/api/admin/model-tiers":
        return { tiers: TIERS, groupDefaultTier: null, personal: [] };
      case "/api/admin/model-hidden":
        return { entries: [] };
      case "/api/admin/model-hidden/candidates":
        return { catalog: { ...CATALOG, diagnostics: undefined } };
      default:
        throw new Error(`예상하지 못한 주소: ${path}`);
    }
  });
  const screen = await mount(t, createElement(ModelAdminPanel));
  return {
    screen,
    asked,
    next(value: GroupModelCatalog | null, result: "REFRESHED" | "FAILED") {
      catalog = value;
      status = result;
    },
  };
}

test("관리자에게 제외 이유와 일반 조회, 새로 읽기 응답, 실패 뒤 이전 목록, 인증 안 됨 집계를 나눠 보여 준다", async (t) => {
  const { screen, asked } = await open(t, CATALOG);
  const diagnostics = screen.one("model-catalog-diagnostics");
  for (const text of [
    "일반 조회 응답(캐시 포함) 1개",
    "새로 읽기 응답 1개",
    "조회 실패 후 이전 목록 1개",
    "일부 profile 목록에만 있음 (1/3)",
    "관리자가 숨긴 모델",
    "개인 구독 범주에서 고르는 모델",
    "personal · 1/3개",
    "실제 목록과 대체 목록은 Hermes 응답에서 구별할 수 없어요",
    "계정의 모델별 권한은 확인하지 못했어요",
  ])
    assert.ok(diagnostics.text.includes(text), text);
  const medium = screen
    .tags("fieldset")
    .find((field) => field.text.startsWith("Medium"))!;
  assert.match(medium.text, /제외 이유: 관리자가 숨긴 모델/);
  assert.match(medium.text, /retired-model \(목록에 없음\)/);
  const high = screen
    .tags("fieldset")
    .find((field) => field.text.startsWith("High"))!;
  assert.ok(high.text.includes("listed-model"));
  assert.ok(!high.text.includes("new-model"));
  assert.ok(asked.every(({ method }) => method === "GET"));
});

test("새로 읽은 진단이 바뀌고 실패하면 이전 진단과 저장된 단계 선택을 남긴다", async (t) => {
  const { screen, asked, next } = await open(t, CATALOG);
  const fresh = {
    ...CATALOG,
    diagnostics: {
      ...CATALOG.diagnostics!,
      cacheReadProfiles: 0,
      refreshReplyProfiles: 3,
      staleProfiles: 0,
    },
  };
  next(fresh, "REFRESHED");
  await screen.one("model-catalog-refresh").click();
  assert.match(
    screen.one("model-catalog-diagnostics").text,
    /새로 읽기 응답 3개/,
  );
  assert.match(
    screen.one("model-catalog-refresh-notice").text,
    /모델 목록을 다시 읽었어요/,
  );

  next(null, "FAILED");
  const before = asked.filter(
    ({ path }) => path === "/api/admin/model-catalog",
  ).length;
  await screen.one("model-catalog-refresh").click();
  assert.match(
    screen.one("model-catalog-refresh-notice").text,
    /화면의 목록과 진단을 갱신하지 않았어요/,
  );
  assert.match(
    screen.one("model-catalog-diagnostics").text,
    /새로 읽기 응답 3개/,
  );
  assert.match(screen.text, /retired-model \(목록에 없음\)/);
  assert.equal(
    asked.filter(({ path }) => path === "/api/admin/model-catalog").length,
    before,
  );
  assert.deepEqual(
    asked.filter(({ method }) => method !== "GET").map(({ path }) => path),
    ["/api/admin/model-catalog/refresh", "/api/admin/model-catalog/refresh"],
  );
});

test("진단이 없으면 원인을 추측하지 않고 저장값만 지키며 진단을 그리지 않는다", async (t) => {
  const { screen } = await open(t, { ...CATALOG, diagnostics: undefined });
  assert.equal(screen.all("model-catalog-diagnostics").length, 0);
  assert.match(screen.text, /retired-model \(목록에 없음\)/);
  assert.match(
    screen.text,
    /실제 목록과 대체 목록을 구별할 수 없고, 계정의 모델별 권한도 확인하지 못했어요/,
  );
  assert.doesNotMatch(screen.text, /제외 이유: 관리자가 숨긴 모델/);
});

test("처음부터 목록을 읽지 못한 상태에서 다시 읽기에 실패해도 이전 목록이 있었다고 알리지 않는다", async (t) => {
  const { screen, asked, next } = await open(t, null);
  assert.equal(screen.all("model-catalog-diagnostics").length, 0);
  assert.match(screen.text, /모델 목록을 불러오지 못했어요/);
  next(null, "FAILED");
  const before = asked.filter(
    ({ path }) => path === "/api/admin/model-catalog",
  ).length;
  await screen.one("model-catalog-refresh").click();
  const notice = screen.one("model-catalog-refresh-notice").text;
  assert.match(notice, /화면의 목록과 진단을 갱신하지 않았어요/);
  assert.doesNotMatch(notice, /이전 목록과 진단을 그대로 보여요/);
  assert.equal(screen.all("model-catalog-diagnostics").length, 0);
  assert.match(screen.text, /retired-model \(목록에 없음\)/);
  assert.equal(
    asked.filter(({ path }) => path === "/api/admin/model-catalog").length,
    before,
  );
});
