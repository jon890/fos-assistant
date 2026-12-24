import { expect, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import { clickAndWaitForResponse, seedTaskKnowledge } from "./helpers.ts";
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

  await test.step("지식 문서를 고친 줄은 본문 없이 한 줄과 기억에서 보기 링크, 되돌리기만 보인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await open(page, "기억 기록 검사 지식 고침", [
      capture(0, {
        kind: "UPDATED",
        document: true,
        title: "아침 브리핑 편성표",
        content: "## 평일\n- 일정을 먼저 알린다",
      }),
    ]);

    const row = page.getByTestId("memory-capture");
    await expect(row).toContainText("지식을 고쳤어요: 아침 브리핑 편성표");
    await expect(page.getByTestId("memory-capture-content")).toHaveCount(0);
    await expect(row).not.toContainText("일정을 먼저 알린다");
    await expect(page.getByTestId("memory-capture-edit")).toHaveCount(0);
    await expect(page.getByTestId("memory-capture-undo")).toBeVisible();
    const link = page.getByTestId("memory-capture-open");
    await expect(link).toHaveText("기억에서 보기");
    await expect(link).toHaveAttribute("href", "/memory?memory=101");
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

test("겹치는 개인 요령을 후보에서 열고 그대로 두거나 다른 요령과 합친다", async ({
  page,
}) => {
  const ids: number[] = [];
  const entries = [
    ["검색", "search", "검색 메뉴를 연다."],
    ["상세", "details", "상세 메뉴를 연다."],
    ["저장", "save", "저장 메뉴를 연다."],
    ["이력", "history", "이력 메뉴를 연다."],
  ] as const;
  try {
    for (const [title, section, content] of entries) {
      const { conversationId } = await createConversation(
        page,
        `요령 정리 ${title}`,
      );
      ids.push(
        await seedTaskKnowledge(TEST_EMAIL, conversationId, title, content, {
          site: "example-org",
          section,
        }),
      );
    }
    await page.goto("/memory?knowledge");
    const candidates = page.getByRole("region", {
      name: "정리 후보",
      exact: true,
    });
    const keep = candidates.getByRole("button", { name: "검색", exact: true });
    await keep.click();
    const kept = await clickAndWaitForResponse(
      page,
      page.getByRole("button", { name: "그대로 두기" }),
      "POST",
      new RegExp(`^/api/task-knowledge/${ids[0]}/review$`),
    );
    expect(kept.status()).toBe(204);
    await expect(keep).toHaveCount(0);

    await candidates.getByRole("button", { name: "상세", exact: true }).click();
    await page.getByRole("button", { name: "다른 요령과 합치기" }).click();
    await page
      .getByRole("combobox", { name: "합친 본문을 남길 요령" })
      .selectOption(String(ids[2]));
    const content = "상세 화면에서 저장 메뉴를 연다.";
    await page.getByRole("textbox", { name: "합쳐서 남길 내용" }).fill(content);
    const merged = await clickAndWaitForResponse(
      page,
      page.getByRole("button", { name: "합치고 이 요령 보관" }),
      "POST",
      new RegExp(`^/api/task-knowledge/${ids[1]}/review$`),
    );
    expect(merged.status()).toBe(204);
    const archived = page.locator(`#task-knowledge-${ids[1]}`);
    await expect(archived.getByText("보관됨", { exact: true })).toBeVisible();
    await expect(
      candidates.getByRole("button", { name: "상세", exact: true }),
    ).toHaveCount(0);
    const target = page.locator(`#task-knowledge-${ids[2]}`);
    await target.getByRole("button", { name: "저장", exact: true }).click();
    await expect(target.getByText(content, { exact: true })).toBeVisible();
  } finally {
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
