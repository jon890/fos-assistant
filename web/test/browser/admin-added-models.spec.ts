import { expect, test } from "./fixtures.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

/**
 * 관리자 "모델" 화면에서 개인 구독 모델을 이름으로 추가하고 지우는 칸과 목록 상태 안내를 본다.
 *
 * 저장하면 다른 검사가 보는 그룹 설정이 바뀌므로 읽기와 저장 응답을 대역으로 둔다. 대역은 이름 형식과 쓰는 이름의 삭제를
 * Control Plane 처럼 거절한다. 실제 규칙은 Control Plane 테스트가 본다.
 */

const CATEGORY = "claude-subscription";
const EFFORTS = ["low", "medium", "high", "xhigh", "max"];
const TIER_NAMES = {
  INSTANT: "Instant",
  MEDIUM: "Medium",
  HIGH: "High",
  EXTRA_HIGH: "Extra High",
  PRO: "Pro",
};

type StoredTier = {
  tier: string;
  model: string | null;
  reasoningEffort: string | null;
};
type Listed = { id: string; label: string; efforts: string[] };
type Body = {
  sharedName?: string;
  personal: Record<
    string,
    { enabled: boolean; tiers: StoredTier[]; addedModels?: string[] }
  >;
};
type Server = {
  listed: Listed[];
  modelsRead: boolean;
  added: string[];
  tiers: StoredTier[];
  saves: Body[];
};

const SONNET = {
  id: "claude-sonnet-5-6",
  label: "Sonnet 5.6",
  efforts: ["low", "medium"],
};
const PLAIN = { id: "claude-haiku-4-5", label: "Haiku 4.5", efforts: [] };

function labelOf(id: string): string {
  const [, name, ...version] = id.split("-");
  return `${name[0].toUpperCase()}${name.slice(1)} ${version.join(".")}`;
}

function emptyTiers(): StoredTier[] {
  return Object.keys(TIER_NAMES).map((tier) => ({
    tier,
    model: null,
    reasoningEffort: null,
  }));
}

function tiersWith(first: Partial<StoredTier>): StoredTier[] {
  return emptyTiers().map((item, index) =>
    index === 0 ? { ...item, ...first } : item,
  );
}

function viewOf(server: Server) {
  const tier = (item: StoredTier) => ({
    ...item,
    label: TIER_NAMES[item.tier as keyof typeof TIER_NAMES],
    provider: null,
    modelLabel: item.model === null ? null : labelOf(item.model),
  });
  return {
    tiers: emptyTiers().map(tier),
    groupDefaultTier: null,
    sharedName: null,
    nameSource: null,
    providersRead: true,
    personal: [
      {
        id: CATEGORY,
        categoryName: "Claude",
        declared: true,
        installable: true,
        enabled: true,
        tiers: server.tiers.map(tier),
        models: [
          ...server.listed.map((row) => ({ ...row, source: "LISTED" })),
          ...server.added
            .filter((id) => !server.listed.some((row) => row.id === id))
            .map((id) => ({
              id,
              label: labelOf(id),
              efforts: EFFORTS,
              source: "ADDED",
            })),
        ],
        tokenReaders: [],
        modelsRead: server.modelsRead,
        runtimeVersion: server.modelsRead ? "2.1.355" : null,
        addedModels: server.added,
      },
    ],
  };
}

async function serve(page: Page, initial: Partial<Server>): Promise<Server> {
  const server: Server = {
    listed: [SONNET, PLAIN],
    modelsRead: true,
    added: [],
    tiers: tiersWith({ model: SONNET.id, reasoningEffort: "low" }),
    saves: [],
    ...initial,
  };
  await page.route(
    (url) => url.pathname === "/api/admin/model-tiers",
    (route) => route.fulfill({ json: viewOf(server) }),
  );
  await page.route(
    (url) => url.pathname === "/api/admin/model-catalog",
    (route) =>
      route.fulfill({
        json: { catalog: { providers: [], reasoningEfforts: EFFORTS } },
      }),
  );
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers/group",
    (route) => {
      const body = route.request().postDataJSON() as Body;
      server.saves.push(body);
      const next = body.personal[CATEGORY];
      const names = next.addedModels ?? server.added;
      const wrongName = names.some((id) => !/^claude-[a-z0-9-]+$/.test(id));
      const removesUsed = next.tiers.some(
        ({ model }) =>
          model !== null &&
          server.added.includes(model) &&
          !names.includes(model),
      );
      if (wrongName || removesUsed)
        return route.fulfill({
          status: 400,
          json: { code: "VALIDATION_FAILED", message: "rejected" },
        });
      server.added = names;
      server.tiers = next.tiers.map(({ tier, model, reasoningEffort }) => ({
        tier,
        model,
        reasoningEffort,
      }));
      return route.fulfill({ status: 204 });
    },
  );
  return server;
}

function claude(page: Page) {
  return page.getByRole("group", { name: "Claude", exact: true });
}

function saveAll(page: Page) {
  return page
    .getByRole("region", { name: "그룹 모델 설정" })
    .getByRole("button", { name: "저장" });
}

