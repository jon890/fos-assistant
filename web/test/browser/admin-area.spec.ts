import {
  bindDemoConnector,
  connectDemoConnector,
  disconnectDemoConnector,
  expect,
  setSession,
  test,
  HOME_URL,
} from "./fixtures.ts";
import { FAKE_USAGE } from "../../../test/e2e/fake-hermes.ts";
import {
  expectAdminPlace,
  openAccountMenu,
  openAdminScreen,
  openModelList,
} from "./helpers.ts";

/**
 * 관리자 영역의 입구와 메뉴, 권한의 문, 그 영역에만 있는 화면을 본다(docs/features/admin/admin-area/README.md).
 * 주소마다 고르는 줄과 탭, 여는 화면은 `test/node/admin-area.test.ts` 가 서버 없이 모두 보고 여기서는 대표만 누른다.
 */

test("관리자 입구로 들어가 메뉴와 탭으로 옮기고 사용 화면으로 돌아가며 휴대폰에서는 메뉴가 서랍이다 @both", async ({
  page,
}, testInfo) => {
  const mobile = testInfo.project.name === "mobile";
  if (mobile) await page.setViewportSize({ width: 360, height: 844 });
  await openAccountMenu(page, testInfo);
  await page.getByTestId("admin-entry").click();
  await expect(page).toHaveURL(/\/admin$/);

  await expect(page.getByRole("navigation", { name: "주요 화면" })).toHaveCount(
    0,
  );
  await expect(
    page.getByRole("banner").getByText("관리자", { exact: true }),
  ).toBeVisible();
  // 좁은 화면도 가로 메뉴 줄이 없어 본문이 옆으로 넘치지 않는다.
  expect(
    await page.evaluate(() => document.documentElement.scrollWidth),
  ).toBeLessThanOrEqual(page.viewportSize()?.width ?? 0);

  const menu = page.getByRole("navigation", { name: "관리자 메뉴" });
  if (mobile)
    await test.step("서랍은 눌러서도 자판으로도 열고 Esc 로 닫는다", async () => {
      const opener = page.getByRole("button", { name: "관리자 메뉴 열기" });
      await expect(menu).toHaveCount(0);
      await opener.click();
      await expect(menu).toBeVisible();
      await page.keyboard.press("Escape");
      await expect(menu).toHaveCount(0);

      await expect(opener).toBeFocused();

      await page.keyboard.press("Enter");
      await expect(menu).toBeVisible();
      await page.keyboard.press("Escape");
      await expect(menu).toHaveCount(0);
      await expect(opener).toBeFocused();

      // 단추의 풀이(Tooltip)가 걷히기 전에 누른 Esc 를 풀이가 가져가면 서랍이 남는다. 그 틈이 짧아 CPU 를 늦추고 연 직후에 누른다.
      const cdp = await page.context().newCDPSession(page);
      await cdp.send("Emulation.setCPUThrottlingRate", { rate: 6 });
      for (const key of ["Enter", "Space"]) {
        await opener.blur();
        await opener.focus();
        await expect(page.getByRole("tooltip")).toBeVisible();
        await page.keyboard.press(key);
        await page.keyboard.press("Escape");
        await expect(menu).toHaveCount(0);
        await expect(opener).toBeFocused();
      }
      await cdp.detach();
    });

  await test.step("줄을 누르면 첫 탭이 열리고, 탭을 누르면 그 탭으로 옮긴다", async () => {
    await openAdminScreen(page, testInfo, "비서");
    await expect(page).toHaveURL(/\/admin\/agents$/);
    // 휴대폰의 서랍은 줄을 고르면 닫힌다.
    await expect(menu).toHaveCount(mobile ? 0 : 1);
    await page
      .getByRole("navigation", { name: "비서 탭", exact: true })
      .getByRole("link", { name: "모델", exact: true })
      .click();
    await expect(page).toHaveURL(/\/admin\/models$/);
    await expect(
      page.getByRole("heading", { name: "모델", exact: true, level: 1 }),
    ).toBeVisible();
    await expectAdminPlace(page, testInfo, "비서", "모델");
  });

  await page.getByRole("link", { name: "사용 화면으로 돌아가기" }).click();
  await expect(page).toHaveURL(HOME_URL);
  await expect(page.getByRole("textbox", { name: "메시지" })).toBeVisible();
});

