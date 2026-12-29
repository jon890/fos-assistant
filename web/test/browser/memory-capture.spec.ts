import { expect, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import {
  clickAndWaitForResponse,
  seedTaskKnowledge,
  seedTaskProposal,
} from "./helpers.ts";
import {
  cleanupMemories,
  createMemory,
  expectNoHorizontalOverflow,
} from "./memory-page.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

type Capture = Record<string, unknown> & { id: number; status: string };

function capture(
  executionId: number,
  overrides: Record<string, unknown> = {},
): Capture {
  return {
    id: 1,
    memoryId: 101,
    executionId,
    kind: "CREATED",
    status: "ACCEPTED",
    title: "좋아하는 과일",
    content: "사과를 좋아해요.",
    alwaysInject: false,
    revision: 1,
    createdAt: "2026-10-07T12:00:00Z",
    ...overrides,
  } as Capture;
}

/**
 * 새 대화를 만들어 답 하나를 저장하고 그 공개 식별자와 답의 실행 번호를 돌려준다.
 *
 * <p>대화 제목은 사이드바 단추의 이름에 들어간다. 다른 spec 이 이름으로 찾는 「받아들이기」, 「거절」 같은 낱말을 넣지 않는다.
 */
async function createConversation(page: Page, label: string) {
  const created = await page.request.post("/api/chat", {
    data: { text: `${label} ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  const conversationId = ((await created.json()) as { conversationId: string })
    .conversationId;
  const { messages } = (await (
    await page.request.get(
      `/api/chat/conversations/${conversationId}/messages/page`,
    )
  ).json()) as { messages: { role: string; executionId: number | null }[] };
  const executionId = messages.find(
    (message) => message.role === "ASSISTANT",
  )?.executionId;
  expect(executionId).toBeTruthy();
  return { conversationId, executionId: executionId as number };
}

/** 대화 단위 SSE 를 사건 없이 붙잡아 둔다. */
async function holdEvents(page: Page, conversationId: string) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
}

async function open(
  page: Page,
  label: string,
  first: Capture[],
  delegated = false,
) {
  const { conversationId, executionId } = await createConversation(page, label);
  const state = {
    captures: first.map((c) =>
      delegated
        ? { ...c, executionId: executionId + 1, answerExecutionId: executionId }
        : { ...c, executionId, answerExecutionId: executionId },
    ),
  };
  await holdEvents(page, conversationId);
  const capturesPath = `/api/chat/conversations/${conversationId}/memory-captures`;
  await page.route(`**${capturesPath}`, (route: Route) =>
    route.fulfill({ json: state.captures }),
  );
  await Promise.all([
    page.waitForResponse(
      (response) =>
        new URL(response.url()).pathname === capturesPath && response.ok(),
    ),
    page.goto(`/chat/${conversationId}`),
  ]);
  return { state, executionId };
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("답 아래 기억 기록은 저장과 합침을 한 줄로 보이고 되돌릴 수 있을 때만 되돌리기를 둔다 @both", async ({
  page,
}, testInfo) => {
  await test.step("바로 저장한 기록이 답 아래에 보이고 되돌리면 사라진다", async () => {
    const { state } = await open(
      page,
      "맡긴 기억 기록 검사 하나",
      [capture(0)],
      true,
    );
    const undone: string[] = [];
    await page.route("**/api/memory-captures/*/undo", (route: Route) => {
      undone.push(route.request().url());
      state.captures = [];
      return route.fulfill({ status: 204 });
    });

    const row = page.getByTestId("memory-capture");
    await expect(row).toHaveAttribute("data-kind", "CREATED");
    await expect(row).toHaveAttribute("data-status", "ACCEPTED");
    await expect(row).toContainText("기억했어요: 좋아하는 과일");
    await expect(page.getByTestId("memory-capture-content")).toContainText(
      "사과를 좋아해요.",
    );
    // 기록은 답보다 늦게 읽혀 들어오지만 맨 아래 따라가기가 그 줄까지 내려간다.
    await expect(row).toBeInViewport();
    await page.getByTestId("memory-capture-undo").click();

    await expect(page.getByTestId("memory-captures")).toHaveCount(0);
    expect(undone).toHaveLength(1);
    expect(undone[0]).toMatch(/\/api\/memory-captures\/1\/undo$/);
  });

  await test.step("남은 제안의 기록은 그리지 않고 받아들이기와 거절 단추도 없다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    // 받아들이기와 거절은 없어졌고 남은 제안은 하루 정리가 처리한다(기억 저장 기준 스펙 REQ2)
    await open(page, "기억 기록 검사 남은 제안", [
      capture(0, { kind: "PROPOSED", status: "PROPOSED", externalRead: true }),
    ]);

    await expect(page.getByTestId("memory-captures")).toHaveCount(0);
    await expect(page.getByTestId("memory-capture-accept")).toHaveCount(0);
    await expect(page.getByTestId("memory-capture-reject")).toHaveCount(0);
  });

  await test.step("합친 기록 줄은 합친 수와 옛 제목을 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, "기억 기록 검사 합치기", [
      capture(0, {
        replacedTitles: ["첫째날 산책 메모", "둘째날 산책 메모"],
      }),
    ]);

    const replaced = page.getByTestId("memory-capture-replaced");
    await expect(replaced).toHaveCount(1);
    await expect(replaced).toContainText("2개를 합쳤어요");
    await expect(replaced).toContainText("첫째날 산책 메모");
    await expect(replaced).toContainText("둘째날 산책 메모");
  });

  await test.step("되돌리기 시간이 끝난 합친 기록 줄은 되돌리기를 보이지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, "기억 기록 검사 확정된 합치기", [
      capture(0, { replacedTitles: ["첫째날 산책 메모"], undoable: false }),
    ]);

    await expect(page.getByTestId("memory-capture-replaced")).toContainText(
      "1개를 합쳤어요",
    );
    await expect(page.getByTestId("memory-capture-undo")).toHaveCount(0);
  });

  await test.step("합치기가 아닌 기록 줄은 합친 제목을 보이지 않는다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, "기억 기록 검사 합치기 아님", [
      capture(0, { replacedTitles: [] }),
    ]);

    await expect(page.getByTestId("memory-capture")).toContainText(
      "기억했어요",
    );
    await expect(page.getByTestId("memory-capture-replaced")).toHaveCount(0);
  });
});

test("기억 버전이 바뀌면 펼친 비교를 닫고 늦게 온 이전 비교도 버린다 @both", async ({
  page,
}) => {
  const { state } = await open(page, "기억 비교 갱신", [
    capture(0, { kind: "UPDATED", content: "" }),
    capture(0, { id: 2, kind: "UPDATED", content: "" }),
    capture(0, { id: 3, memoryId: 103, title: "되돌릴 다른 기억" }),
  ]);
  await page.route("**/api/memory-captures/3/undo", (route) =>
    route.fulfill({ status: 204 }),
  );
  const pending = Promise.withResolvers<Route>();
  const previous = {
    comparable: true,
    before: "지운 문장",
    after: "남은 문장",
  };
  await page.route("**/api/memory-captures/*/changes", (route) => {
    if (route.request().url().endsWith("/2/changes")) {
      pending.resolve(route);
      return;
    }
    return route.fulfill({
      json:
        state.captures.length === 3
          ? previous
          : { comparable: false, before: "", after: "" },
    });
  });
  const toggles = page.getByTestId("memory-capture-changes-toggle");
  const panels = page.getByTestId("memory-capture-changes");
  await toggles.first().click();
  await expect(panels).toContainText("지운 문장");
  await toggles.nth(1).click();
  const delayed = await pending.promise;
  await expect(toggles.nth(1)).toBeDisabled();

  // 다른 기록을 되돌려 같은 기억을 가리키는 두 줄의 버전을 함께 갱신한다.
  state.captures = state.captures.slice(0, 2).map((item) => ({
    ...item,
    revision: 2,
    title: "일부 지운 기억",
  }));
  await clickAndWaitForResponse(
    page,
    page
      .getByTestId("memory-capture")
      .last()
      .getByTestId("memory-capture-undo"),
    "GET",
    /\/memory-captures$/,
  );
  await expect(page.getByText(/일부 지운 기억/)).toHaveCount(2);
  await expect(panels).toHaveCount(0);
  await expect(toggles.nth(1)).toBeEnabled();
  const response = page.waitForResponse("**/api/memory-captures/2/changes");
  await delayed.fulfill({ json: previous });
  await (await response).finished();
  await toggles.first().click();
  await expect(panels).toHaveText("지금은 바뀐 곳을 비교할 수 없어요.");
  await expect(page.getByText("지운 문장")).toHaveCount(0);
  await expect(toggles.nth(1)).toHaveAttribute("aria-expanded", "false");
});

test("고친 기억은 한 줄만 보이고 바뀐 곳을 누를 때만 읽어 문장 단위로 보인다 @both", async ({
  page,
}) => {
  await page.emulateMedia({ colorScheme: "dark" });
  await open(page, "기억 기록 검사 고침", [
    capture(0, {
      kind: "UPDATED",
      title: "산책 습관",
      content: "",
      changeNote: "산책 시간을 <b>저녁</b>으로 바꿨어요.",
    }),
    capture(0, {
      id: 2,
      memoryId: 102,
      kind: "UPDATED",
      document: true,
      title: "아침 브리핑 편성표",
      content: "",
    }),
  ]);
  const reads: string[] = [];
  let comparable = true;
  await page.route("**/api/memory-captures/*/changes", (route: Route) => {
    reads.push(new URL(route.request().url()).pathname);
    return route.fulfill({
      json: comparable
        ? {
            comparable,
            before: `물을 챙긴다.\n모자를 쓴다.\n아침에 걷는다. <b>${"길".repeat(80)}</b>을 간다.`,
            after: `물을 챙긴다.\n모자를 쓴다.\n저녁에 걷는다. <b>${"길".repeat(80)}</b>을 간다.`,
          }
        : { comparable, before: "", after: "" },
    });
  });
  const memory = page.getByTestId("memory-capture").nth(0);
  const document = page.getByTestId("memory-capture").nth(1);

  await test.step("줄에는 바뀐 점 한 줄만 평문으로 있고 본문과 고치기는 없으며 지식 문서만 기억에서 보기 링크를 둔다", async () => {
    await expect(memory).toContainText("기억을 고쳤어요: 산책 습관");
    await expect(
      memory.getByText("기억을 고쳤어요", { exact: true }),
    ).toHaveCSS("font-weight", "600");
    await expect(memory.getByText("기억을 고쳤어요: 산책 습관")).toHaveCSS(
      "font-weight",
      "400",
    );
    await expect(document).toContainText("기억을 고쳤어요: 아침 브리핑 편성표");
    await expect(page.getByTestId("memory-capture-content")).toHaveCount(0);
    await expect(memory.getByTestId("memory-capture-note")).toHaveText(
      "산책 시간을 <b>저녁</b>으로 바꿨어요.",
    );
    await expect(document.getByTestId("memory-capture-note")).toHaveCount(0);
    await expect(page.getByTestId("memory-capture-edit")).toHaveCount(0);
    await expect(page.getByTestId("memory-capture-undo")).toHaveCount(2);
    await expect(memory.getByTestId("memory-capture-open")).toHaveCount(0);
    const link = document.getByTestId("memory-capture-open");
    await expect(link).toHaveText("기억에서 보기");
    await expect(link).toHaveAttribute("href", "/memory?memory=102");
    expect(reads).toEqual([]);
  });

  await test.step("펼치면 뺀 문장과 더한 문장을 평문으로 나누어 보이고 접으면 사라진다", async () => {
    await memory.getByRole("button", { name: "바뀐 곳 보기" }).click();
    const panel = memory.getByRole("region", { name: "바뀐 곳" });
    await expect(panel).toContainText("바뀌지 않은 문단 2개");
    await expect(panel).not.toContainText("모자를 쓴다");
    await expect(panel.locator("del")).toHaveText("뺌: 아침에 걷는다.");
    await expect(panel.locator("del")).toHaveCSS(
      "text-decoration-line",
      "line-through",
    );
    await expect(panel.locator("ins")).toHaveText("더함: 저녁에 걷는다.");
    await expect(panel).toContainText("<b>길길");
    await expect(panel.locator("b")).toHaveCount(0);
    await expectNoHorizontalOverflow(page);
    const overflow = await panel.evaluate(
      (element) => element.scrollWidth - element.clientWidth,
    );
    expect(overflow).toBeLessThanOrEqual(0);
    expect(reads).toEqual(["/api/memory-captures/1/changes"]);

    await memory.getByRole("button", { name: "접기" }).click();
    await expect(panel).toHaveCount(0);
  });

  await test.step("이전 버전이 지워졌으면 비교할 수 없다고 알린다", async () => {
    comparable = false;
    await memory.getByRole("button", { name: "바뀐 곳 보기" }).click();
    await expect(memory.getByTestId("memory-capture-changes")).toHaveText(
      "지금은 바뀐 곳을 비교할 수 없어요.",
    );
  });
});

test("새로 기억한 긴 본문은 두 줄까지 보이고 펼치기로 모두 보인다 @both", async ({
  page,
}) => {
  await open(page, "기억 기록 검사 긴 본문", [
    capture(0, { content: "첫째 줄\n둘째 줄\n셋째 줄\n넷째 줄" }),
    capture(0, { id: 2, memoryId: 102, content: "짧은 본문" }),
  ]);
  const long = page.getByTestId("memory-capture").nth(0);
  const content = long.getByTestId("memory-capture-content");
  const height = () => content.evaluate((element) => element.clientHeight);
  await expect(page.getByTestId("memory-capture-expand")).toHaveCount(1);
  await expect(long.getByTestId("memory-capture-edit")).toBeVisible();
  const folded = await height();

  await long.getByRole("button", { name: "펼치기" }).click();
  await expect.poll(height).toBe(folded * 2);
  await long.getByRole("button", { name: "접기" }).click();
  await expect.poll(height).toBe(folded);
});

test("카드에서 고쳐 저장하면 기억이 바뀌고 카드에 새 본문이 보인다", async ({
  page,
}, testInfo) => {
  const title = `카드 고침 ${testInfo.project.name} ${Date.now()}`;
  try {
    // 기록 목록만 가짜 응답이고 기억과 저장은 실제 Control Plane 이 처리한다.
    const { id, revision } = await createMemory(page, {
      scope: "USER",
      title,
      content: "처음 내용",
    });
    const { state } = await open(page, "기억 기록 검사 카드 고침", [
      capture(0, { memoryId: id, title, content: "처음 내용", revision }),
    ]);
    const row = page.getByTestId("memory-capture");
    await page.getByTestId("memory-capture-edit").click();
    await row.getByLabel("기억 내용").fill("카드에서 고친 내용");
    state.captures = state.captures.map((each) => ({
      ...each,
      content: "카드에서 고친 내용",
      revision: revision + 1,
    }));
    const saved = await clickAndWaitForResponse(
      page,
      page.getByTestId("memory-capture-save"),
      "PATCH",
      new RegExp(`^/api/memories/${id}$`),
    );

    expect(await saved.json()).toMatchObject({
      content: "카드에서 고친 내용",
      revision: revision + 1,
    });
    await expect(row.getByLabel("기억 내용")).toHaveCount(0);
    await expect(row.getByRole("alert")).toHaveCount(0);
    await expect(page.getByTestId("memory-capture-content")).toHaveText(
      "카드에서 고친 내용",
    );
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("카드에서 고치는 사이 기억이 바뀌면 목록이 다시 읽혀도 저장을 거절하고 취소하면 최신 본문을 보인다", async ({
  page,
}, testInfo) => {
  const title = `카드 충돌 ${testInfo.project.name} ${Date.now()}`;
  try {
    const { id, revision } = await createMemory(page, {
      scope: "USER",
      title,
      content: "처음 내용",
    });
    const { state } = await open(page, "기억 기록 검사 카드 충돌", [
      capture(0, { memoryId: id, title, content: "처음 내용", revision }),
      capture(0, { id: 2, memoryId: 102, title: "되돌릴 다른 기억" }),
    ]);
    await page.route("**/api/memory-captures/2/undo", (route: Route) =>
      route.fulfill({ status: 204 }),
    );
    const row = page.getByTestId("memory-capture").filter({ hasText: title });
    await row.getByTestId("memory-capture-edit").click();
    await row.getByLabel("기억 내용").fill("쓰던 글");

    const changed = await page.request.patch(`/api/memories/${id}`, {
      data: {
        content: "비서가 고친 내용",
        alwaysInject: false,
        expectedRevision: revision,
      },
    });
    expect(changed.ok()).toBeTruthy();
    state.captures = [
      {
        ...state.captures[0],
        content: "비서가 고친 내용",
        revision: revision + 1,
      },
    ];
    // 다른 줄을 되돌리면 고치는 중에도 목록을 다시 읽는다.
    await clickAndWaitForResponse(
      page,
      page
        .getByTestId("memory-capture")
        .filter({ hasText: "되돌릴 다른 기억" })
        .getByTestId("memory-capture-undo"),
      "GET",
      /\/memory-captures$/,
    );
    await expect(page.getByTestId("memory-capture")).toHaveCount(1);
    await expect(row.getByLabel("기억 내용")).toHaveValue("쓰던 글");

    await row.getByTestId("memory-capture-save").click();
    await expect(row.getByRole("alert")).toHaveText(
      "그사이 기억이 바뀌었어요. 쓰던 글을 복사하고 취소를 누르면 최신 내용이 보여요.",
    );
    await expect(row.getByLabel("기억 내용")).toHaveValue("쓰던 글");

    // 앞의 다시 읽기 뒤에 또 바뀐 내용도 취소할 때 읽는다.
    state.captures = [
      {
        ...state.captures[0],
        content: "비서가 한 번 더 고친 내용",
        revision: revision + 2,
      },
    ];
    await row.getByRole("button", { name: "취소" }).click();
    await expect(row.getByRole("alert")).toHaveCount(0);
    await expect(row.getByTestId("memory-capture-content")).toHaveText(
      "비서가 한 번 더 고친 내용",
    );
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("대화에서 지운 기록은 본문 없이 보이고 되돌리거나 되돌리지 못함을 알린다", async ({
  page,
}) => {
  await test.step("대화에서 지운 기록은 본문 없는 지웠어요 줄과 되돌리기를 보이고 되돌리면 사라진다", async () => {
    const forgotten = capture(0, {
      kind: "FORGOTTEN",
      status: "FORGOTTEN",
      title: "매운 음식",
      content: "",
      undoable: true,
    });
    const { state } = await open(page, "지운 기억 기록 검사 하나", [forgotten]);
    const undone: string[] = [];
    await page.route("**/api/memory-captures/*/undo", (route: Route) => {
      undone.push(route.request().url());
      state.captures = [];
      return route.fulfill({ status: 204 });
    });

    const row = page.getByTestId("memory-capture");
    await expect(row).toHaveAttribute("data-kind", "FORGOTTEN");
    await expect(row).toContainText("지웠어요: 매운 음식");
    await expect(page.getByTestId("memory-capture-content")).toHaveCount(0);
    await expect(page.getByTestId("memory-capture-edit")).toHaveCount(0);
    await page.getByTestId("memory-capture-undo").click();

    await expect(page.getByTestId("memory-captures")).toHaveCount(0);
    expect(undone).toHaveLength(1);
  });

  await test.step("되돌릴 수 없는 지우기 기록은 되돌리기 없이 머리 글만 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, "지운 기억 기록 검사 둘", [
      capture(0, {
        kind: "FORGOTTEN",
        status: "FORGOTTEN",
        title: "",
        content: "",
        undoable: false,
      }),
      capture(0, {
        id: 2,
        memoryId: 102,
        kind: "FORGOTTEN_PART",
        status: "ACCEPTED",
        title: "음식",
        content: "",
        undoable: false,
      }),
    ]);

    const rows = page.getByTestId("memory-capture");
    await expect(rows).toHaveCount(2);
    await expect(rows.nth(0)).toHaveText("지웠어요");
    await expect(rows.nth(1)).toContainText("기억 일부를 지웠어요: 음식");
    await expect(page.getByTestId("memory-capture-undo")).toHaveCount(0);
  });

  await test.step("지우기를 되돌리지 못하면 이제는 되돌릴 수 없다는 안내를 보인다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, "지운 기억 기록 검사 셋", [
      capture(0, {
        kind: "FORGOTTEN",
        status: "FORGOTTEN",
        title: "매운 음식",
        content: "",
        undoable: true,
      }),
    ]);
    await page.route("**/api/memory-captures/*/undo", (route: Route) =>
      route.fulfill({
        status: 409,
        json: {
          code: "MEMORY_REVISION_CONFLICT",
          message: "the forget can no longer be undone",
        },
      }),
    );

    await page.getByTestId("memory-capture-undo").click();

    await expect(
      page.getByTestId("memory-captures").getByRole("alert"),
    ).toContainText("이제는 되돌릴 수 없어요.");
  });
});

test("대화의 요령 줄에서 작업 지식을 열고 수정 이력을 확인한다", async ({
  page,
}, testInfo) => {
  const { conversationId } = await createConversation(page, "개인 요령 검사");
  // 밀리초를 10진수로 쓰면 13자리 카드 번호로 판정되는 경우가 있다.
  const title = `휴가 신청 ${testInfo.project.name} ${Date.now().toString(36)}`;
  const id = await seedTaskKnowledge(
    TEST_EMAIL,
    conversationId,
    title,
    "사내 포털에서 신청한다.",
  );
  try {
    await page.goto(`/chat/${conversationId}`);
    const capture = page
      .getByTestId("memory-capture")
      .filter({ hasText: title });
    await expect(capture).toContainText(`${title} 요령을 남겼어요`);
    await expect(capture).not.toContainText("사내 포털에서 신청한다.");
    await expect(
      capture.getByRole("button", { name: "되돌리기" }),
    ).toBeVisible();
    await capture.getByRole("link", { name: "작업 지식에서 보기" }).click();
    await expect(
      page.getByRole("link", { name: "작업 지식", exact: true }),
    ).toHaveAttribute("aria-current", "page");
    const item = page
      .getByRole("listitem")
      .filter({ has: page.getByRole("button", { name: title, exact: true }) });
    await expect(item.getByText("사내 포털에서 신청한다.")).toBeVisible();
    await item.getByRole("button", { name: "고치기" }).click();
    await item
      .getByRole("textbox", { name: "요령 내용" })
      .fill("사내 포털의 근태 메뉴에서 신청한다.");
    await clickAndWaitForResponse(
      page,
      item.getByRole("button", { name: "저장" }),
      "PATCH",
      new RegExp(`^/api/task-knowledge/${id}$`),
    );
    await expect(
      item.getByText("사내 포털의 근태 메뉴에서 신청한다."),
    ).toBeVisible();
    await item.getByRole("button", { name: "이력 보기" }).click();
    await item.getByText(/버전 1/).click();
    await expect(item.getByText("사내 포털에서 신청한다.")).toBeVisible();
    await page.getByRole("link", { name: "나에 대한 것" }).click();
    await expect(
      page.getByRole("link", { name: "나에 대한 것" }),
    ).toHaveAttribute("aria-current", "page");
    await expect(
      page.getByRole("button", { name: title, exact: true }),
    ).toHaveCount(0);
  } finally {
    await page.request.delete(`/api/task-knowledge/${id}`);
  }
});

test("사이트의 내 설정을 줄마다 고치고 검토 전 제안을 거두며 붙일 절이 없는 설정은 정리 후보에서 보관한다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId } = await createConversation(page, "내 설정 검사");
  const suffix = `${testInfo.project.name}-${testInfo.repeatEachIndex}`;
  const site = "example-org";
  const ids: number[] = [];
  let proposalId: number | undefined;
  try {
    const setting = await seedTaskKnowledge(
      TEST_EMAIL,
      conversationId,
      "배송 방법",
      "묶음 배송을 고른다",
      { site, section: "search" },
    );
    ids.push(setting);
    const unplaced = await seedTaskKnowledge(
      TEST_EMAIL,
      conversationId,
      "없어진 절",
      "알림을 받지 않는다",
      { site: "naver-shopping", section: `gone-${suffix}` },
    );
    ids.push(unplaced);
    proposalId = await seedTaskProposal(TEST_EMAIL, {
      site,
      section: "search",
      content: `위쪽 메뉴에서 검색을 연다. ${suffix}`,
    });

    await page.goto("/memory?knowledge");
    await page
      .getByRole("button", { name: "example.org", exact: true })
      .click();
    const item = page.locator(`#task-knowledge-${setting}`);
    await expect(item.getByTestId("overlay-lines")).toContainText(
      "배송 방법: 묶음 배송을 고른다",
    );
    await item.getByRole("button", { name: "고치기" }).click();
    const first = item.getByRole("group", { name: "1번째 줄" });
    await first.getByLabel("종류").selectOption({ label: "하지 않기" });
    await first.getByLabel("고른 것").fill("# 빠른 배송");
    const path = new RegExp(`^/api/task-knowledge/${setting}$`);
    const save = item.getByRole("button", { name: "저장", exact: true });
    const refused = page.waitForResponse(
      (response) =>
        response.request().method() === "PATCH" &&
        path.test(new URL(response.url()).pathname),
    );
    await save.click();
    expect((await refused).status()).toBe(400);
    await expect(item.getByRole("alert")).toContainText("제목 기호");
    await first.getByLabel("고른 것").fill("빠른 배송을 고르지 않는다");
    await item.getByRole("button", { name: "줄 더하기" }).click();
    await expect(save).toBeDisabled();
    const second = item.getByRole("group", { name: "2번째 줄" });
    await second.getByLabel("무엇에 관한 것").fill("정렬");
    await second.getByLabel("고른 것").fill("최신순을 고른다");
    const saved = await clickAndWaitForResponse(page, save, "PATCH", path);
    expect(saved.status()).toBe(200);
    const lines = item.getByTestId("overlay-lines").getByRole("listitem");
    await expect(lines).toHaveCount(2);
    await expect(lines.nth(0)).toContainText("하지 않기");
    await expect(lines.nth(0)).toContainText("빠른 배송을 고르지 않는다");
    await expect(lines.nth(1)).toContainText("정렬: 최신순을 고른다");

    const proposal = page
      .getByTestId("own-proposal")
      .filter({ hasText: `위쪽 메뉴에서 검색을 연다. ${suffix}` });
    await expect(proposal).toBeVisible();
    await expectNoHorizontalOverflow(page);
    const withdrawn = await clickAndWaitForResponse(
      page,
      proposal.getByRole("button", { name: "거두기" }),
      "DELETE",
      new RegExp(`^/api/task-knowledge/proposals/${proposalId}$`),
    );
    expect(withdrawn.status()).toBe(204);
    proposalId = undefined;
    await expect(proposal).toHaveCount(0);

    const candidates = page.getByRole("region", {
      name: "정리 후보",
      exact: true,
    });
    await expect(candidates).toContainText("붙일 절이 없음");
    await candidates
      .getByRole("button", { name: "없어진 절", exact: true })
      .click();
    const orphan = page.locator(`#task-knowledge-${unplaced}`);
    const archived = await clickAndWaitForResponse(
      page,
      orphan.getByRole("button", { name: "보관", exact: true }),
      "POST",
      new RegExp(`^/api/task-knowledge/${unplaced}/review$`),
    );
    expect(archived.status()).toBe(204);
    await expect(orphan.getByText("보관됨", { exact: true })).toBeVisible();
    await expect(candidates).toHaveCount(0);
  } finally {
    if (proposalId)
      await page.request.delete(`/api/task-knowledge/proposals/${proposalId}`);
    for (const id of ids)
      await page.request.delete(`/api/task-knowledge/${id}`);
  }
});

test("긴 제안의 글과 단추가 잘리지 않고 정리 후보를 누르면 그 설정이 화면 안으로 온다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId } = await createConversation(page, "긴 제안 검사");
  const suffix = `${testInfo.project.name}-${testInfo.repeatEachIndex}`;
  const site = "naver-shopping";
  const ids: number[] = [];
  let proposalId: number | undefined;
  // 줄을 나눌 자리가 없는 주소라 줄바꿈 규칙이 없으면 줄 밖으로 나간다.
  const address = `https://example.org/${"menu".repeat(50)}`;
  const ending = `마지막에 주문 내역을 연다. ${suffix}`;
  // 데스크톱 높이보다 길어 펼친 줄의 끝이 화면 아래로 나간다.
  const steps = Array.from(
    { length: 45 },
    (_, index) => `- ${index + 1}번째 메뉴를 연다.`,
  );
  try {
    ids.push(
      await seedTaskKnowledge(
        TEST_EMAIL,
        conversationId,
        "배송 방법",
        "묶음 배송을 고른다",
        { site, section: "access" },
      ),
    );
    const unplaced = await seedTaskKnowledge(
      TEST_EMAIL,
      conversationId,
      "없어진 절",
      "알림을 받지 않는다",
      { site, section: `gone-${suffix}` },
    );
    ids.push(unplaced);
    proposalId = await seedTaskProposal(TEST_EMAIL, {
      site,
      section: "access",
      content: [address, "", ...steps, "", ending].join("\n"),
    });
    await page.goto("/memory?knowledge");

    await test.step("접힌 사이트 안의 정리 후보를 누르면 그 설정이 화면 안에 보인다", async () => {
      await page
        .getByRole("region", { name: "정리 후보", exact: true })
        .getByRole("button", { name: "없어진 절", exact: true })
        .click();
      await expect(
        page
          .locator(`#task-knowledge-${unplaced}`)
          .getByTestId("overlay-lines"),
      ).toBeInViewport({ ratio: 1 });
    });

    await test.step("긴 제안의 주소와 끝 글, 거두기 단추가 가로로 잘리지 않는다", async () => {
      const proposal = page
        .getByTestId("own-proposal")
        .filter({ hasText: ending });
      // 펼친 줄은 넘친 내용을 잘라 문서 폭이 늘지 않으므로 줄 안의 폭도 본다.
      const row = page
        .getByRole("region", { name: "사이트", exact: true })
        .getByRole("listitem")
        .filter({ has: proposal });
      const overflow = await row.evaluate(
        (element) => element.scrollWidth - element.clientWidth,
      );
      expect(overflow).toBeLessThanOrEqual(0);
      await expectNoHorizontalOverflow(page);
      for (const part of [
        proposal.getByText(address, { exact: true }),
        proposal.getByText(ending, { exact: true }),
        proposal.getByRole("button", { name: "거두기" }),
      ]) {
        await part.scrollIntoViewIfNeeded();
        await expect(part).toBeInViewport({ ratio: 1 });
      }
    });
  } finally {
    if (proposalId)
      await page.request.delete(`/api/task-knowledge/proposals/${proposalId}`);
    for (const id of ids)
      await page.request.delete(`/api/task-knowledge/${id}`);
  }
});

test("작업 지식 본문은 제목과 목록과 굵은 글씨로 보이고 옛 줄바꿈은 남는다 @both", async ({
  page,
}, testInfo) => {
  const { conversationId } = await createConversation(page, "요령 모양");
  const suffix = `${testInfo.project.name}-${testInfo.repeatEachIndex}`;
  const title = `요령 모양 ${suffix}`;
  const content = "## 신청\n\n- 포털\n- 근태\n\n**마감**\n\n첫째 줄\n둘째 줄";
  const id = await seedTaskKnowledge(
    TEST_EMAIL,
    conversationId,
    title,
    content,
  );
  try {
    await page.goto("/memory?knowledge");
    const item = page.getByRole("listitem").filter({
      has: page.getByRole("button", { name: title, exact: true }),
    });
    await item.getByRole("button", { name: title, exact: true }).click();
    const body = item.getByTestId("knowledge-body");
    await expect(
      body.getByRole("heading", { name: "신청", exact: true }),
    ).toBeVisible();
    await expect(body.getByText("## 신청")).toHaveCount(0);
    await expect(
      body.getByRole("listitem").filter({ hasText: "포털" }),
    ).toBeVisible();
    await expect(
      body.getByRole("listitem").filter({ hasText: "근태" }),
    ).toBeVisible();
    await expect(body.locator("strong", { hasText: "마감" })).toBeVisible();
    await expect(body.getByText("**마감**")).toHaveCount(0);
    expect(await body.innerText()).toMatch(/첫째 줄\n둘째 줄/);

    await item.getByRole("button", { name: "고치기" }).click();
    await item.getByRole("textbox", { name: "요령 내용" }).fill("고친 요령");
    await clickAndWaitForResponse(
      page,
      item.getByRole("button", { name: "저장" }),
      "PATCH",
      new RegExp(`^/api/task-knowledge/${id}$`),
    );
    await expect(body.getByText("고친 요령")).toBeVisible();
    await item.getByRole("button", { name: "이력 보기" }).click();
    await item.getByText(/버전 1/).click();
    await expect(item.getByText("## 신청")).toBeVisible();
    await expectNoHorizontalOverflow(page);
  } finally {
    await page.request.delete(`/api/task-knowledge/${id}`);
  }
});
