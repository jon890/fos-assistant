import { expect, test } from "./fixtures.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

// 설정 「아침 브리핑」 이 켜짐과 시각을 보이고 바꾼 값을 저장한다(docs/features/chat/single-chat-ui/spec.md 의 REQ11).
// `/api/briefing` 은 route 로 대역한다. 일정 계산과 저장은 Control Plane 통합 테스트(BriefingSchedulesTest)가 본다.
// 전체 지침과 서비스 지침(docs/features/proactive/briefing-personalization/spec.md 의 REQ1, REQ2)도 같은 대역에 저장한다.
// 지침이 브리핑 입력에 들어가는지는 Control Plane 통합 테스트가 본다.

type Setting = {
  enabled: boolean;
  time: string;
  nextFireAt: string | null;
  instruction?: string | null;
  connectors?: Array<{
    connectorId: string;
    title: string;
    lineSummary: string | null;
    enabled: boolean;
    instruction?: string | null;
    reconnectRequired?: boolean;
  }>;
  webServices?: unknown[] | null;
};

async function fakeBriefing(page: Page, initial: Setting) {
  const saved: Array<{ enabled: boolean; time: string }> = [];
  let current: Setting = {
    instruction: null,
    webServices: [],
    ...initial,
    connectors: initial.connectors?.map((row) => ({
      instruction: "",
      reconnectRequired: false,
      ...row,
    })),
  };
  await page.route("**/api/briefing/instruction", async (route: Route) => {
    const { instruction } = route.request().postDataJSON() as {
      instruction: string;
    };
    current = { ...current, instruction: instruction.trim() || null };
    await route.fulfill({ json: current });
  });
  await page.route(
    "**/api/briefing/connectors/*/instruction",
    async (route: Route) => {
      const id = new URL(route.request().url()).pathname.split("/").at(-2);
      const { instruction } = route.request().postDataJSON() as {
        instruction: string;
      };
      current = {
        ...current,
        connectors: current.connectors?.map((row) =>
          row.connectorId === id
            ? { ...row, instruction: instruction.trim() }
            : row,
        ),
      };
      await route.fulfill({ json: current });
    },
  );
  await page.route("**/api/briefing", async (route: Route) => {
    if (route.request().method() === "PUT") {
      const body = route.request().postDataJSON() as {
        enabled: boolean;
        time: string;
      };
      saved.push(body);
      current = {
        ...current,
        ...body,
        nextFireAt: body.enabled ? "2026-12-01T23:30:00Z" : null,
      };
    }
    await route.fulfill({ json: current });
  });
  return saved;
}

const DEFAULT: Setting = {
  enabled: true,
  time: "07:00",
  nextFireAt: "2026-11-30T22:00:00Z",
};