test("관리자 입구는 낮은 화면에서도 스크롤해 닿고, MEMBER 역할에는 입구가 없으며 관리자 주소와 조회가 모두 막힌다 @both", async ({
  page,
  context,
}, testInfo) => {
  await page.setViewportSize({
    width: page.viewportSize()?.width ?? 390,
    height: 360,
  });
  await openAccountMenu(page, testInfo);
  const entry = page.getByTestId("admin-entry");
  await entry.scrollIntoViewIfNeeded();
  await expect(entry).toBeInViewport({ ratio: 1 });

  await setSession(context, {
    email: "member@example.com",
    name: "가족 사용자",
  });
  // 이름이 그려진 뒤에 입구가 없는지 본다.
  const account = await openAccountMenu(page, testInfo);
  await expect(account.getByText("가족 사용자", { exact: true })).toBeVisible();
  await expect(page.getByTestId("admin-entry")).toHaveCount(0);

  // 모든 관리자 주소는 `app/admin/layout.tsx` 의 문 하나를 지난다. 상세 주소 하나로 그 문이 실제로 막는지 본다.
  await page.goto("/admin/agents/browser");
  await expect(page).toHaveURL(HOME_URL);
  await expect(
    page.getByRole("navigation", { name: "관리자 메뉴" }),
  ).toHaveCount(0);

  const response = await page.request.get("/api/admin/model-tiers");
  expect(response.status()).toBe(403);
});

test("관리자 사용량은 금액까지 보이고 실행 한 줄은 관리자 상세로 가며, 옛 사용량 주소는 404다", async ({
  page,
}) => {
  const sent = await page.request.post("/api/chat", {
    data: { text: "관리자 사용량 검사", agentCode: "browser" },
  });
  expect(sent.ok()).toBeTruthy();
  const executionId = ((await sent.json()) as { executionId: number })
    .executionId;

  await page.goto("/admin/usage");
  await expect(
    page.getByRole("heading", {
      name: "사용량과 비용",
      exact: true,
      level: 1,
    }),
  ).toBeVisible();
  await expect(
    page.getByText("API 가격으로 계산한 금액", { exact: true }),
  ).toBeVisible();
  const tabs = page.getByRole("navigation", { name: "사용량 탭" });
  await expect(tabs.getByRole("link")).toHaveText([
    "요약",
    "실행 기록",
    "스킬",
    "설정별 사용량",
    "응답 시간",
  ]);

  await tabs.getByRole("link", { name: "실행 기록", exact: true }).click();
  await expect(page).toHaveURL(/\/admin\/usage\?tab=executions$/, {
    timeout: 15_000,
  });
  const link = page.locator(
    `a[href="/admin/executions/${executionId}"]:visible`,
  );
  // 넓은 화면은 표, 휴대폰은 카드로 그린다. 어느 폭에서나 보이는 링크는 하나다.
  const desktop = page.viewportSize()!;
  await page.setViewportSize({ width: 390, height: 844 });
  await expect(link).toHaveCount(1);
  await page.setViewportSize(desktop);
  await expect(link).toHaveCount(1);
  await link.click();
  await expect(page).toHaveURL(
    new RegExp(`/admin/executions/${executionId}$`),
    { timeout: 15_000 },
  );
  // 라벨만 있고 값이 `-` 로 비면 관리자 영역이 내부 값을 받지 못한 것이다. 가짜 Hermes 가 답한 모델과 토큰 수와 견준다.
  const valueOf = (label: string) =>
    page
      .locator("dl > div")
      .filter({ has: page.getByText(label, { exact: true }) })
      .locator("dd");
  // 칸을 고르지 않은 대화는 fixtures 가 채운 첫 칸(Instant)의 모델로 돈다.
  await expect(valueOf("모델")).toHaveText("ChatGPT 구독 · example-fast");
  await expect(valueOf("입력 토큰")).toHaveText(
    String(FAKE_USAGE.input_tokens),
  );
  await expect(valueOf("출력 토큰")).toHaveText(
    String(FAKE_USAGE.output_tokens),
  );
  await expect(page.getByText("환산 금액", { exact: true })).toBeVisible();

  const old = await page.request.get("/usage");
  expect(old.status()).toBe(404);
});