test("모델 이름을 추가하면 바로 저장돼 후보에 직접 추가로 보이고, 고치던 단계는 남으며 새로고침해도 남는다 @both", async ({
  page,
}) => {
  const server = await serve(page, {});
  await page.goto("/admin/models");
  const group = claude(page);
  await expect(group.getByText("2.1.355")).toBeVisible();
  await group.getByLabel("Instant 강도").selectOption("medium");

  await group.getByLabel("추가할 모델 이름").fill("claude-opus-5-5");
  await group.getByRole("button", { name: "추가", exact: true }).click();

  const remove = group.getByRole("button", { name: "claude-opus-5-5 지우기" });
  await expect(remove).toBeEnabled();
  await expect(group.getByLabel("추가할 모델 이름")).toHaveValue("");
  expect(server.saves).toHaveLength(1);
  expect(server.saves[0].personal[CATEGORY]).toMatchObject({
    addedModels: ["claude-opus-5-5"],
    tiers: [{ tier: "INSTANT", reasoningEffort: "low" }, {}, {}, {}, {}],
  });
  await expect(group.getByLabel("Instant 강도")).toHaveValue("medium");

  const medium = group.getByLabel("Medium 모델");
  await medium.selectOption("claude-opus-5-5");
  await expect(medium.locator("option:checked")).toHaveText(
    "Opus 5.5 (claude-opus-5-5) · 직접 추가",
  );
  await expect(
    group.getByLabel("Medium 강도").locator("option:checked"),
  ).toHaveText("강도 없음");
  await expect(remove).toBeDisabled();
  await expect(
    group.getByText("단계에서 쓰고 있어 지울 수 없어요."),
  ).toBeVisible();

  await saveAll(page).click();
  await expect(page.getByText("저장했어요")).toBeVisible();
  // 이름은 따로 저장하므로 단계를 저장할 때 보내지 않는다. 보내면 그 사이 다른 관리자가 추가한 이름을 지운다.
  expect(server.saves[1].personal[CATEGORY].addedModels).toBeUndefined();

  await page.reload();
  await expect(claude(page).getByLabel("Medium 모델")).toHaveValue(
    "claude-opus-5-5",
  );
  const overflow = await page.evaluate(
    () =>
      document.documentElement.scrollWidth -
      document.documentElement.clientWidth,
  );
  expect(overflow).toBeLessThanOrEqual(0);
});

test("형식이 틀린 이름은 Enter 로 넣어도 추가되지 않고 까닭이 보이며 넣은 글이 남는다", async ({
  page,
}) => {
  const server = await serve(page, {});
  await page.goto("/admin/models");
  const name = claude(page).getByLabel("추가할 모델 이름");
  await name.fill("gpt-5");
  await name.press("Enter");

  await expect(
    claude(page)
      .getByRole("alert")
      .filter({ hasText: "이름 형식이 맞지 않아" }),
  ).toBeVisible();
  await expect(name).toHaveValue("gpt-5");
  expect(server.added).toEqual([]);
  expect(server.saves).toHaveLength(1);

  await name.fill(SONNET.id);
  await name.press("Enter");
  await expect(
    claude(page).getByText("이미 고를 수 있는 모델이에요."),
  ).toBeVisible();
  expect(server.saves).toHaveLength(1);
});

test("쓰지 않는 추가 이름은 지우면 후보에서도 사라지고, 저장된 단계가 쓰는 이름은 까닭을 보이고 남긴다", async ({
  page,
}) => {
  const server = await serve(page, {
    added: ["claude-opus-5-5", "claude-opus-4-1"],
    tiers: tiersWith({ model: "claude-opus-5-5", reasoningEffort: null }),
  });
  await page.goto("/admin/models");
  const group = claude(page);
  await group.getByRole("button", { name: "claude-opus-4-1 지우기" }).click();
  await expect.poll(() => server.added).toEqual(["claude-opus-5-5"]);
  await expect(
    group.getByLabel("Instant 모델").locator('option[value="claude-opus-4-1"]'),
  ).toHaveCount(0);

  // 화면에서만 단계를 비우고 저장하지 않았으면 서버에는 아직 쓰는 이름이다.
  await group.getByLabel("Instant 모델").selectOption(SONNET.id);
  await group.getByRole("button", { name: "claude-opus-5-5 지우기" }).click();
  await expect(
    group.getByText("저장된 단계에서 쓰고 있어 지우지 못했어요.", {
      exact: false,
    }),
  ).toBeVisible();
  expect(server.added).toEqual(["claude-opus-5-5"]);
});

test("강도를 받지 않는 모델을 고르면 강도 칸 대신 강도 없음이 보이고 그대로 저장된다", async ({
  page,
}) => {
  const server = await serve(page, {});
  await page.goto("/admin/models");
  const group = claude(page);
  await group.getByLabel("Instant 모델").selectOption(PLAIN.id);
  await expect(group.getByText("Instant 강도 없음")).toBeVisible();
  await expect(group.getByLabel("Instant 강도")).toHaveCount(0);

  await saveAll(page).click();
  await expect
    .poll(() => server.tiers[0])
    .toEqual({ tier: "INSTANT", model: PLAIN.id, reasoningEffort: null });
});

test("목록을 읽지 못하면 까닭을 알리고, 목록에서 사라진 저장값은 표시를 붙여 다른 단계를 바꿔도 남긴다", async ({
  page,
}) => {
  const server = await serve(page, {
    listed: [],
    modelsRead: false,
    added: ["claude-opus-5-5"],
  });
  await page.goto("/admin/models");
  const group = claude(page);
  await expect(
    group.getByText("모델 목록을 읽지 못했어요.", { exact: false }),
  ).toContainText("저장된 모델과 직접 추가한 모델만 보여요.");
  await expect(
    group.getByLabel("Instant 모델").locator("option:checked"),
  ).toHaveText("Sonnet 5.6 (claude-sonnet-5-6) · 목록에 없음");

  await group.getByLabel("Medium 모델").selectOption("claude-opus-5-5");
  await group.getByLabel("Medium 강도").selectOption("high");
  await saveAll(page).click();
  await expect
    .poll(() => server.tiers.slice(0, 2))
    .toEqual([
      { tier: "INSTANT", model: SONNET.id, reasoningEffort: "low" },
      { tier: "MEDIUM", model: "claude-opus-5-5", reasoningEffort: "high" },
    ]);
});