test("아침 브리핑의 켜짐과 시각을 바꿔 저장하고 저장하는 사이 바꾼 값을 남긴다", async ({
  page,
}) => {
  await test.step("설정 목록에 「아침 브리핑」 줄이 있다", async () => {
    await fakeBriefing(page, DEFAULT);

    await page.goto("/settings");

    await expect(page.getByRole("link", { name: "아침 브리핑" })).toBeVisible();
  });

  await test.step("아침 브리핑이 켜짐과 07:00 으로 보이고 08:30 으로 바꿔 저장한다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const saved = await fakeBriefing(page, DEFAULT);

    await page.goto("/settings/briefing");

    await expect(
      page.getByRole("heading", { name: "아침 브리핑" }),
    ).toBeVisible();
    await expect(
      page.getByRole("switch", { name: "아침 브리핑 받기" }),
    ).toBeChecked();
    await expect(page.getByLabel("시각(한국 시간)")).toHaveValue("07:00");
    await page.getByLabel("시각(한국 시간)").fill("08:30");
    await page.getByRole("button", { name: "저장", exact: true }).click();

    await expect(page.getByRole("main").getByRole("status")).toHaveText(
      "저장했어요",
    );
    expect(saved).toEqual([{ enabled: true, time: "08:30" }]);
  });

  await test.step("끄고 저장하면 꺼짐으로 보내고 다음 브리핑 안내가 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const saved = await fakeBriefing(page, DEFAULT);

    await page.goto("/settings/briefing");
    await expect(page.getByText(/다음 브리핑:/)).toBeVisible();
    await page.getByRole("switch", { name: "아침 브리핑 받기" }).click();
    await page.getByRole("button", { name: "저장", exact: true }).click();

    await expect(page.getByRole("main").getByRole("status")).toHaveText(
      "저장했어요",
    );
    expect(saved).toEqual([{ enabled: false, time: "07:00" }]);
    await expect(page.getByText(/다음 브리핑:/)).toHaveCount(0);
  });

  await test.step("저장한 뒤 스위치나 시각을 바꾸면 「저장했어요」 가 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const saved = await fakeBriefing(page, DEFAULT);
    await page.goto("/settings/briefing");
    const enabled = page.getByRole("switch", { name: "아침 브리핑 받기" });
    const time = page.getByLabel("시각(한국 시간)");
    const save = page.getByRole("button", { name: "저장", exact: true });
    const status = page.getByRole("main").getByRole("status");

    await time.fill("08:30");
    await save.click();
    await expect(status).toHaveText("저장했어요");

    await test.step("스위치", async () => {
      await enabled.click();
      await expect(enabled).not.toBeChecked();
      await expect(status).toHaveCount(0);
      await save.click();
      await expect(status).toHaveText("저장했어요");
    });

    await test.step("시각", async () => {
      await time.fill("09:00");
      await expect(status).toHaveCount(0);
    });
    expect(saved).toEqual([
      { enabled: true, time: "08:30" },
      { enabled: false, time: "08:30" },
    ]);
  });

  await test.step("브리핑 설정을 저장하는 사이 바꾼 값은 저장 응답이 와도 남고 저장했다고 하지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, DEFAULT);
    const canRespond = Promise.withResolvers<void>();
    await page.route("**/api/briefing", async (route) => {
      if (route.request().method() === "PUT") await canRespond.promise;
      await route.fallback();
    });
    await page.goto("/settings/briefing");
    const enabled = page.getByRole("switch", { name: "아침 브리핑 받기" });
    const time = page.getByLabel("시각(한국 시간)");

    await time.fill("08:30");
    await page.getByRole("button", { name: "저장", exact: true }).click();
    await expect(
      page.getByRole("button", { name: "저장하는 중" }),
    ).toBeDisabled();
    await enabled.click();
    await time.fill("09:00");
    canRespond.resolve();

    await expect(
      page.getByRole("button", { name: "저장", exact: true }),
    ).toBeEnabled();
    await expect(enabled).not.toBeChecked();
    await expect(time).toHaveValue("09:00");
    await expect(page.getByRole("main").getByRole("status")).toHaveCount(0);
  });
});

async function fakeQuietHours(page: Page, status: number, enabled = true) {
  await page.route("**/api/push/settings", (route: Route) =>
    route.fulfill({
      status,
      json:
        status === 200
          ? { quietHours: { enabled, start: "23:00", end: "08:30" } }
          : { code: "INTERNAL_ERROR", message: "internal" },
    }),
  );
}