test("일반 실행 상세에서는 ADMIN 역할도 모델과 토큰과 원본 보기를 보지 않는다 @both", async ({
  page,
}, testInfo) => {
  await page.route("**/api/usage/executions/*/tree", (route) =>
    route.fulfill({ json: terminalFixture() }),
  );
  // 실제 실행이 없으면 상세가 실행 기록으로 돌려보낸다. 가짜 응답으로 상세 주소에 머문다.
  await page.goto("/admin/executions/980");
  await expect(page.getByTestId("execution-tree")).toBeVisible();
  await expect(page).toHaveURL(/\/admin\/executions\/980$/);
  await expectAdminPlace(page, testInfo, "비용");
  await expect(page.getByTestId("activity-raw").first()).toBeAttached();

  await page.goto("/executions/980");
  const terminal = page
    .getByTestId("execution-tree")
    .locator('[data-tool="terminal"]');
  await expect(terminal).toContainText("작업을 했어요");
  await expect(page.getByTestId("activity-raw")).toHaveCount(0);
  await expect(page.getByText("입력 토큰", { exact: true })).toHaveCount(0);
  await expect(page.getByText("환산 금액", { exact: true })).toHaveCount(0);
  await expect(page.getByRole("main")).not.toContainText("example-model");
  await expect(page.getByTestId("execution-node-tokens")).toHaveCount(0);
});

test("관리자 요약은 품질과 이번 달 사용량을 보이고 카드의 링크는 관리자 영역의 내 사용량을 연다", async ({
  page,
}) => {
  await page.goto("/admin");
  await expect(page).toHaveURL(/\/admin$/);
  await expect(page.getByRole("heading", { level: 1 })).toHaveText("요약");
  await expect(page.getByRole("region", { name: "품질과 실패" })).toBeVisible();
  await expect(
    page.getByRole("region", { name: "이번 달 사용량" }),
  ).toBeVisible();

  await expect(
    page.getByRole("link", { name: "내 실행 기록" }),
  ).toHaveAttribute("href", "/admin/usage?tab=executions");
  await page.getByRole("link", { name: "내 사용량 자세히" }).click();
  await expect(page).toHaveURL(/\/admin\/usage$/);
});

test("에이전트 관리와 연결 반영 확인은 관리자 영역에만 있고 일반 화면에는 없다", async ({
  page,
}) => {
  await test.step("일반 에이전트 목록", async () => {
    await page.goto("/agents");
    await expect(
      page.getByRole("heading", { name: "에이전트", exact: true }),
    ).toBeVisible();
    await expect(
      page.getByRole("button", { name: "새 에이전트" }),
    ).toBeVisible();
    await expect(
      page.getByRole("heading", { name: "에이전트 등록" }),
    ).toHaveCount(0);
  });
  await test.step("일반 에이전트 상세", async () => {
    await page.goto("/agents/browser");
    await expect(
      page.getByRole("heading", { name: "브라우저 비서" }),
    ).toBeVisible();
    await expect(page.getByRole("region", { name: "관리" })).toHaveCount(0);
    await expect(page.getByTestId("agent-model-section")).toHaveCount(0);
  });
  await test.step("관리자 에이전트 목록과 상세", async () => {
    await page.goto("/admin/agents");
    await expect(
      page.getByRole("heading", { name: "에이전트 등록" }),
    ).toBeVisible();
    await expect(page.getByRole("button", { name: "새 에이전트" })).toHaveCount(
      0,
    );
    const card = page
      .getByRole("region", { name: "등록된 에이전트" })
      .locator("article")
      .filter({ hasText: "브라우저 비서" });
    await card.getByRole("link", { name: "상세 보기" }).click();
    await expect(page).toHaveURL(/\/admin\/agents\/browser$/);
    const admin = page.getByRole("region", { name: "관리" });
    await expect(
      admin.getByRole("button", { name: "사용 중지" }),
    ).toBeVisible();
    await expect(
      admin.getByRole("switch", { name: "먼저 살펴보기에 쓰기 도구 허용" }),
    ).toHaveCount(0);
    await expect(page.getByTestId("agent-model-section")).toHaveCount(0);
  });
  for (const [path, panels] of [
    ["/admin/connections", 1],
    ["/connections", 0],
  ] as const)
    await test.step(path, async () => {
      await page.goto(path);
      await expect(
        page.getByRole("heading", { name: "외부 서비스 연결", exact: true }),
      ).toBeVisible();
      await expect(page.getByTestId("connector-admin-panel")).toHaveCount(
        panels,
      );
    });
});

