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
  personal: Record<string, { enabled: boolean; tiers: StoredTier[] }>;
};
type NameChange = { change: "ADD" | "REMOVE"; model: string };
type Server = {
  listed: Listed[];
  modelsRead: boolean;
  added: string[];
  tiers: StoredTier[];
  saves: Body[];
  nameChanges: NameChange[];
  /** 저장 응답을 붙잡아 두 저장이 겹친 순간을 만든다 */
  hold: Promise<void> | null;
  /** 저장한 뒤의 읽기만 실패시킨다 */
  readFails: boolean;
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

/** 서버가 까닭을 알리며 추가를 거절하는 이름이다 */
const UNUSABLE: Partial<Record<string, string>> = {
  "claude-text-1": "MODEL_NO_IMAGE_INPUT",
  "claude-image-1": "MODEL_NO_TEXT_OUTPUT",
};

function gate() {
  let open = () => {};
  const held = new Promise<void>((resolve) => {
    open = resolve;
  });
  return { held, open };
}

async function serve(page: Page, initial: Partial<Server>): Promise<Server> {
  const server: Server = {
    listed: [SONNET, PLAIN],
    modelsRead: true,
    added: [],
    tiers: tiersWith({ model: SONNET.id, reasoningEffort: "low" }),
    saves: [],
    nameChanges: [],
    hold: null,
    readFails: false,
    ...initial,
  };
  await page.route(
    (url) => url.pathname === "/api/admin/model-tiers",
    (route) =>
      server.readFails
        ? route.fulfill({ status: 502, json: { code: "HERMES_UNAVAILABLE" } })
        : route.fulfill({
            json: viewOf(server),
          }),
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
    async (route) => {
      const body = route.request().postDataJSON() as Body;
      server.saves.push(body);
      if (server.hold !== null) await server.hold;
      const next = body.personal[CATEGORY];
      server.tiers = next.tiers.map(({ tier, model, reasoningEffort }) => ({
        tier,
        model,
        reasoningEffort,
      }));
      return route.fulfill({ status: 204 });
    },
  );
  await page.route(
    (url) =>
      url.pathname ===
      `/api/admin/model-tiers/personal/${CATEGORY}/added-models`,
    async (route) => {
      expect(route.request().method()).toBe("PATCH");
      const body = route.request().postDataJSON() as NameChange;
      server.nameChanges.push(body);
      if (server.hold !== null) await server.hold;
      const { change, model } = body;
      const unusable = change === "ADD" ? UNUSABLE[model] : undefined;
      if (unusable !== undefined)
        return route.fulfill({
          status: 400,
          json: { code: unusable, message: "rejected" },
        });
      const rejected =
        change === "ADD"
          ? !/^claude-[a-z0-9-]+$/.test(model)
          : server.tiers.some((item) => item.model === model);
      if (rejected)
        return route.fulfill({
          status: 400,
          json: { code: "VALIDATION_FAILED", message: "rejected" },
        });
      const others = server.added.filter((id) => id !== model);
      server.added = change === "ADD" ? [...others, model] : others;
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
    .getByRole("region", { name: "전체 모델 설정" })
    .getByRole("button", { name: "저장" });
}

test("추가한 모델과 단계의 저장은 서로 덮지 않고 강도 규칙을 지킨다", async ({
  page,
}) => {
  await test.step("이름 추가와 단계 저장은 서로 끝날 때까지 막아, 저장한 단계가 옛 값으로 돌아가지 않는다", async () => {
    const server = await serve(page, { added: ["claude-opus-4-1"] });
    await page.goto("/admin/models");
    const group = claude(page);
    const name = group.getByLabel("추가할 모델 이름");
    const add = group.getByRole("button", { name: "추가", exact: true });
    const remove = group.getByRole("button", {
      name: "claude-opus-4-1 지우기",
    });
    await group.getByLabel("Instant 강도").selectOption("medium");

    const adding = gate();
    server.hold = adding.held;
    await name.fill("claude-opus-5-5");
    await add.click();
    await expect.poll(() => server.nameChanges.length).toBe(1);
    await expect(saveAll(page)).toBeDisabled();
    // 단추를 거치지 않는 Enter 저장도 나가지 않는다.
    await page.getByLabel("공용 범주 이름").press("Enter");
    adding.open();
    await expect(saveAll(page)).toBeEnabled();
    expect(server.saves).toHaveLength(0);

    const saving = gate();
    server.hold = saving.held;
    await name.fill("claude-opus-4-5");
    await saveAll(page).click();
    await expect.poll(() => server.saves.length).toBe(1);
    await expect(add).toBeDisabled();
    await expect(remove).toBeDisabled();
    await name.press("Enter");
    saving.open();
    await expect(page.getByText("저장했어요")).toBeVisible();
    expect(server.nameChanges).toHaveLength(1);

    await add.click();
    await expect.poll(() => server.added).toContain("claude-opus-4-5");
    expect(server.tiers[0]).toEqual({
      tier: "INSTANT",
      model: SONNET.id,
      reasoningEffort: "medium",
    });
  });

  await test.step("저장은 됐는데 다시 읽지 못하면 저장하지 못했다고 하지 않고 새로고침을 안내한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const server = await serve(page, {});
    await page.goto("/admin/models");
    const group = claude(page);
    const adding = gate();
    server.hold = adding.held;
    await group.getByLabel("추가할 모델 이름").fill("claude-opus-5-5");
    await group.getByRole("button", { name: "추가", exact: true }).click();
    await expect.poll(() => server.nameChanges.length).toBe(1);
    server.readFails = true;
    adding.open();

    await expect(group.getByRole("alert")).toHaveText(
      "저장했지만 바뀐 목록을 다시 읽지 못했어요. 화면을 새로고침해 주세요.",
    );
    expect(server.added).toEqual(["claude-opus-5-5"]);
  });

  await test.step("강도 없이 저장한 추가 모델이 나중에 목록에 올라와도 저장이 막히지 않고, 새로 고를 때는 강도를 비울 수 없다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const listed = {
      id: "claude-opus-5-5",
      label: "Opus 5.5",
      efforts: ["low", "high"],
    };
    const server = await serve(page, {
      listed: [SONNET, listed],
      added: [listed.id],
      tiers: tiersWith({ model: listed.id, reasoningEffort: null }),
    });
    await page.goto("/admin/models");
    const group = claude(page);
    const effort = group.getByLabel("Instant 강도");
    await expect(effort.locator("option:checked")).toHaveText("강도 없음");
    await saveAll(page).click();
    await expect(page.getByText("저장했어요")).toBeVisible();
    expect(server.tiers[0]).toEqual({
      tier: "INSTANT",
      model: listed.id,
      reasoningEffort: null,
    });

    await effort.selectOption("high");
    await expect(effort.locator("option")).toHaveText(["low", "high"]);
    await group.getByLabel("Medium 모델").selectOption(listed.id);
    await expect(group.getByLabel("Medium 강도")).toHaveValue("low");
  });

  await test.step("이름을 저장하는 동안 넣은 다음 이름은 저장이 끝나도 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const saving = gate();
    const server = await serve(page, { hold: saving.held });
    await page.goto("/admin/models");
    const group = claude(page);
    const name = group.getByLabel("추가할 모델 이름");
    await name.fill("claude-opus-5-5");
    await name.press("Enter");
    await expect.poll(() => server.nameChanges.length).toBe(1);
    await name.fill("claude-haiku-5-5");
    saving.open();

    await expect(group.getByRole("status")).toHaveText(
      "claude-opus-5-5 모델을 추가했어요.",
    );
    await expect(name).toHaveValue("claude-haiku-5-5");
  });

  await test.step("강도를 받지 않는 모델을 고르면 강도 칸 대신 강도 없음이 보이고 그대로 저장된다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
});