test("브리핑 알림 시각 안내, 지침의 글자 한도, 서비스 스위치가 저장된 값과 입력 중인 값대로 보인다", async ({
  page,
}) => {
  await test.step("조용한 시간을 쓰면 브리핑 알림이 오는 시각을 저장된 끝 시각으로 알린다", async () => {
    await fakeBriefing(page, DEFAULT);
    await fakeQuietHours(page, 200);

    await page.goto("/settings/briefing");

    await expect(
      page.getByText(
        "조용한 시간에 끝난 브리핑은 대화에 바로 남고, 알림은 오전 8시 30분에 와요.",
      ),
    ).toBeVisible();
  });

  await test.step("조용한 시간을 껐거나 읽지 못하면 알림 시각을 말하지 않고 브리핑 설정은 그대로 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, DEFAULT);
    for (const [status, enabled] of [
      [200, false],
      [500, true],
    ] as const) {
      await fakeQuietHours(page, status, enabled);
      await page.goto("/settings/briefing");
      await expect(page.getByLabel("시각(한국 시간)")).toHaveValue("07:00");
      await expect(page.getByText(/조용한 시간에 끝난 브리핑/)).toHaveCount(0);
      await expect(page.getByRole("main").getByRole("alert")).toHaveCount(0);
    }
  });

  await test.step("한도에 닿으면 남은 글자 수를, 넘으면 줄일 글자 수를 알리고 저장을 막는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { ...DEFAULT, connectors: SERVICES });

    await page.goto("/settings/briefing");
    const field = page.getByLabel("브리핑 전체 지침");
    const save = page.getByRole("button", { name: "지침 저장" }).first();
    await field.fill("가".repeat(7_990));
    await expect(page.getByText("10자 남았어요")).toBeVisible();
    await expect(save).toBeEnabled();
    await field.fill("가".repeat(8_001));
    await expect(
      page.getByText("8,000자까지 저장할 수 있어요. 1자를 줄여 주세요."),
    ).toBeVisible();
    await expect(save).toBeDisabled();

    await page.getByRole("button", { name: "메일 지침 더하기" }).click();
    await page
      .getByLabel("메일 지침", { exact: true })
      .fill("나".repeat(2_003));
    await expect(
      page.getByText("2,000자까지 저장할 수 있어요. 3자를 줄여 주세요."),
    ).toBeVisible();
  });

  await test.step("서비스 저장 응답이 역순으로 와도 두 스위치와 입력 중인 시각이 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const connectors = [
      {
        connectorId: "notes",
        title: "메모",
        lineSummary: "새 메모를 알려줘요",
        enabled: true,
      },
      {
        connectorId: "calendar",
        title: "일정",
        lineSummary: null,
        enabled: true,
      },
      {
        connectorId: "mail",
        title: "메일",
        lineSummary: null,
        enabled: true,
        reconnectRequired: true,
      },
    ];
    await fakeBriefing(page, { ...DEFAULT, enabled: false, connectors });
    const notesCanRespond = Promise.withResolvers<void>();

    await page.route("**/api/briefing/connectors/*", async (route) => {
      const id = new URL(route.request().url()).pathname.split("/").at(-1);
      expect(route.request().postDataJSON()).toEqual({ enabled: false });
      if (id === "notes") await notesCanRespond.promise;
      await route.fulfill({
        json: {
          ...DEFAULT,
          connectors: connectors.map((row) => ({
            ...row,
            enabled: row.connectorId !== id,
          })),
        },
      });
    });

    await page.goto("/settings/briefing");
    const notes = page.getByRole("switch", { name: "메모", exact: true });
    const calendar = page.getByRole("switch", { name: "일정", exact: true });
    const mail = page.getByRole("switch", { name: "메일", exact: true });
    await expect(page.getByText("새 메모를 알려줘요")).toBeVisible();
    await expect(mail).toBeChecked();
    const expired = page.getByText("권한이 만료돼 읽지 못하고 있어요");
    await expect(expired).toHaveCount(1);
    await expect(
      page.getByRole("listitem").filter({ has: mail }).filter({ has: expired }),
    ).toBeVisible();
    await page.getByLabel("시각(한국 시간)").fill("09:30");

    await notes.click();
    await expect(notes).toBeDisabled();
    await calendar.click();
    await expect(calendar).toBeEnabled();
    await expect(calendar).not.toBeChecked();
    notesCanRespond.resolve();

    await expect(notes).toBeEnabled();
    await expect(notes).not.toBeChecked();
    await expect(calendar).not.toBeChecked();
    await expect(mail).toBeChecked();
    await expect(page.getByLabel("시각(한국 시간)")).toHaveValue("09:30");
    await expect(
      page.getByRole("switch", { name: "아침 브리핑 받기" }),
    ).not.toBeChecked();
  });
});

const SERVICES: NonNullable<Setting["connectors"]> = [
  {
    connectorId: "stocks",
    title: "증권",
    lineSummary: "자산 변동을 알려줘요",
    enabled: true,
  },
  { connectorId: "mail", title: "메일", lineSummary: null, enabled: true },
];