test("ADMIN 역할의 대화 화면 모델 단계 창에는 그룹 모델 설정 단추가 없다", async ({
  page,
}) => {
  // 그룹에 채운 칸이 없으면 단추 자체를 그리지 않는다. 실제 응답에 칸만 덮어써 창을 열 수 있게 한다.
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers",
    async (route) => {
      if (route.request().method() !== "GET") return route.fallback();
      const response = await route.fetch();
      const body = (await response.json()) as Record<string, unknown>;
      await route.fulfill({
        response,
        json: {
          ...body,
          tiers: [
            {
              tier: "INSTANT",
              label: "Instant",
              provider: "openai-codex",
              model: "example-fast",
              reasoningEffort: "low",
            },
            {
              tier: "HIGH",
              label: "High",
              provider: "openai-codex",
              model: "example-deep",
              reasoningEffort: "high",
            },
          ],
        },
      });
    },
  );
  await page.goto("/");
  const slider = await openModelList(page);
  await expect(slider.getByRole("radio", { name: "High" })).toBeVisible();
  await expect(
    page.getByRole("button", { name: "그룹 모델 설정" }),
  ).toHaveCount(0);
  await expect(page.getByRole("link", { name: "그룹 모델 설정" })).toHaveCount(
    0,
  );
});

test("관리자 영역의 모델 화면은 에이전트 조회 없이 그룹 단계를 읽고 저장하며, 숨길 모델 후보를 그룹 전체로 보인다", async ({
  page,
}) => {
  // 목록의 첫 에이전트가 다른 사용자의 비공개 에이전트면 에이전트로 읽는 조회는 AGENT_NOT_FOUND 로 실패한다.
  // 그룹 단계는 에이전트 없이 읽으므로 그 조회가 통째로 실패해도 화면이 읽고 저장해야 한다.
  let agentScopedReads = 0;
  await page.route(
    (url) => url.pathname === "/api/chat/model-tiers",
    (route) => {
      agentScopedReads += 1;
      return route.fulfill({
        status: 404,
        json: { code: "AGENT_NOT_FOUND", message: "agent not found" },
      });
    },
  );
  const groupRead = page.waitForResponse(
    (response) => new URL(response.url()).pathname === "/api/admin/model-tiers",
  );
  const candidates = page.waitForResponse(
    (response) =>
      new URL(response.url()).pathname === "/api/admin/model-hidden/candidates",
  );

  await page.goto("/admin/models");
  expect((await groupRead).ok()).toBeTruthy();
  expect((await candidates).ok()).toBeTruthy();
  await expect(
    page.getByRole("heading", { name: "모델", exact: true, level: 1 }),
  ).toBeVisible();
  const hidden = page.getByRole("region", { name: "모델 숨김" });
  await expect(
    hidden.getByRole("heading", { name: "모델 숨김", exact: true }),
  ).toBeVisible();
  await expect(hidden.getByRole("button", { name: "숨김 저장" })).toBeVisible();
  await expect(
    hidden.getByLabel("숨길 모델의 목록을 읽을 에이전트"),
  ).toHaveCount(0);
  await expect(hidden.getByRole("combobox")).toHaveCount(0);

  const section = page.getByRole("region", { name: "그룹 모델 설정" });
  const defaultTier = section.getByLabel("그룹 기본 모델");
  await expect(defaultTier).toHaveValue("");
  await expect(section.getByRole("alert")).toHaveCount(0);
  try {
    await defaultTier.selectOption("HIGH");
    await section.getByRole("button", { name: "저장" }).click();
    await expect(
      section.getByText("저장했어요", { exact: true }),
    ).toBeVisible();
    await page.reload();
    await expect(defaultTier).toHaveValue("HIGH");
  } finally {
    // 다른 검사가 그룹 기본 모델이 없다고 보고 돌므로 원래대로 되돌린다.
    await page.goto("/admin/models");
    await defaultTier.selectOption("");
    await section.getByRole("button", { name: "저장" }).click();
    await expect(
      section.getByText("저장했어요", { exact: true }),
    ).toBeVisible();
  }
  expect(
    agentScopedReads,
    "관리자 영역의 모델 화면은 에이전트로 읽는 단계 조회를 부르지 않는다",
  ).toBe(0);
});

