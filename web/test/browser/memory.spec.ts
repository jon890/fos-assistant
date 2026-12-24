import type { Page } from "../../node_modules/@playwright/test/index.js";
import { expect, setSession, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import { clickAndWaitForResponse } from "./helpers.ts";
import {
  cleanupMemories,
  confirmDelete,
  createDocument,
  createMemory,
  expectNoHorizontalOverflow,
  memoryRow,
  openRow,
  reloadMemoryListBySaving,
} from "./memory-page.ts";

type StubMemory = Record<string, unknown> & {
  id: number;
  title: string;
  status: string;
};

function stub(
  id: number,
  title: string,
  overrides: Record<string, unknown> = {},
): StubMemory {
  return {
    id,
    scope: "USER",
    ownerUserId: 1,
    title,
    content: `${title} 내용`,
    alwaysInject: false,
    status: "ACCEPTED",
    revision: 1,
    proposedByExecutionId: null,
    sourceAgentName: null,
    sourceAgentDeleted: false,
    omittedFromContext: false,
    createdAt: "2026-10-01T00:00:00Z",
    updatedAt: "2026-10-01T00:00:00Z",
    ...overrides,
  };
}

/** 화면의 기억 목록 요청을 가짜 목록으로 바꾸고 다시 읽게 한다. 서버가 그린 첫 목록은 바꿀 수 없다. */
async function showStubMemories(page: Page, list: () => unknown[]) {
  await page.route("**/api/memories", async (route) =>
    route.request().method() === "GET"
      ? route.fulfill({ json: list() })
      : route.fallback(),
  );
  const title = `목록 준비 ${Date.now()} ${Math.random()}`;
  const { id } = await createMemory(page, {
    scope: "USER",
    title,
    content: "목록 다시 읽기 검사",
  });
  try {
    await page.goto("/memory");
    await reloadMemoryListBySaving(page, title);
  } finally {
    await page.request.delete(`/api/memories/${id}`);
  }
}

test("새 기억 양식과 문서 읽기 토큰 절은 없다 @both", async ({ page }) => {
  await page.goto("/memory");
  await expect(
    page.getByRole("heading", { name: "기억", exact: true }),
  ).toBeVisible();
  await expect(page.getByRole("heading", { name: "새 기억" })).toHaveCount(0);
  await expect(page.getByRole("heading", { name: "새 문서" })).toHaveCount(0);
  await expect(page.getByText("문서 읽기 토큰", { exact: true })).toHaveCount(
    0,
  );
  await expect(
    page.getByRole("heading", { name: "기존 기록 가져오기" }),
  ).toHaveCount(0);
});

test("목록에서 기억을 눌러 열고 고치고 지운다 @both", async ({
  page,
}, testInfo) => {
  const title = `음식 선호 ${testInfo.project.name} ${Date.now()}`;
  try {
    await createMemory(page, {
      scope: "USER",
      title,
      content: "국수는 맵지 않게 먹는다",
    });
    await page.goto("/memory");

    const row = memoryRow(page, title);
    await expect(row).toBeVisible();
    await expect(row.getByRole("button", { name: title })).toHaveAttribute(
      "aria-expanded",
      "false",
    );

    await openRow(page, title);
    await expect(row.getByText("나에 대해", { exact: true })).toBeVisible();
    await expect(row.getByTestId("memory-source")).toHaveText("직접 남김");
    await expect(
      row.getByText("국수는 맵지 않게 먹는다", { exact: true }),
    ).toBeVisible();
    await expectNoHorizontalOverflow(page);

    await row.getByRole("button", { name: "고치기" }).click();
    // 자동 보관 허락은 없어졌다. 정비 규칙에 걸린 기억은 정비 작업이 바로 보관한다(기억 저장 기준 스펙 REQ7)
    await expect(row.getByLabel("자동 보관 허락")).toHaveCount(0);
    await row.getByLabel("내용").fill("국수는 맵지 않게 먹는다.");
    await row.getByLabel("답을 만들 때 항상 함께 넣기").check();
    await row.getByRole("button", { name: "저장" }).click();
    await expect(
      row.getByText("국수는 맵지 않게 먹는다.", { exact: true }),
    ).toBeVisible();
    await expect(row.getByText("답을 만들 때 항상 함께 넣음")).toBeVisible();

    await row.getByRole("button", { name: "지우기" }).click();
    const dialog = page.getByRole("alertdialog");
    await expect(dialog.getByText("이 기억을 지울까요?")).toBeVisible();
    await dialog.getByRole("button", { name: "취소" }).click();
    await expect(page.getByRole("alertdialog")).toHaveCount(0);
    await expect(row).toBeVisible();

    await confirmDelete(page, title);
    await expect(memoryRow(page, title)).toHaveCount(0);
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("카드를 누르면 제자리에서 열리고 앞서 펼친 카드는 접힌다 @both", async ({
  page,
}) => {
  await showStubMemories(page, () => [
    stub(930, "첫째 기억"),
    stub(931, "둘째 기억"),
  ]);
  await openRow(page, "첫째 기억");
  await expect(page.getByText("첫째 기억 내용")).toBeVisible();
  await openRow(page, "둘째 기억");
  await expect(page.getByText("둘째 기억 내용")).toBeVisible();
  await expect(page.getByText("첫째 기억 내용")).toHaveCount(0);
});

test("MEMBER 역할은 그룹 기억을 열어도 고치기와 지우기를 보지 않는다", async ({
  context,
  page,
  isolatedMember,
}, testInfo) => {
  const title = `MEMBER 편집 금지 ${testInfo.project.name} ${Date.now()}`;
  try {
    await createMemory(page, {
      scope: "GROUP",
      title,
      content: "그룹만 아는 내용",
    });
    await setSession(context, isolatedMember);
    // 화면의 병렬 조회보다 먼저 사용자를 준비하고 이 시험에서 쓸 권한을 확인한다.
    const me = await page.request.get("/api/me");
    expect(me.ok()).toBeTruthy();
    expect((await me.json()).role).toBe("MEMBER");
    await page.goto("/memory");
    const row = memoryRow(page, title);
    await openRow(page, title);
    await expect(row.getByText("그룹", { exact: true })).toBeVisible();
    await expect(row.getByText("그룹만 아는 내용")).toBeVisible();
    await expect(row.getByRole("button", { name: "고치기" })).toHaveCount(0);
    await expect(row.getByRole("button", { name: "지우기" })).toHaveCount(0);
  } finally {
    await setSession(context, { email: TEST_EMAIL, name: "브라우저 테스트" });
    await cleanupMemories(page, [title]);
  }
});

test("에이전트가 남긴 기억에 남긴 에이전트를 보이고 따로 모아 본다 @both", async ({
  page,
}) => {
  await showStubMemories(page, () => [
    stub(940, "보이는 에이전트 기억", {
      proposedByExecutionId: 11,
      sourceAgentName: "가족 비서",
    }),
    stub(941, "모르는 에이전트 기억", { proposedByExecutionId: 12 }),
    stub(942, "지운 에이전트 기억", {
      proposedByExecutionId: 13,
      sourceAgentDeleted: true,
    }),
    stub(943, "직접 남긴 기억", { scope: "GROUP" }),
  ]);
  await openRow(page, "보이는 에이전트 기억");
  await expect(
    memoryRow(page, "보이는 에이전트 기억").getByTestId("memory-source"),
  ).toHaveText("가족 비서가 남김");
  await openRow(page, "모르는 에이전트 기억");
  await expect(
    memoryRow(page, "모르는 에이전트 기억").getByTestId("memory-source"),
  ).toHaveText("에이전트가 남김");
  await openRow(page, "지운 에이전트 기억");
  await expect(
    memoryRow(page, "지운 에이전트 기억").getByTestId("memory-source"),
  ).toHaveText("지운 에이전트가 남김");
  await openRow(page, "직접 남긴 기억");
  await expect(
    memoryRow(page, "직접 남긴 기억").getByTestId("memory-source"),
  ).toHaveText("직접 남김");

  await page
    .getByRole("combobox", { name: "기억 거르기" })
    .selectOption("AGENT");
  await expect(memoryRow(page, "보이는 에이전트 기억")).toBeVisible();
  await expect(memoryRow(page, "직접 남긴 기억")).toHaveCount(0);

  await page
    .getByRole("combobox", { name: "기억 거르기" })
    .selectOption("GROUP");
  await expect(memoryRow(page, "직접 남긴 기억")).toBeVisible();
  await expect(memoryRow(page, "보이는 에이전트 기억")).toHaveCount(0);
  await expectNoHorizontalOverflow(page);
});

test("출처 표시를 줄에 보이고 펼치면 열 수 있는 대화에만 링크를 단다 @both", async ({
  page,
}, testInfo) => {
  // 긴 출처 문구가 가장 좁은 폰 폭에서도 줄을 넘지 않는지 본다. mobile 프로젝트 폭은 390 이다
  if (testInfo.project.name === "mobile") {
    await page.setViewportSize({ width: 360, height: 800 });
  }
  await showStubMemories(page, () => [
    stub(950, "바깥 글에서 온 기억", {
      provenance: [
        {
          kind: "EXTERNAL",
          at: "2026-10-01T00:00:00Z",
          conversationId: "0b6f2d1e-5a4c-4f7e-9d3b-2c1a0e9f8d7c",
          executionId: null,
        },
        {
          kind: "UNATTENDED",
          at: "2026-10-01T00:01:00Z",
          conversationId: null,
          executionId: 77,
        },
        {
          kind: "EXTERNAL",
          at: "2026-10-01T00:02:00Z",
          conversationId: null,
          executionId: null,
        },
      ],
    }),
    stub(951, "직접 말한 기억"),
  ]);
  const marked = memoryRow(page, "바깥 글에서 온 기억");
  await expect(marked.getByTestId("memory-provenance-kind")).toHaveText([
    "메일이나 웹을 읽은 대화에서 기억함",
    "사람이 묻지 않은 실행에서 기억함",
  ]);
  await expect(
    memoryRow(page, "직접 말한 기억").getByTestId("memory-provenance-kind"),
  ).toHaveCount(0);

  await openRow(page, "바깥 글에서 온 기억");
  const marks = marked.getByTestId("memory-provenance");
  await expect(marks).toHaveCount(3);
  await expect(
    marks.nth(0).getByRole("link", { name: "대화 보기" }),
  ).toHaveAttribute("href", "/chat/0b6f2d1e-5a4c-4f7e-9d3b-2c1a0e9f8d7c");
  await expect(
    marks.nth(1).getByRole("link", { name: "실행 기록 보기" }),
  ).toHaveAttribute("href", "/executions/77");
  await expect(marks.nth(2).getByRole("link")).toHaveCount(0);
  await expectNoHorizontalOverflow(page);
});

test("남은 제안이 와도 검토할 기억 절과 머리의 미처리 수, 받아들이기 단추가 없다", async ({
  page,
}) => {
  // 받아들이기와 거절은 없어졌고 남은 제안은 하루 정리가 처리한다(기억 저장 기준 스펙 REQ2)
  await showStubMemories(page, () => [
    stub(910, "남은 제안", { status: "PROPOSED", proposedByExecutionId: 21 }),
    stub(911, "알고 있는 기억"),
  ]);
  await expect(memoryRow(page, "알고 있는 기억")).toBeVisible();
  await expect(page.getByRole("heading", { name: "검토할 기억" })).toHaveCount(
    0,
  );
  await expect(page.getByTestId("memory-proposal-count")).toHaveCount(0);
  await expect(page.getByRole("button", { name: "받아들이기" })).toHaveCount(0);
});

test("옛 자동 보관 허락 값이 와도 정비 후보 절과 자동 보관 허락 표시가 없다", async ({
  page,
}) => {
  // 정비 후보 확인은 없어졌고 규칙에 걸린 기억은 바로 보관된다(기억 저장 기준 스펙 REQ7)
  await showStubMemories(page, () => [
    stub(912, "옛 표시가 있던 기억", { archivable: true }),
  ]);
  await expect(memoryRow(page, "옛 표시가 있던 기억")).toBeVisible();
  await expect(page.getByRole("heading", { name: "정비 후보" })).toHaveCount(0);
  await expect(page.getByText("자동 보관 허락")).toHaveCount(0);
});

test("기억을 고치지 못하면 닫지 않고 오류를 보인다", async ({ page }) => {
  await showStubMemories(page, () => [stub(950, "실패할 기억")]);
  await page.route("**/api/memories/950", async (route) =>
    route.fulfill({ status: 500 }),
  );
  await openRow(page, "실패할 기억");
  const row = memoryRow(page, "실패할 기억");
  await row.getByRole("button", { name: "고치기" }).click();
  await row.getByLabel("내용").fill("바뀐 내용");
  await row.getByRole("button", { name: "저장" }).click();
  await expect(row.getByRole("alert")).toHaveText("기억을 고치지 못했어요.");
  await expect(row.getByLabel("내용")).toBeVisible();
});

test("화면을 연 뒤 기억이 바뀌면 옛 화면의 저장을 거절하고 취소하면 최신 본문을 보인다", async ({
  page,
}, testInfo) => {
  const title = `옛 화면 ${testInfo.project.name} ${Date.now()}`;
  try {
    const { id } = await createMemory(page, {
      scope: "USER",
      title,
      content: "처음 내용",
    });
    await page.goto("/memory");
    await openRow(page, title);
    const row = memoryRow(page, title);
    await row.getByRole("button", { name: "고치기" }).click();
    const changed = await page.request.patch(`/api/memories/${id}`, {
      data: {
        content: "비서가 고친 내용",
        alwaysInject: false,
        expectedRevision: 1,
      },
    });
    expect(changed.ok()).toBeTruthy();

    await row.getByLabel("답을 만들 때 항상 함께 넣기").check();
    await row.getByRole("button", { name: "저장" }).click();
    await expect(row.getByRole("alert")).toHaveText(
      "그사이 기억이 바뀌었어요. 쓰던 글을 복사하고 취소를 누르면 최신 내용이 보여요.",
    );
    await expect(row.getByLabel("내용")).toHaveValue("처음 내용");

    await row.getByRole("button", { name: "취소" }).click();
    await expect(
      row.getByText("비서가 고친 내용", { exact: true }),
    ).toBeVisible();
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("저장한 뒤 목록을 다시 읽지 못하면 안내를 보인다", async ({
  page,
}, testInfo) => {
  const title = `다시 읽기 실패 ${testInfo.project.name} ${Date.now()}`;
  try {
    await createMemory(page, { scope: "USER", title, content: "처음 내용" });
    await page.goto("/memory");
    await openRow(page, title);
    const row = memoryRow(page, title);
    await page.route("**/api/memories", async (route) =>
      route.request().method() === "GET"
        ? route.fulfill({ status: 503, json: { code: "INTERNAL_ERROR" } })
        : route.fallback(),
    );
    await row.getByRole("button", { name: "고치기" }).click();
    await row.getByLabel("내용").fill("고친 내용");
    await row.getByRole("button", { name: "저장" }).click();
    await expect(row.getByRole("alert")).toHaveText(
      "목록을 다시 읽지 못했어요. 화면을 새로 고쳐 주세요.",
    );
  } finally {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    await cleanupMemories(page, [title]);
  }
});

test("문맥에 실리지 않은 항목에 표시가 보인다", async ({ page }) => {
  await showStubMemories(page, () => [
    stub(920, "너무 긴 항목", {
      content: "가".repeat(200),
      alwaysInject: true,
      omittedFromContext: true,
    }),
    stub(921, "실린 항목", { alwaysInject: true }),
  ]);
  await expect(
    memoryRow(page, "너무 긴 항목").getByTestId("memory-omitted"),
  ).toHaveText("길어서 답에 포함되지 않음");
  await expect(
    memoryRow(page, "실린 항목").getByTestId("memory-omitted"),
  ).toHaveCount(0);
});

test("한 목록에 기억과 지식 문서가 함께 보이고 보관하면 보관한 것으로 옮겼다가 되살린다 @both", async ({
  page,
}, testInfo) => {
  const suffix = `${testInfo.project.name} ${Date.now()}`;
  const title = `여행 준비 ${suffix}`;
  const documentTitle = `여행 메모 ${suffix}`;
  try {
    const { id } = await createMemory(page, {
      scope: "USER",
      title,
      content: "기차표는 미리 산다",
    });
    await createDocument(page, {
      collection: "knowledge",
      documentKey: `trip-${testInfo.project.name}-${Date.now()}`,
      title: documentTitle,
      content: "숙소는 역 근처",
    });
    await page.goto("/memory");
    const active = page.getByRole("list", { name: "기억 목록", exact: true });
    await expect(active).toContainText(title);
    await expect(active).toContainText(documentTitle);

    await openRow(page, title);
    const row = memoryRow(page, title);
    await clickAndWaitForResponse(
      page,
      row.getByRole("button", { name: "보관", exact: true }),
      "POST",
      new RegExp(`^/api/memories/${id}/archive$`),
    );
    const archived = page.getByRole("list", { name: "보관한 목록" });
    await expect(archived).toContainText(title);
    await expect(active).not.toContainText(title);

    await openRow(page, title);
    await expect(row.getByText("보관해서 답에 넣지 않음")).toBeVisible();
    await clickAndWaitForResponse(
      page,
      row.getByRole("button", { name: "되살리기", exact: true }),
      "POST",
      new RegExp(`^/api/memories/${id}/restore$`),
    );
    await expect(active).toContainText(title);
    await expectNoHorizontalOverflow(page);
  } finally {
    await cleanupMemories(page, [title, documentTitle]);
  }
});

test("이력 보기는 고치기 전 값을 보이고 접으면 숨긴다 @both", async ({
  page,
}, testInfo) => {
  const title = `운동 습관 ${testInfo.project.name} ${Date.now()}`;
  try {
    await createMemory(page, {
      scope: "USER",
      title,
      content: "아침에 달린다",
    });
    await page.goto("/memory");
    await openRow(page, title);
    const row = memoryRow(page, title);
    await row.getByRole("button", { name: "고치기" }).click();
    await row.getByLabel("내용").fill("저녁에 달린다");
    await row.getByRole("button", { name: "저장" }).click();
    await expect(row.getByText("저녁에 달린다", { exact: true })).toBeVisible();
    // 처음 저장한 때와 마지막으로 고친 때를 함께 보인다(스펙 REQ9).
    await expect(row.getByTestId("memory-created-at")).toContainText(
      "에 처음 저장",
    );
    await expect(row.getByTestId("memory-updated-at")).toContainText("에 바뀜");

    await row.getByRole("button", { name: "이력 보기" }).click();
    const revisions = row.getByTestId("memory-revision");
    await expect(revisions).toHaveCount(1);
    await expect(revisions.first()).toContainText("고치기 전");
    await expect(revisions.first()).toContainText("아침에 달린다");
    await row.getByRole("button", { name: "이력 접기" }).click();
    await expect(revisions).toHaveCount(0);
  } finally {
    await cleanupMemories(page, [title]);
  }
});

test("지운 버전의 이력은 값 없이 지움과 날짜만 보인다", async ({ page }) => {
  // 대화에서 지워 확정된 버전은 서버가 값을 주지 않는다.
  await showStubMemories(page, () => [stub(960, "지운 적 있는 기억")]);
  await page.route("**/api/memories/960/revisions", async (route) =>
    route.fulfill({
      json: [
        {
          revision: 1,
          changedAt: "2026-10-01T00:00:00Z",
          reason: "FORGOTTEN",
          title: null,
          summary: null,
          content: null,
          erased: true,
          erasedAt: "2026-10-02T00:00:00Z",
        },
      ],
    }),
  );
  await openRow(page, "지운 적 있는 기억");
  const row = memoryRow(page, "지운 적 있는 기억");
  await row.getByRole("button", { name: "이력 보기" }).click();
  const erased = row.getByTestId("memory-revision");
  await expect(erased).toHaveCount(1);
  await expect(erased.first()).toContainText("지움");
  await expect(erased.first()).toContainText("2026년 10월 2일");
  await expect(erased.first()).not.toContainText("지우기 전");
});

test("합친 문서는 n개를 합쳤어요 줄에서 합치기를 되돌리고 목록을 다시 읽는다", async ({
  page,
}) => {
  let merged = true;
  await showStubMemories(page, () => [
    stub(970, "합친 기억", {
      kind: "TOPIC",
      state: "ACTIVE",
      merge: merged
        ? { captureId: 4501, count: 2, undoableUntil: "2026-10-02T00:00:00Z" }
        : null,
    }),
  ]);
  let undone = 0;
  await page.route("**/api/memory-captures/4501/undo", async (route) => {
    undone += 1;
    merged = false;
    await route.fulfill({ status: 204 });
  });
  const row = memoryRow(page, "합친 기억");
  await expect(row.getByText("합친 문서", { exact: true })).toBeVisible();
  await openRow(page, "합친 기억");
  await expect(row.getByTestId("memory-merge")).toContainText("2개를 합쳤어요");
  await row.getByRole("button", { name: "합치기 되돌리기" }).click();
  await expect(row.getByTestId("memory-merge")).toHaveCount(0);
  expect(undone).toBe(1);
});

test("합친 뒤 고친 문서의 합치기 되돌리기는 거절 안내를 보인다", async ({
  page,
}) => {
  await showStubMemories(page, () => [
    stub(971, "고친 합친 기억", {
      merge: {
        captureId: 4502,
        count: 1,
        undoableUntil: "2026-10-02T00:00:00Z",
      },
    }),
  ]);
  await page.route("**/api/memory-captures/4502/undo", async (route) =>
    route.fulfill({
      status: 409,
      json: { code: "MEMORY_REVISION_CONFLICT", message: "conflict" },
    }),
  );
  await openRow(page, "고친 합친 기억");
  const row = memoryRow(page, "고친 합친 기억");
  await row.getByRole("button", { name: "합치기 되돌리기" }).click();
  await expect(row.getByRole("alert")).toContainText("이제는 되돌릴 수 없어요");
});

test("출처별 지우기는 그 표시가 있을 때만 단추를 보이고, 이어서 지운 줄까지 되돌리기로 함께 돌린다 @both", async ({
  page,
}, testInfo) => {
  // 긴 단추 문구가 가장 좁은 폰 폭에서도 줄을 넘지 않는지 본다. mobile 프로젝트 폭은 390 이다
  if (testInfo.project.name === "mobile") {
    await page.setViewportSize({ width: 360, height: 800 });
  }
  const mark = (kind: string) => [
    {
      kind,
      at: "2026-10-01T00:00:00Z",
      conversationId: null,
      executionId: null,
    },
  ];
  const forgotten = new Set<number>();
  await showStubMemories(page, () =>
    [
      stub(980, "웹에서 알게 된 기억", { provenance: mark("EXTERNAL") }),
      stub(982, "알아서 남긴 기억", { provenance: mark("UNATTENDED") }),
      stub(981, "직접 말한 기억"),
    ].filter((row) => !forgotten.has(row.id)),
  );
  const forgetBodies: unknown[] = [];
  const undoBodies: unknown[] = [];
  // 서버가 갖는 되돌릴 목록을 흉내 낸다. 지울 때 더하고 되돌리면 비운다.
  await page.route("**/api/memories/forget-by-provenance", async (route) => {
    if (route.request().method() === "GET")
      return route.fulfill({
        json: { ids: [...forgotten], count: forgotten.size },
      });
    const body = route.request().postDataJSON() as { kind: string };
    forgetBodies.push(body);
    const id = body.kind === "EXTERNAL" ? 980 : 982;
    forgotten.add(id);
    await route.fulfill({ json: { ids: [id], count: 1 } });
  });
  await page.route(
    "**/api/memories/forget-by-provenance/undo",
    async (route) => {
      undoBodies.push(route.request().postDataJSON());
      const ids = [...forgotten];
      forgotten.clear();
      await route.fulfill({ json: { ids, count: ids.length } });
    },
  );

  const section = page.getByRole("region", { name: "출처별로 지우기" });
  await expect(
    section.getByRole("button", { name: "메일이나 웹에서 기억한 것 지우기" }),
  ).toBeVisible();
  await expectNoHorizontalOverflow(page);

  await section
    .getByRole("button", { name: "메일이나 웹에서 기억한 것 지우기" })
    .click();
  const dialog = page.getByRole("alertdialog");
  await expect(dialog).toContainText("작업 지식도 함께 지워요");
  await expect(dialog).toContainText("24시간 안에는");
  await dialog.getByRole("button", { name: "지우기" }).click();
  await expect(section).toContainText("1개를 지웠어요");
  await expect(memoryRow(page, "웹에서 알게 된 기억")).toHaveCount(0);
  // 바깥 글 표시가 있는 줄이 없어지면 그 단추도 사라진다.
  await expect(
    section.getByRole("button", { name: "메일이나 웹에서 기억한 것 지우기" }),
  ).toHaveCount(0);

  await section
    .getByRole("button", { name: "사람이 묻지 않은 실행에서 기억한 것 지우기" })
    .click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: "지우기" })
    .click();
  await expect(section).toContainText("2개를 지웠어요");
  expect(forgetBodies).toEqual([{ kind: "EXTERNAL" }, { kind: "UNATTENDED" }]);

  await section.getByRole("button", { name: "되돌리기", exact: true }).click();
  await expect(section).toContainText("되돌렸어요");
  await expect(memoryRow(page, "웹에서 알게 된 기억")).toBeVisible();
  await expect(memoryRow(page, "알아서 남긴 기억")).toBeVisible();
  expect(undoBodies).toEqual([{ ids: [980, 982] }]);
  await expectNoHorizontalOverflow(page);
});

test("출처별 지우기가 실패하면 목록을 그대로 두고 안내를 보인다", async ({
  page,
}) => {
  await showStubMemories(page, () => [
    stub(985, "웹에서 알게 된 기억", {
      provenance: [
        {
          kind: "EXTERNAL",
          at: "2026-10-01T00:00:00Z",
          conversationId: null,
          executionId: null,
        },
      ],
    }),
  ]);
  await page.route("**/api/memories/forget-by-provenance", async (route) =>
    route.request().method() === "POST"
      ? route.fulfill({ status: 500 })
      : route.fallback(),
  );
  const section = page.getByRole("region", { name: "출처별로 지우기" });
  await section
    .getByRole("button", { name: "메일이나 웹에서 기억한 것 지우기" })
    .click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: "지우기" })
    .click();
  await expect(section.getByRole("alert")).toBeVisible();
  await expect(section).not.toContainText("개를 지웠어요");
  await expect(memoryRow(page, "웹에서 알게 된 기억")).toBeVisible();
});

test("출처별 지우기를 되돌렸는데 서버가 하나도 되돌리지 않으면 되돌릴 수 없다고 알린다", async ({
  page,
}) => {
  let forgotten = false;
  await showStubMemories(page, () =>
    forgotten
      ? []
      : [
          stub(986, "웹에서 알게 된 기억", {
            provenance: [
              {
                kind: "EXTERNAL",
                at: "2026-10-01T00:00:00Z",
                conversationId: null,
                executionId: null,
              },
            ],
          }),
        ],
  );
  await page.route("**/api/memories/forget-by-provenance", async (route) => {
    if (route.request().method() === "GET")
      return route.fulfill({ json: { ids: [986], count: 1 } });
    forgotten = true;
    await route.fulfill({ json: { ids: [986], count: 1 } });
  });
  // 그사이 24시간이 지나 확정돼 서버가 아무것도 되돌리지 않는다.
  await page.route("**/api/memories/forget-by-provenance/undo", async (route) =>
    route.fulfill({ json: { ids: [], count: 0 } }),
  );
  const section = page.getByRole("region", { name: "출처별로 지우기" });
  await section
    .getByRole("button", { name: "메일이나 웹에서 기억한 것 지우기" })
    .click();
  await page
    .getByRole("alertdialog")
    .getByRole("button", { name: "지우기" })
    .click();
  await expect(section).toContainText("1개를 지웠어요");
  await section.getByRole("button", { name: "되돌리기", exact: true }).click();
  await expect(section.getByRole("alert")).toContainText(
    "이제는 되돌릴 수 없어요",
  );
  await expect(section).not.toContainText("되돌렸어요");
});

test("memory 주소 값이 가리키는 기억을 펼치고 화면에 보인다 @both", async ({
  page,
}) => {
  const titles: string[] = [];
  let target = 0;
  // 목표 줄이 처음 화면 밖에 있도록 새 기억을 위쪽에 쌓는다.
  const stamp = `${Date.now()} ${Math.random()}`;
  const first = `열기 대상 ${stamp}`;
  target = (
    await createMemory(page, {
      scope: "USER",
      title: first,
      content: "주소로 열린 본문",
    })
  ).id;
  titles.push(first);
  for (let index = 0; index < 12; index += 1) {
    const title = `열기 채움 ${index} ${stamp}`;
    await createMemory(page, { scope: "USER", title, content: "채움" });
    titles.push(title);
  }
  try {
    await page.goto(`/memory?memory=${target}`);
    const row = memoryRow(page, first);
    await expect(row.getByRole("button", { name: first })).toHaveAttribute(
      "aria-expanded",
      "true",
    );
    await expect(row).toContainText("주소로 열린 본문");
    await expect(row).toBeInViewport();
  } finally {
    await cleanupMemories(page, titles);
  }
});

test("프로필로 옮기는 중인 기억은 표시를 달고 누르면 내 프로필의 그 칸 확인으로 간다", async ({
  page,
}) => {
  // 사용자 프로필 스펙 REQ7, DECISION33, DECISION35 와 설계의 「기억 화면 표시」. 가림은 처음 나누기(모델 실행)가 만들어 목록을 대역한다.
  await showStubMemories(page, () => [
    stub(960, "호칭만 있는 기억", {
      profileMoving: { fields: ["name"], whole: true },
    }),
    stub(961, "호칭과 음식이 섞인 기억", {
      profileMoving: { fields: ["name"], whole: false },
    }),
    stub(962, "나누지 못한 기억", {
      profileMoving: { fields: [], whole: true },
    }),
    stub(963, "평범한 기억", { profileMoving: null }),
  ]);

  await expect(
    memoryRow(page, "호칭만 있는 기억").getByRole("link", {
      name: "프로필로 옮기는 중, 비서에게 넣지 않음",
    }),
  ).toHaveAttribute("href", "/settings/profile?confirm=name");
  await expect(
    memoryRow(page, "호칭과 음식이 섞인 기억").getByRole("link", {
      name: "호칭은 프로필로 옮기는 중",
    }),
  ).toBeVisible();
  // 나누지 못한 기억은 고칠 칸을 몰라 링크 없이 알리기만 한다.
  const unsplit = memoryRow(page, "나누지 못한 기억");
  await expect(
    unsplit.getByText(
      "프로필로 옮기지 못해 비서에게 넣지 않음, 고치면 다시 나눔",
    ),
  ).toBeVisible();
  await expect(unsplit.getByRole("link")).toHaveCount(0);
  await expect(
    memoryRow(page, "평범한 기억").getByText(/프로필로 옮기/),
  ).toHaveCount(0);

  await memoryRow(page, "호칭과 음식이 섞인 기억")
    .getByRole("link", { name: "호칭은 프로필로 옮기는 중" })
    .click();
  await expect(page).toHaveURL(/\/settings\/profile\?confirm=name$/);
  await expect(
    page.getByRole("heading", { name: "내 프로필", level: 1 }),
  ).toBeVisible();
});

/** 넓은 화면의 영역 목록과 모바일의 하단 선택 창에서 같은 영역을 고른다. */
async function areaOptions(page: Page) {
  const trigger = page.getByRole("button", { name: /^영역 선택,/ });
  if (await trigger.isVisible()) {
    await trigger.click();
    return page.getByRole("dialog", { name: "영역 선택" });
  }
  return page.getByRole("complementary", { name: "영역" });
}

test("영역을 고르면 주소에 남고 제목과 본문 검색으로 목록을 좁힌다 @both", async ({
  page,
}) => {
  await showStubMemories(page, () => [
    stub(1010, "유약 견본", {
      collection: "craft",
      content: "가마의 온도를 기록한다.",
      summary: "도자기 시험 기록",
    }),
    stub(1011, "종이 책갈피", { collection: "craft" }),
    stub(1012, "전시 순서", {
      collection: "gallery",
      content: "가마의 온도를 기록한다.",
    }),
    stub(1013, "보관한 공예", {
      collection: "craft",
      state: "ARCHIVED",
      content: "가마의 온도를 기록한다.",
    }),
    stub(1014, "보관한 전시", {
      collection: "gallery",
      state: "ARCHIVED",
      content: "가마의 온도를 기록한다.",
    }),
    stub(1015, "보관한 도구", { collection: "craft", state: "ARCHIVED" }),
  ]);
  const pageRequests: string[] = [];
  page.on("request", (request) => {
    const url = new URL(request.url());
    if (url.pathname === "/memory") pageRequests.push(url.search);
  });
  const options = await areaOptions(page);
  await expect(
    options.getByRole("button", { name: "모든 영역 3" }),
  ).toBeVisible();
  await options.getByRole("button", { name: "craft 2" }).click();
  await expect(page).toHaveURL(/\?area=craft$/);
  await expect(memoryRow(page, "전시 순서")).toHaveCount(0);
  await expect(memoryRow(page, "보관한 전시")).toHaveCount(0);
  await expect(memoryRow(page, "보관한 도구")).toBeVisible();
  await expect(memoryRow(page, "유약 견본")).toContainText("도자기 시험 기록");
  const search = page.getByRole("searchbox", { name: "제목이나 본문 검색" });
  await search.fill("가마의 온도");
  await expect(memoryRow(page, "유약 견본")).toBeVisible();
  await expect(memoryRow(page, "종이 책갈피")).toHaveCount(0);
  await expect(memoryRow(page, "보관한 공예")).toBeVisible();
  await expect(memoryRow(page, "보관한 도구")).toHaveCount(0);
  await expect(memoryRow(page, "전시 순서")).toHaveCount(0);

  await page.goBack();
  await expect(page).toHaveURL(/\/memory$/);
  await expect(memoryRow(page, "전시 순서")).toBeVisible();
  await page.goForward();
  await expect(page).toHaveURL(/\?area=craft$/);
  await expect(memoryRow(page, "전시 순서")).toHaveCount(0);
  expect(pageRequests).toHaveLength(0);
  await page.reload();
  await expect(page).toHaveURL(/\?area=craft$/);
  await expect(
    page.getByRole("heading", { name: "craft", exact: true }),
  ).toBeVisible();
  await expectNoHorizontalOverflow(page);
});

test("종류를 바꿔 선택한 영역이 비면 영역과 주소를 유지한다 @both", async ({
  page,
}) => {
  await showStubMemories(page, () => [
    stub(1020, "종이 공예", { collection: "craft" }),
    stub(1021, "함께 기른 화분", { collection: "garden", scope: "GROUP" }),
  ]);
  await (
    await areaOptions(page)
  )
    .getByRole("button", { name: "craft 1" })
    .click();
  await page
    .getByRole("combobox", { name: "기억 거르기" })
    .selectOption("GROUP");
  await expect(page).toHaveURL(/\?area=craft$/);
  await expect(
    page.getByText("craft 영역에 표시할 기억이 없어요."),
  ).toBeVisible();
  const options = await areaOptions(page);
  await expect(
    options.getByRole("button", { name: "craft 0" }),
  ).toHaveAttribute("aria-pressed", "true");
  await expect(options.getByRole("button", { name: "garden 1" })).toBeVisible();
  if (await options.getByRole("button", { name: "닫기" }).isVisible()) {
    await expect(
      options.getByRole("button", { name: "craft 0" }),
    ).toBeFocused();
    await options.getByRole("button", { name: "닫기" }).click();
  }
  await page.getByRole("button", { name: "전체로 보기" }).click();
  await expect(page).toHaveURL(/\?area=craft$/);
  await expect(memoryRow(page, "종이 공예")).toBeVisible();
});

test("옛 연결을 누르면 조건을 풀고 모든 영역에서 합친 문서를 펼친다 @both", async ({
  page,
}) => {
  await showStubMemories(page, () => [
    stub(1030, "공예 계획", {
      collection: "craft",
      content: "재료는 [[old-supply-list]]에 정리했어요.",
      proposedByExecutionId: 11,
    }),
    stub(1031, "전시 준비물", {
      collection: "gallery",
      key: "supply-list",
      kind: "TOPIC",
      content: "종이 상자와 끈",
      merge: { captureId: 5100, count: 2, replacedKeys: ["old-supply-list"] },
    }),
  ]);
  await (
    await areaOptions(page)
  )
    .getByRole("button", { name: "craft 1" })
    .click();
  const kind = page.getByRole("combobox", { name: "기억 거르기" });
  await kind.selectOption("AGENT");
  const search = page.getByRole("searchbox", { name: "제목이나 본문 검색" });
  await search.fill("재료");
  await openRow(page, "공예 계획");

  await memoryRow(page, "공예 계획")
    .getByRole("link", { name: "전시 준비물" })
    .click();
  await expect(page).toHaveURL(/\?memory=1031&merged=1$/);
  await expect(
    page
      .getByRole("status")
      .filter({ hasText: "모든 영역에서 합친 문서를 열었어요." }),
  ).toBeVisible();
  await expect(kind).toHaveValue("ALL");
  await expect(search).toHaveValue("");
  const target = memoryRow(page, "전시 준비물");
  await expect(
    target.getByRole("button", { name: "전시 준비물" }),
  ).toHaveAttribute("aria-expanded", "true");
  await expect(
    target.getByText("종이 상자와 끈", { exact: true }),
  ).toBeVisible();
  await expect(
    (await areaOptions(page)).getByRole("button", { name: "모든 영역 2" }),
  ).toHaveAttribute("aria-pressed", "true");
});