test("전체 지침과 서비스 지침을 저장하고, 실패하거나 읽지 못하면 쓰던 글을 지키고 알린다", async ({
  page,
}) => {
  await test.step("전체 지침을 쓰고 저장한 뒤 다시 열면 그 글이 보인다", async () => {
    await fakeBriefing(page, { ...DEFAULT, connectors: SERVICES });

    await page.goto("/settings/briefing");
    const field = page.getByLabel("브리핑 전체 지침");
    await expect(field).toHaveValue("");
    await field.fill("월요일엔 이번 주 일정을 먼저, 다섯 줄 안으로 짧게");
    await page.getByRole("button", { name: "지침 저장" }).first().click();
    await expect(page.getByRole("main").getByRole("status")).toHaveText(
      "저장했어요",
    );

    await page.reload();
    await expect(page.getByLabel("브리핑 전체 지침")).toHaveValue(
      "월요일엔 이번 주 일정을 먼저, 다섯 줄 안으로 짧게",
    );
  });

  await test.step("서비스 지침을 펼쳐 저장하면 그 줄에 「지침 1개」 가 보이고 다시 열어도 글이 그대로다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { ...DEFAULT, connectors: SERVICES });

    await page.goto("/settings/briefing");
    await expect(
      page.getByRole("button", { name: "메일 지침 더하기" }),
    ).toBeVisible();
    await page.getByRole("button", { name: "증권 지침 더하기" }).click();
    await page
      .getByLabel("증권 지침", { exact: true })
      .fill("미국 주식만 말해 줘");
    await page
      .getByRole("listitem")
      .filter({ hasText: "증권" })
      .getByRole("button", { name: "지침 저장" })
      .click();

    await expect(
      page.getByRole("button", { name: "증권 지침 1개" }),
    ).toBeVisible();
    await expect(
      page.getByRole("button", { name: "메일 지침 더하기" }),
    ).toBeVisible();

    await page.reload();
    const toggle = page.getByRole("button", { name: "증권 지침 1개" });
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await toggle.click();
    await expect(page.getByLabel("증권 지침", { exact: true })).toHaveValue(
      "미국 주식만 말해 줘",
    );
  });

  await test.step("끈 서비스의 지침은 지워지지 않고 그 줄에 남아 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, {
      ...DEFAULT,
      connectors: [
        { ...SERVICES[0], enabled: false, instruction: "손익이 1% 안이면 빼" },
      ],
    });

    await page.goto("/settings/briefing");
    await expect(
      page.getByRole("switch", { name: "증권", exact: true }),
    ).not.toBeChecked();
    await page.getByRole("button", { name: "증권 지침 1개" }).click();
    await expect(page.getByLabel("증권 지침", { exact: true })).toHaveValue(
      "손익이 1% 안이면 빼",
    );
  });

  await test.step("지침 저장이 실패하면 안내가 보이고 쓰던 글이 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { ...DEFAULT, connectors: SERVICES });
    await page.route("**/api/briefing/instruction", (route) =>
      route.fulfill({
        status: 500,
        json: { code: "INTERNAL_ERROR", message: "boom" },
      }),
    );
    await page.route("**/api/briefing/connectors/*/instruction", (route) =>
      route.fulfill({
        status: 409,
        json: { code: "BRIEFING_ITEMS_UNREADABLE", message: "unreadable" },
      }),
    );

    await page.goto("/settings/briefing");
    await page.getByLabel("브리핑 전체 지침").fill("짧게 말해 줘");
    await page.getByRole("button", { name: "지침 저장" }).first().click();
    await expect(
      page.getByText("지침을 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요."),
    ).toBeVisible();
    await expect(page.getByLabel("브리핑 전체 지침")).toHaveValue(
      "짧게 말해 줘",
    );

    await page.getByRole("button", { name: "증권 지침 더하기" }).click();
    await page.getByLabel("증권 지침", { exact: true }).fill("미국 주식만");
    await page
      .getByRole("listitem")
      .filter({ hasText: "증권" })
      .getByRole("button", { name: "지침 저장" })
      .click();
    await expect(
      page.getByText(
        "저장된 서비스 지침을 읽지 못해 저장하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
      ),
    ).toBeVisible();
    await expect(
      page.getByRole("button", { name: "증권 지침 더하기" }),
    ).toBeVisible();
    await expect(page.getByLabel("증권 지침", { exact: true })).toHaveValue(
      "미국 주식만",
    );
  });

  await test.step("서비스 지침을 읽지 못했으면 그 줄에 안내만 보이고 쓰는 칸을 열지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, {
      ...DEFAULT,
      connectors: [{ ...SERVICES[0], instruction: null }],
    });

    await page.goto("/settings/briefing");
    await expect(page.getByText("지침을 읽지 못했어요")).toBeVisible();
    await expect(page.getByRole("button", { name: /^증권 지침/ })).toHaveCount(
      0,
    );
    await expect(page.getByLabel("증권 지침", { exact: true })).toHaveCount(0);
  });

  await test.step("저장하는 사이 더 쓴 글은 저장 응답이 와도 지워지지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { ...DEFAULT, connectors: SERVICES });
    const canRespond = Promise.withResolvers<void>();
    await page.route("**/api/briefing/instruction", async (route) => {
      await canRespond.promise;
      await route.fallback();
    });

    await page.goto("/settings/briefing");
    const field = page.getByLabel("브리핑 전체 지침");
    await field.fill("짧게");
    const save = page.getByRole("button", { name: "지침 저장" }).first();
    await save.click();
    await expect(
      page.getByRole("button", { name: "저장하는 중" }),
    ).toBeDisabled();
    await field.fill("짧게, 반말로");
    canRespond.resolve();

    await expect(save).toBeEnabled();
    await expect(field).toHaveValue("짧게, 반말로");
    await expect(page.getByRole("main").getByRole("status")).toHaveCount(0);
  });
});