test("관리자 연결 목록은 붙인 에이전트마다 한 줄이고 갓 붙인 바인딩은 자동 반영 중이며 다시 확인 단추가 없다", async ({
  page,
  context,
}) => {
  const owner = {
    email: "admin-bindings@example.com",
    name: "반영 확인 사용자",
  };
  await setSession(context, owner);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await connectDemoConnector(owner.email);
  const codes: string[] = [];
  try {
    for (const name of ["첫째 비서", "둘째 비서"]) {
      const created = await page.request.post("/api/agents", {
        data: { name },
      });
      expect(
        created.status(),
        `에이전트를 만들지 못했다: ${created.status()}`,
      ).toBe(201);
      const { code } = (await created.json()) as { code: string };
      codes.push(code);
      const bound = await bindDemoConnector(owner.email, code);
      // 새 서버만 더한 붙이기는 재시작이 필요 없다. 반영 지연(기본 150초) 안에는 PENDING 이다.
      expect(bound).toMatchObject({
        bound: true,
        status: "PENDING",
        restartRequired: false,
      });
    }

    await setSession(context, {
      email: "browser@example.com",
      name: "브라우저 테스트",
    });
    await page.goto("/admin/connections");
    const rows = page
      .getByTestId("connector-admin-panel")
      .getByRole("listitem")
      .filter({ hasText: owner.name });
    await expect(rows).toHaveCount(2);
    const first = rows.filter({ hasText: `에이전트 ${codes[0]}` });
    const second = rows.filter({ hasText: `에이전트 ${codes[1]}` });
    // 자동 반영이 실패하지 않았고 대기가 24시간을 넘지 않은 줄은 관리자가 누를 것이 없다(스펙 DECISION16).
    for (const row of [first, second]) {
      await expect(row).toContainText("자동 반영 중");
      await expect(row.getByRole("button", { name: "다시 확인" })).toHaveCount(
        0,
      );
      await expect(row).not.toContainText("재시작한 뒤 눌러 주세요");
    }
  } finally {
    await setSession(context, owner);
    for (const code of codes) {
      const deleted = await page.request.delete(`/api/agents/${code}`);
      expect(
        deleted.status(),
        `검사가 만든 에이전트 ${code} 를 지우지 못했다`,
      ).toBe(204);
    }
    await disconnectDemoConnector(owner.email);
  }
});

/** `terminal` 도구를 쓴 실행 하나짜리 응답이다. 모델과 토큰과 도구 결과의 원본이 실려 있다. */
function terminalFixture() {
  const event = (sequence: number, eventType: string, detail: string) => ({
    sequence,
    eventType,
    toolName: "terminal",
    subagentName: null,
    hermesSessionId: null,
    detail,
    model: null,
    inputTokens: null,
    outputTokens: null,
    durationMs: eventType === "TOOL_COMPLETED" ? 2_100 : null,
    failed: eventType === "TOOL_COMPLETED" ? false : null,
    occurredAt: new Date().toISOString(),
  });
  return {
    truncated: false,
    root: {
      truncated: false,
      executionId: 980,
      agentCode: "terminal-agent-code",
      agentName: "명령 비서",
      status: "SUCCEEDED",
      model: "example-model",
      inputTokens: 10,
      outputTokens: 20,
      estimatedCostMicros: 1000,
      latencyMs: 2_500,
      startedAt: new Date().toISOString(),
      children: [],
      events: [
        event(1, "TOOL_STARTED", "ls-원본-명령"),
        event(2, "TOOL_COMPLETED", '{"output":"terminal-raw-result"}'),
      ],
    },
  };
}
