import { expect, test } from "./fixtures.ts";
import { startNextCondition } from "./next-condition.ts";
import type { Page, Route } from "../../node_modules/@playwright/test/index.js";

/** 대역 응답에 쓰는 UUID 다. 번호마다 다른 값을 만든다. */
const uuid = (n: number) =>
  `00000000-0000-4000-8000-${n.toString(16).padStart(12, "0")}`;

const ACTION_ID = uuid(1);
const DRAFT_ID = uuid(2);
const SNAPSHOT_ID = uuid(3);
const POLL_MS = 3000;
const JOB_ID = uuid(4);

type Json = Record<string, unknown>;

function summary(conversationId: string, overrides: Json = {}): Json {
  return {
    snapshotId: SNAPSHOT_ID,
    draftId: DRAFT_ID,
    revision: 3,
    conversationId,
    status: "PREVIEW_READY",
    stage: null,
    saveClicked: false,
    errorCode: null,
    ...overrides,
  };
}

function action(overrides: Json = {}): Json {
  return {
    actionId: ACTION_ID,
    connectorId: "naver-blog",
    toolName: "save_draft",
    title: "블로그 임시저장",
    risk: "WRITE",
    status: "PENDING",
    argsJson: JSON.stringify({ snapshotId: SNAPSHOT_ID }),
    resultText: null,
    errorCode: null,
    createdAt: "2026-10-12T00:00:00Z",
    expiresAt: "2026-10-12T01:00:00Z",
    grantAllowed: false,
    hiddenArgs: false,
    conversationGrantAllowed: false,
    contentDraft: null,
    ...overrides,
  };
}

function draftAction(
  conversationId: string,
  status: string,
  draftStatus: string,
): Json {
  return action({
    status,
    contentDraft: summary(conversationId, { status: draftStatus }),
  });
}

function job(n: number, status = "SUCCEEDED"): Json {
  return {
    snapshotId: uuid(1000 + n),
    draftId: DRAFT_ID,
    revision: n,
    actionId: uuid(2000 + n),
    jobId: uuid(3000 + n),
    status,
    stage: null,
    saveClicked: status === "SUCCEEDED",
    lastCheckedAt: "2026-10-12T00:00:00Z",
    errorCode: null,
  };
}