test("아침 브리핑의 지금 실행은 결과를 알리고, 꺼 두면 누를 수 없다 @both", async ({
  page,
}) => {
  const run = page.getByRole("button", { name: "지금 실행" });
  const status = page.getByRole("main").getByRole("status");

  await test.step("누르면 한 번 부르고 시작했다고 알리며 다음 브리핑 시각은 그대로다", async () => {
    await fakeBriefing(page, DEFAULT);
    const calls = await fakeRunNow(page, [
      { outcome: "STARTED", reason: null },
      { outcome: "ALREADY_RUNNING", reason: null },
      { outcome: "SKIPPED", reason: "NO_CONNECTIONS" },
    ]);
    await page.goto("/settings/briefing");
    const next = await page.getByText(/다음 브리핑:/).innerText();

    await run.click();

    await expect(status).toHaveText(
      "실행을 시작했어요. 알릴 것이 있으면 대화에 남겨요.",
    );
    expect(calls).toEqual(["POST"]);
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
    await expect(page.getByText(/다음 브리핑:/)).toHaveText(next);
  });

  await test.step("이미 도는 중이면 진행 중이라고 보인다", async () => {
    await run.click();
    await expect(status).toHaveText(
      "이미 진행 중이에요. 끝난 뒤 다시 실행할 수 있어요.",
    );
  });

  await test.step("돌리지 못하면 까닭이 보인다", async () => {
    await run.click();
    await expect(status).toHaveText(
      "브리핑에서 볼 서비스가 없어요. 서비스를 연결하거나 켜 주세요",
    );
  });

  await test.step("꺼 두면 누를 수 없고 켜고 저장하면 누를 수 있다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await fakeBriefing(page, { ...DEFAULT, enabled: false, nextFireAt: null });
    await page.goto("/settings/briefing");
    const guide = page.getByText(
      "아침 브리핑을 켜고 저장하면 지금 실행할 수 있어요.",
    );

    await expect(run).toBeDisabled();
    await expect(guide).toBeVisible();

    await page.getByRole("switch", { name: "아침 브리핑 받기" }).click();
    await expect(run).toBeDisabled();
    await page.getByRole("button", { name: "저장", exact: true }).click();
    await expect(run).toBeEnabled();
    await expect(guide).toHaveCount(0);
  });
});

/** 지금 실행을 부를 때마다 답을 차례로 준다. 부른 방식을 모은다. */
async function fakeRunNow(
  page: Page,
  answers: Array<{ outcome: string; reason: string | null }>,
) {
  const calls: string[] = [];
  await page.route("**/api/briefing/runs", async (route: Route) => {
    calls.push(route.request().method());
    await route.fulfill({ status: 202, json: answers[calls.length - 1] });
  });
  return calls;
}