test("모델 이름을 추가하고 지우며 형식이 틀리거나 목록을 읽지 못하면 까닭을 알린다 @both", async ({
  page,
}, testInfo) => {
  await test.step("모델 이름을 추가하면 바로 저장돼 후보에 직접 추가로 보이고, 고치던 단계는 남으며 새로고침해도 남는다", async () => {
    const server = await serve(page, {});
    await page.goto("/admin/models");
    const group = claude(page);
    await expect(group.getByText("2.1.355")).toBeVisible();
    await group.getByLabel("Instant 강도").selectOption("medium");

    await group.getByLabel("추가할 모델 이름").fill("claude-opus-5-5");
    await group.getByRole("button", { name: "추가", exact: true }).click();

    const remove = group.getByRole("button", {
      name: "claude-opus-5-5 지우기",
    });
    await expect(remove).toBeEnabled();
    await expect(group.getByLabel("추가할 모델 이름")).toHaveValue("");
    await expect(group.getByRole("status")).toHaveText(
      "claude-opus-5-5 모델을 추가했어요.",
    );
    // 이름 하나만 보낸다. 단계표를 함께 보내면 그사이 다른 관리자가 저장한 단계를 옛 값으로 덮는다.
    expect(server.nameChanges).toEqual([
      { change: "ADD", model: "claude-opus-5-5" },
    ]);
    expect(server.saves).toHaveLength(0);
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
    // 이름은 따로 저장하므로 단계를 저장할 때 보내지 않는다.
    expect(server.saves[0].personal[CATEGORY]).not.toHaveProperty(
      "addedModels",
    );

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

  await test.step("형식이 틀린 이름은 Enter 로 넣어도 추가되지 않고 까닭이 보이며 넣은 글이 남는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
    await expect(name).toHaveAttribute("aria-invalid", "true");
    expect(server.added).toEqual([]);
    expect(server.nameChanges).toHaveLength(1);

    await name.fill(SONNET.id);
    await name.press("Enter");
    await expect(
      claude(page).getByText("이미 고를 수 있는 모델이에요."),
    ).toBeVisible();
    expect(server.nameChanges).toHaveLength(1);

    for (const [model, reason] of [
      ["claude-text-1", "사진을 받지 않는 모델이라"],
      ["claude-image-1", "글로 답하지 않는 모델이라"],
    ]) {
      await name.fill(model);
      await name.press("Enter");
      await expect(
        claude(page).getByRole("alert").filter({ hasText: reason }),
      ).toBeVisible();
      await expect(name).toHaveValue(model);
    }
    expect(server.added).toEqual([]);
  });

  await test.step("쓰지 않는 추가 이름은 지우면 후보에서도 사라지고, 저장된 단계가 쓰는 이름은 까닭을 보이고 남긴다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const server = await serve(page, {
      added: ["claude-opus-5-5", "claude-opus-4-1"],
      tiers: tiersWith({ model: "claude-opus-5-5", reasoningEffort: null }),
    });
    await page.goto("/admin/models");
    const group = claude(page);
    await group.getByRole("button", { name: "claude-opus-4-1 지우기" }).click();
    await expect.poll(() => server.added).toEqual(["claude-opus-5-5"]);
    await expect(
      group
        .getByLabel("Instant 모델")
        .locator('option[value="claude-opus-4-1"]'),
    ).toHaveCount(0);
    // 누른 단추가 사라지므로 초점은 입력칸으로 간다.
    const name = group.getByLabel("추가할 모델 이름");
    await expect(name).toBeFocused();
    await expect(group.getByRole("status")).toHaveText(
      "claude-opus-4-1 모델을 지웠어요.",
    );

    // 화면에서만 단계를 비우고 저장하지 않았으면 서버에는 아직 쓰는 이름이다.
    await group.getByLabel("Instant 모델").selectOption(SONNET.id);
    const remove = group.getByRole("button", {
      name: "claude-opus-5-5 지우기",
    });
    await remove.click();
    await expect(
      group.getByText("저장된 단계에서 쓰고 있어 지우지 못했어요.", {
        exact: false,
      }),
    ).toBeVisible();
    expect(server.added).toEqual(["claude-opus-5-5"]);
    // 입력한 이름의 문제가 아니므로 입력칸을 틀린 것으로 알리지 않는다.
    await expect(name).toHaveAttribute("aria-invalid", "false");
    await expect(remove).toBeFocused();
  });

  await test.step("목록을 읽지 못하면 까닭을 알리고, 목록에서 사라진 저장값은 표시를 붙여 다른 단계를 바꿔도 남긴다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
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
    // 바꾼 강도는 서버가 거절하고 되돌릴 값도 화면에 없으므로 고치지 못한다.
    await expect(group.getByLabel("Instant 강도")).toBeDisabled();
    await expect(group.getByLabel("Instant 강도")).toHaveValue("low");
    await expect(
      group.getByText("목록에 없는 모델이라 강도를 바꿀 수 없어요.", {
        exact: false,
      }),
    ).toBeVisible();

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
});