/** 새 대화를 만들어 그 공개 식별자를 돌려준다. */
async function createConversation(page: Page, label: string) {
  const created = await page.request.post("/api/chat", {
    data: { text: `${label} ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

/**
 * 승인 줄과 원고 job 목록, job 읽기를 대역한다.
 * 상태를 바꾸는 요청(POST)은 따로 세어 재접속과 폴링이 저장을 다시 보내지 않는지 본다.
 */
async function routeDraft(
  page: Page,
  conversationId: string,
  state: {
    actions: Json[];
    pages?: Record<string, { items: Json[]; next: string | null }>;
    jobs?: Json[];
    events?: string;
  },
) {
  const counts = { job: 0, posts: 0, cursors: [] as string[] };
  const base = `**/api/chat/conversations/${conversationId}`;
  page.on("request", (request) => {
    if (
      request.method() === "POST" &&
      /connector-actions|content-draft/.test(request.url())
    )
      counts.posts += 1;
  });
  let eventReads = 0;
  await page.route(`${base}/events`, async (route: Route) => {
    eventReads += 1;
    if (!state.events || eventReads > 1) return new Promise(() => {});
    await route.fulfill({
      status: 200,
      headers: { "Content-Type": "text/event-stream; charset=utf-8" },
      body: state.events,
    });
  });
  await page.route(`${base}/connector-actions`, (route: Route) =>
    route.fulfill({ json: state.actions }),
  );
  await page.route(`${base}/content-draft-jobs**`, (route: Route) => {
    const before = new URL(route.request().url()).searchParams.get(
      "beforeSnapshotId",
    );
    counts.cursors.push(before ?? "");
    const pageOf = state.pages?.[before ?? ""] ?? { items: [], next: null };
    return route.fulfill({
      json: { items: pageOf.items, nextBeforeSnapshotId: pageOf.next },
    });
  });
  await page.route(
    `${base}/content-drafts/${DRAFT_ID}/snapshots/${SNAPSHOT_ID}/job`,
    (route: Route) => {
      counts.job += 1;
      const queue = state.jobs ?? [];
      const next = queue.length > 1 ? queue.shift()! : queue[0];
      return route.fulfill({ json: next });
    },
  );
  return counts;
}

test.afterEach(async ({ page }) => {
  await startNextCondition(page);
});

test("원고 저장은 승인 없이 진행을 보이고 끝난 원고는 다시 저장하지 않는다 @both", async ({
  page,
}, testInfo) => {
  for (const status of ["FAILED"] as const) {
    await test.step(`처음부터 ${status} 인 원고는 대화에 그리지 않고 다시 저장하지 않는다`, async () => {
      if (testInfo.project.name !== "desktop") return;
      await startNextCondition(page);
      const conversationId = await createConversation(page, `원고 ${status}`);
      const counts = await routeDraft(page, conversationId, {
        actions: [draftAction(conversationId, status, status)],
      });
      await page.goto(`/chat/${conversationId}`);
      await expect.poll(() => counts.cursors.length).toBeGreaterThan(0);

      // 처음부터 끝나 있던 원고 카드는 대화에 쌓지 않는다.
      await expect(page.getByTestId("assistant-message")).toHaveCount(1);
      await expect(page.getByTestId("content-draft-card")).toHaveCount(0);
      expect(counts.job).toBe(0);
      expect(counts.posts).toBe(0);
    });
  }

  await test.step("재접속과 중복 승인 사건에서는 GET 만 보내고 끝난 카드를 유지한다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await startNextCondition(page);
    const conversationId = await createConversation(page, "원고 재접속");
    const event = `data: ${JSON.stringify({ type: "approval", conversationId, detail: ACTION_ID })}\n\n`;
    const counts = await routeDraft(page, conversationId, {
      actions: [draftAction(conversationId, "EXECUTING", "SAVING")],
      jobs: [{ ...job(3, "SUCCEEDED"), actionId: ACTION_ID }],
      events: event + event,
    });
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("content-draft-card");
    await expect(card).toHaveAttribute("data-status", "SUCCEEDED");
    await page.reload();
    await expect(card).toHaveAttribute("data-status", "SUCCEEDED");
    expect(counts.job).toBeGreaterThan(0);
    expect(counts.posts).toBe(0);
  });

  await test.step("원고 저장은 승인과 거절 단추 없이 준비 중과 저장 중을 보이고 끝나면 폴링을 멈춘다", async () => {
    await startNextCondition(page);
    await page.clock.install();
    const conversationId = await createConversation(page, "원고 저장");
    const counts = await routeDraft(page, conversationId, {
      actions: [draftAction(conversationId, "PENDING", "PREVIEW_READY")],
      jobs: [
        { ...job(3, "PREVIEW_READY"), actionId: ACTION_ID },
        { ...job(3, "SAVING"), actionId: ACTION_ID },
        { ...job(3, "SUCCEEDED"), actionId: ACTION_ID },
      ],
    });
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("content-draft-card");
    await expect(card.getByTestId("content-draft-revision")).toHaveText(
      "원고 3번째 버전",
    );
    await expect(card.getByTestId("content-draft-result")).toHaveText(
      "아직 임시저장을 시작하지 않았어요. 계속 이 상태라면 잠시 뒤 같은 원고를 다시 저장해 달라고 해 주세요.",
    );
    await expect(card.getByRole("button")).toHaveCount(0);
    await expect(page.getByTestId("approval-approve-all")).toHaveCount(0);

    await page.clock.runFor(POLL_MS);
    await expect(card).toHaveAttribute("data-status", "SAVING");
    await expect(card.getByRole("button")).toHaveCount(0);
    await page.clock.runFor(POLL_MS);
    await expect(card).toHaveAttribute("data-status", "SUCCEEDED");
    await expect(card.getByTestId("content-draft-result")).toHaveText(
      "임시저장했어요. 블로그의 임시저장 글에서 확인해 주세요.",
    );
    await expect(card).not.toContainText(JOB_ID);
    const jobReads = counts.job;
    await page.clock.runFor(POLL_MS * 3);
    // 막 나간 다시 읽기가 있으면 세어지도록, 같은 화면에서 뒤이어 보낸 요청이 끝난 뒤에 센다.
    await page.evaluate(async () => void (await fetch("/api/me")));
    expect(counts.job).toBe(jobReads);
    expect(counts.posts).toBe(0);
  });
});

test("확인하지 않은 원고만 대화에 남고 끝난 원고는 쌓이지 않는다", async ({
  page,
}) => {
  await test.step("확인하지 않은 UNKNOWN 원고는 접지 않고 「확인했어요」 만 보이며, 누르면 확인 요청이 가고 카드가 닫힌다", async () => {
    const conversationId = await createConversation(page, "원고 UNKNOWN");
    const state = {
      actions: [draftAction(conversationId, "UNKNOWN", "UNKNOWN")],
    };
    const counts = await routeDraft(page, conversationId, state);
    await page.route(
      `**/api/connector-actions/${ACTION_ID}/acknowledge`,
      (route: Route) => {
        state.actions = [
          {
            ...draftAction(conversationId, "UNKNOWN", "UNKNOWN"),
            acknowledgedAt: "2026-12-01T00:00:00Z",
          },
        ];
        return route.fulfill({ json: state.actions[0] });
      },
    );
    await page.goto(`/chat/${conversationId}`);

    const card = page.getByTestId("content-draft-card");
    await expect(card.getByTestId("content-draft-result")).toHaveText(
      "임시저장했는지 확인하지 못했어요. 블로그의 임시저장 글에서 직접 확인한 뒤 「확인했어요」를 눌러 주세요.",
    );
    await expect(card.getByRole("button")).toHaveText(["확인했어요"]);

    await card.getByTestId("content-draft-acknowledge").click();
    await expect(card).toHaveCount(0);
    expect(counts.posts).toBe(1);
  });

  await test.step("확인한 UNKNOWN 원고는 대화에 다시 쌓지 않는다", async () => {
    await startNextCondition(page);
    const conversationId = await createConversation(page, "원고 확인함");
    const counts = await routeDraft(page, conversationId, {
      actions: [
        {
          ...draftAction(conversationId, "UNKNOWN", "UNKNOWN"),
          acknowledgedAt: "2026-12-01T00:00:00Z",
        },
      ],
    });
    await page.goto(`/chat/${conversationId}`);
    await expect.poll(() => counts.cursors.length).toBeGreaterThan(0);

    // 끝난 저장은 「할 일」 화면의 완료한 일이 보인다(todo-screen spec DECISION1).
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect(page.getByTestId("content-draft-card")).toHaveCount(0);
  });

  await test.step("일반 승인 줄에 밀린 끝난 원고도 job 목록에서 다시 찾고 일반 묶음은 그대로다", async () => {
    await startNextCondition(page);
    const conversationId = await createConversation(page, "원고 재발견");
    // 일반 승인 줄 목록은 최근 20개만 준다. 원고 줄은 그 밖으로 밀렸다.
    const general = Array.from({ length: 20 }, (_, index) =>
      action({
        actionId: uuid(5000 + index),
        connectorId: "demo-notes",
        toolName: "write_note",
        title: "메모 쓰기",
        grantAllowed: true,
        argsJson: JSON.stringify({ title: `메모 ${index}` }),
      }),
    );
    const pending = draftAction(conversationId, "PENDING", "PREVIEW_READY");
    await routeDraft(page, conversationId, {
      // 같은 도구 이름의 원고 줄도 일반 묶음에 섞이지 않는다.
      actions: [
        ...general,
        { ...pending, toolName: "write_note", connectorId: "demo-notes" },
      ],
      pages: { "": { items: [job(1)], next: null } },
    });
    await page.goto(`/chat/${conversationId}`);

    // 기다리는 줄만 대화 흐름에 보이고 끝난 저장은 쌓지 않는다.
    const flow = page.getByTestId("message-scroll");
    const group = flow.getByTestId("approval-group");
    await expect(group).toHaveAttribute("data-count", "20");
    await group.getByTestId("approval-group-toggle").click();
    await expect(group.getByTestId("approval-approve-all")).toBeVisible();
    await expect(group.getByTestId("approval-grant")).toHaveCount(0);
    const pendingCards = flow.getByTestId("content-draft-card");
    await expect(pendingCards).toHaveCount(1);
    await expect(pendingCards).toHaveAttribute("data-status", "PREVIEW_READY");
    await expect(page.getByTestId("content-draft-card")).toHaveCount(1);
  });

  await test.step("끝난 원고 job 만 있으면 대화에 쌓지 않고 이전 페이지를 읽지 않으며 같은 actionId 는 한 장만 센다", async () => {
    await startNextCondition(page);
    const conversationId = await createConversation(page, "원고 다음 페이지");
    const recent = Array.from({ length: 20 }, (_, index) => job(21 - index));
    const cursor = String(recent[19].snapshotId);
    const counts = await routeDraft(page, conversationId, {
      // 승인 줄 목록에 있는 원고는 job 목록에 다시 나와도 한 장이다.
      actions: [
        action({
          actionId: recent[0].actionId,
          status: "SUCCEEDED",
          contentDraft: {
            ...summary(conversationId),
            ...recent[0],
            status: "SUCCEEDED",
          },
        }),
      ],
      pages: {
        "": { items: recent, next: cursor },
        [cursor]: { items: [recent[5], job(1)], next: null },
      },
    });
    await page.goto(`/chat/${conversationId}`);
    await expect.poll(() => counts.cursors.length).toBeGreaterThan(0);

    // 끝난 저장의 이전 페이지는 「할 일」 화면의 완료한 일이 보인다(todo-screen spec DECISION1).
    await expect(page.getByTestId("assistant-message")).toHaveCount(1);
    await expect(page.getByTestId("content-draft-card")).toHaveCount(0);
    expect(counts.cursors).not.toContain(cursor);
    expect(counts.posts).toBe(0);
  });

  await test.step("원고 job 목록이 비면 원고 카드가 없다", async () => {
    await startNextCondition(page);
    const conversationId = await createConversation(page, "원고 빈 목록");
    const counts = await routeDraft(page, conversationId, { actions: [] });
    await page.goto(`/chat/${conversationId}`);
    await expect.poll(() => counts.cursors.length).toBeGreaterThan(0);
    await expect(page.getByTestId("approval-list")).toHaveCount(0);
  });
});
