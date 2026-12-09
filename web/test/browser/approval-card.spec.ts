import { expect, test } from "./fixtures.ts";
import { progressLine } from "./helpers.ts";
import { readFileSync } from "node:fs";
import type {
  Locator,
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-050403020100";
const TOOL_NAME = "write_note";
const PRODUCED_CATALOG = JSON.parse(
  readFileSync(
    new URL("../../../test/resources/connector-argument-catalog.json", import.meta.url),
    "utf8",
  ),
);
const MASKED_DTO = JSON.parse(
  readFileSync(
    new URL(
      "../../../test/resources/connector-argument-masked-action.json",
      import.meta.url,
    ),
    "utf8",
  ),
);

type Action = Record<string, unknown> & { status: string };

function action(overrides: Record<string, unknown> = {}): Action {
  return {
    actionId: ACTION_ID,
    connectorId: "demo-notes",
    toolName: TOOL_NAME,
    title: "메모 쓰기",
    risk: "WRITE",
    status: "PENDING",
    argsJson: JSON.stringify({ title: "장보기", count: 3 }),
    resultText: null,
    errorCode: null,
    createdAt: "2026-09-30T12:00:00Z",
    expiresAt: "2026-10-01T12:00:00Z",
    grantAllowed: true,
    hiddenArgs: false,
    ...overrides,
  };
}

/** 새 대화를 만들어 질문 하나와 답 하나를 저장하고 그 공개 식별자를 돌려준다. */
async function createConversation(page: Page, label: string): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `${label} ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

/** 대화 단위 SSE 를 사건 없이 붙잡아 둔다. 다시 연결하며 승인 줄을 다시 읽지 않게 한다. */
async function holdEvents(page: Page, conversationId: string) {
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async () => {
      await new Promise(() => {});
    },
  );
}

/** 승인 줄 읽기를 대역한다. `current` 가 주는 목록을 돌려주고 읽은 횟수를 센다. */
async function routeActions(
  page: Page,
  conversationId: string,
  current: () => Action[],
) {
  const reads = { count: 0 };
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    (route: Route) => {
      reads.count += 1;
      return route.fulfill({ json: current() });
    },
  );
  return reads;
}

/** 승인 줄 하나가 있는 대화를 연다. */
async function openWith(page: Page, label: string, first: Action) {
  const conversationId = await createConversation(page, label);
  const state = { actions: [first] };
  await holdEvents(page, conversationId);
  const reads = await routeActions(page, conversationId, () => state.actions);
  await page.goto(`/chat/${conversationId}`);
  // 승인 카드는 패널을 열지 않아도 대화 흐름에 보인다(사용자 2026-12-03).
  return { conversationId, state, reads };
}

test.afterEach(async ({ page }) => {
  await page.unrouteAll({ behavior: "ignoreErrors" });
});

test("실제 Python 카탈로그의 메일 인자 이름과 선언 밖 충돌 키를 구분하고 승인 요청은 유지한다", async ({
  page,
}) => {
  const argLabels = PRODUCED_CATALOG[0].tools.send_message.arg_labels;
  await openWith(
    page,
    "메일 인자 표시 이름",
    action({
      argLabels,
      grantAllowed: false,
      argsJson: JSON.stringify({
        to: "friend@example.com",
        "받는 사람": "모델이 보낸 키",
        "받는 사람 (to)": "병기한 이름과 같은 키",
        "받는 사람 (to) [1]": "",
        subject: "합성 제목",
        cc: "",
      }),
    }),
  );
  const card = page.getByTestId("approval-card");
  await expect(card.locator("dt")).toHaveText([
    "받는 사람 (to) [2]",
    "받는 사람 (받는 사람)",
    "받는 사람 (to) [3]",
    "제목",
  ]);
  await expect(card.locator("dd")).toHaveText([
    "friend@example.com",
    "모델이 보낸 키",
    "병기한 이름과 같은 키",
    "합성 제목",
  ]);
  await expect(card.getByTestId("approval-args-empty")).toHaveText(
    "비어 있는 항목: 받는 사람 (to) [1], 참조",
  );
  let submitted: unknown;
  await page.route(`**/api/connector-actions/${ACTION_ID}/approve`, (route) => {
    submitted = route.request().postDataJSON();
    return route.fulfill({ json: action({ status: "SUCCEEDED", argLabels }) });
  });
  await card.getByTestId("approval-approve").click();
  await expect.poll(() => submitted).toEqual({});
});

test("네이버 본문 이름과 가림 안내는 표시만 바꾸며 승인 금지는 유지한다", async ({
  page,
}) => {
  const argLabels = PRODUCED_CATALOG[1].tools.save_draft.arg_labels;
  await openWith(
    page,
    "블로그 인자 표시 이름",
    action({
      argLabels,
      grantAllowed: false,
      hiddenArgs: true,
      argsJson: JSON.stringify({
        title: "합성 제목",
        body: "[가림]",
        "[가림]": "[가림]",
        tags: [],
      }),
    }),
  );
  const card = page.getByTestId("approval-card");
  await expect(card.locator("dt")).toHaveText(["제목", "본문", "[가림]"]);
  await expect(card.getByTestId("approval-hidden-args-reason")).toContainText(
    "가려진 칸(본문, [가림])",
  );
  await expect(card.getByTestId("approval-args-empty")).toHaveText(
    "비어 있는 항목: 태그",
  );
  await expect(card.getByTestId("approval-approve")).toHaveCount(0);
  await expect(card.getByTestId("approval-reject")).toBeVisible();
});

test("인자 표시 이름의 HTML은 요소를 만들지 않고 글자로 보인다", async ({
  page,
}) => {
  await openWith(
    page,
    "표시 이름 HTML",
    action({ argLabels: { title: "<b>제목</b>" } }),
  );
  const card = page.getByTestId("approval-card");
  await expect(card.locator("dt")).toHaveText(["<b>제목</b>", "count"]);
  await expect(card.locator("dt b")).toHaveCount(0);
});

test("실제 Java 가림 DTO는 원래 키 없이 카드와 승인 금지를 유지한다", async ({
  page,
}) => {
  await openWith(page, "가린 키 metadata", MASKED_DTO);
  const card = page.getByTestId("approval-card");
  await expect(card.locator("dt")).toHaveText(["범위", "[가림]"]);
  await expect(card.getByTestId("approval-hidden-args-reason")).toContainText(
    "가려진 칸([가림])",
  );
  await expect(card.getByTestId("approval-approve")).toHaveCount(0);
  await expect(card.getByTestId("approval-grant")).toHaveCount(0);
  await expect(card.getByTestId("approval-reject")).toBeVisible();
});

test("병기 뒤 충돌한 제목은 가림 안내와 빈 항목에도 같은 최종 이름을 쓴다", async ({
  page,
}) => {
  await openWith(
    page,
    "최종 제목 충돌",
    action({
      argLabels: PRODUCED_CATALOG[0].tools.send_message.arg_labels,
      grantAllowed: false,
      hiddenArgs: true,
      argsJson: JSON.stringify({
        to: "[가림]",
        "받는 사람": "값",
        "받는 사람 (to)": "",
      }),
    }),
  );
  const card = page.getByTestId("approval-card");
  await expect(card.locator("dt")).toHaveText([
    "받는 사람 (to) [1]",
    "받는 사람 (받는 사람)",
  ]);
  await expect(card.getByTestId("approval-hidden-args-reason")).toContainText(
    "가려진 칸(받는 사람 (to) [1])",
  );
  await expect(card.getByTestId("approval-args-empty")).toHaveText(
    "비어 있는 항목: 받는 사람 (to) [2]",
  );
});

test("승인 줄이 없는 대화에는 카드 자리가 없다", async ({ page }) => {
  const conversationId = await createConversation(page, "승인 줄 없음 검사");
  await holdEvents(page, conversationId);
  const reads = await routeActions(page, conversationId, () => []);
  await page.goto(`/chat/${conversationId}`);

  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await expect.poll(() => reads.count).toBeGreaterThanOrEqual(1);
  await expect(page.getByTestId("approval-list")).toHaveCount(0);
  await expect(progressLine(page)).toHaveCount(0);
});

test("기다리는 승인 줄은 제목과 위험도와 인자의 키와 값을 보이고 내부 값은 보이지 않는다", async ({
  page,
}) => {
  await openWith(page, "승인 카드 표시 검사", action());

  const card = page.getByTestId("approval-card");
  await expect(card).toHaveAttribute("data-status", "PENDING");
  await expect(card).toContainText("메모 쓰기");
  await expect(card).toContainText("쓰기");
  await expect(card).toContainText(
    "에이전트가 이 동작을 하려고 해요. 내용을 확인해 주세요.",
  );
  const args = card.getByTestId("approval-args");
  await expect(args.locator("dt")).toHaveText(["title", "count"]);
  await expect(args.locator("dd")).toHaveText(["장보기", "3"]);
  await expect(card).not.toContainText(TOOL_NAME);
  await expect(card).not.toContainText(ACTION_ID);
});

test("비밀처럼 보이는 키의 값도 화면이 가리지 않고 서버가 준 그대로 보인다", async ({
  page,
}) => {
  await openWith(
    page,
    "승인 카드 가림 없음 검사",
    action({
      argsJson: JSON.stringify({
        password_hint: "첫 반려동물 이름",
        api_token: "[가림]",
      }),
    }),
  );

  const args = page.getByTestId("approval-args");
  await expect(args.locator("dd")).toHaveText(["첫 반려동물 이름", "[가림]"]);
});

test("상시 허락을 줄 수 없는 줄은 긴 본문 뒤의 인자까지 스크롤 영역 없이 모두 펼친다", async ({
  page,
}) => {
  await openWith(
    page,
    "승인 카드 펼침 검사",
    action({
      grantAllowed: false,
      argsJson: JSON.stringify({
        subject: "회의록",
        body: Array.from({ length: 40 }, (_, index) => `줄 ${index}`).join(
          "\n",
        ),
        to: "friend@example.com",
        bcc: "other@example.com",
      }),
    }),
  );

  const args = page.getByTestId("approval-args");
  await expect(args.locator("dt")).toHaveText(["subject", "body", "to", "bcc"]);
  await expect(args.getByText("friend@example.com")).toBeVisible();
  await expect(args.getByText("other@example.com")).toBeVisible();
  // 펼친 카드가 화면보다 길어도 첫 인자와 끝 인자에 모두 닿을 수 있다.
  for (const reachable of [
    args.locator("dt").first(),
    args.getByText("other@example.com"),
    page.getByTestId("approval-approve"),
  ]) {
    await reachable.scrollIntoViewIfNeeded();
    await expect(reachable).toBeInViewport();
  }
  expect(
    await args.evaluate((element) => ({
      scrolls: element.scrollHeight > element.clientHeight,
      overflowY: getComputedStyle(element).overflowY,
      maxHeight: getComputedStyle(element).maxHeight,
    })),
  ).toEqual({ scrolls: false, overflowY: "visible", maxHeight: "none" });
});

test("상시 허락을 줄 수 없는 줄은 JSON 으로 읽히지 않는 긴 원문도 모두 펼친다", async ({
  page,
}) => {
  const raw = `{"body":"${Array.from({ length: 40 }, (_, index) => `줄 ${index}`).join("\n")}`;
  await openWith(
    page,
    "승인 카드 원문 펼침 검사",
    action({ grantAllowed: false, argsJson: raw }),
  );

  const args = page.getByTestId("approval-args");
  await expect(args).toHaveText(raw);
  expect(
    await args.evaluate(
      (element) => element.scrollHeight === element.clientHeight,
    ),
  ).toBe(true);
});

test("390px 폭에서 펼친 긴 인자도 가로로 넘치지 않는다", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 });
  await openWith(
    page,
    "승인 카드 펼침 폭 검사",
    action({
      grantAllowed: false,
      argsJson: JSON.stringify({
        ["k".repeat(120)]: "a".repeat(600),
        body: Array.from({ length: 40 }, (_, index) => `줄 ${index}`).join(
          "\n",
        ),
        to: "friend@example.com",
      }),
    }),
  );

  const args = page.getByTestId("approval-args");
  await expect(args.getByText("friend@example.com")).toBeVisible();
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
  expect(
    await args.evaluate(
      (element) =>
        element.scrollWidth <= element.clientWidth &&
        element.scrollHeight === element.clientHeight,
    ),
  ).toBe(true);
});

test("인자에 든 HTML 과 마크다운은 글자 그대로 보인다", async ({ page }) => {
  await openWith(
    page,
    "승인 카드 원문 검사",
    action({ argsJson: JSON.stringify({ body: "<b>굵게</b> **굵게**" }) }),
  );

  const args = page.getByTestId("approval-args");
  await expect(args.locator("dd")).toHaveText("<b>굵게</b> **굵게**");
  await expect(args.locator("b, strong")).toHaveCount(0);
});

test("JSON 으로 읽히지 않는 인자는 원문 글 그대로 보인다", async ({ page }) => {
  const raw = '{"body":"<b>굵게</b> **잘린 글…';
  await openWith(page, "승인 카드 잘린 인자 검사", action({ argsJson: raw }));

  const args = page.getByTestId("approval-args");
  await expect(args).toHaveText(raw);
  await expect(args.locator("b, strong, dt")).toHaveCount(0);
});

test("승인을 누르면 허락 없이 승인하고 실행이 끝난 카드는 사라진다", async ({
  page,
}) => {
  const { state } = await openWith(page, "승인 누르기 검사", action());
  let body: unknown;
  await page.route(
    `**/api/connector-actions/${ACTION_ID}/approve`,
    (route: Route) => {
      body = route.request().postDataJSON();
      state.actions = [action({ status: "SUCCEEDED" })];
      return route.fulfill({ json: state.actions[0] });
    },
  );

  await page.getByTestId("approval-approve").click();

  await expect(page.getByTestId("approval-list")).toHaveCount(0);
  expect(body).toEqual({});
});

test("승인했지만 실행하지 않고 끝난 줄은 승인 카드 대신 실행하지 못했어요 카드로 남고 까닭 코드를 그대로 보이지 않는다", async ({ page }) => {
  const { state } = await openWith(page, "승인 미실행 검사", action());
  await page.route(
    `**/api/connector-actions/${ACTION_ID}/approve`,
    (route: Route) => {
      state.actions = [
        action({ status: "REJECTED", errorCode: "not_executable" }),
      ];
      return route.fulfill({ json: state.actions[0] });
    },
  );

  await page.getByTestId("approval-approve").click();

  // 확인할 때까지 흐름에 남는다(work-tree 스펙 DECISION17). 다시 시도와 닫기는 approval-retry.spec.ts 가 본다.
  await expect(page.getByTestId("approval-approve")).toHaveCount(0);
  await expect(page.getByTestId("unexecuted-approval").getByTestId("unexecuted-reason")).toHaveText("실행하지 못했어요");
  await expect(page.getByText("not_executable")).toHaveCount(0);
});

test("옛 승인 줄에서 허락을 줄 수 있다고 해도 승인과 거절만 보인다", async ({ page }) => {
  await openWith(page, "옛 승인 카드", action({ grantAllowed: true, conversationGrantAllowed: true }));

  await expect(page.getByTestId("approval-approve")).toBeVisible();
  await expect(page.getByTestId("approval-reject")).toBeVisible();
  await expect(page.getByTestId("approval-grant")).toHaveCount(0);
  await expect(page.getByTestId("approval-conversation-grant")).toHaveCount(0);
});

test("허락을 줄 수 없는 동작에는 묻지 않기 단추가 없다", async ({ page }) => {
  await openWith(page, "허락 불가 검사", action({ grantAllowed: false }));

  await expect(page.getByTestId("approval-approve")).toBeVisible();
  await expect(page.getByTestId("approval-grant")).toHaveCount(0);
});

test("표준 플러그인처럼 제목을 선언하지 않은 줄은 원래 도구 이름을 보이고, 읽기 표시가 없는 도구에는 묻지 않기 단추가 없다", async ({
  page,
}) => {
  await openWith(
    page,
    "표준 플러그인 도구 이름",
    action({
      title: "이름 없는 동작",
      toolName: "delete_note",
      grantAllowed: false,
    }),
  );
  const card = page.getByTestId("approval-card");

  await expect(
    card.getByRole("heading", { name: "delete_note" }),
  ).toBeVisible();
  await expect(card.getByText("이름 없는 동작")).toHaveCount(0);
  await expect(card.getByTestId("approval-approve")).toBeVisible();
  await expect(card.getByTestId("approval-grant")).toHaveCount(0);
});

test("가려진 내용이 있는 줄은 가려진 칸과 할 일을 보이고 승인 단추 없이 거절만 남긴다", async ({
  page,
}) => {
  await openWith(
    page,
    "가려진 인자 검사",
    action({
      grantAllowed: true,
      hiddenArgs: true,
      argsJson: JSON.stringify({
        filter_id: "[가림]",
        body: "회의록입니다 [가림]",
        to: "friend@example.com",
      }),
    }),
  );

  const card = page.getByTestId("approval-card");
  await expect(card.getByTestId("approval-hidden-args-reason")).toHaveText(
    "가려진 칸(filter_id, body)이 있어 승인할 수 없어요. 비밀값처럼 보이는 글은 [가림] 으로 바뀌고, 사람이 다 읽지 못한 요청은 실행하지 않아요.",
  );
  await expect(card.getByTestId("approval-hidden-args-next")).toHaveText(
    "그만둔 뒤 에이전트에게 그 부분을 빼거나 풀어 쓰게 해 주세요. 가려진 것이 지우거나 바꿀 대상의 id 라면 플러그인이 그 칸을 식별자로 선언해야 하니 관리자에게 알려 주세요.",
  );
  await expect(card.getByTestId("approval-approve")).toHaveCount(0);
  await expect(card.getByTestId("approval-grant")).toHaveCount(0);
  await expect(card.getByTestId("approval-reject")).toBeEnabled();
});

test("플러그인이 식별자로 선언해 가리지 않은 긴 id 는 그대로 보이고 승인 단추가 있다", async ({
  page,
}) => {
  const filterId = "ANe1BmhXxP8kq3Lr0sT9vUwYzA2bC4dE6fG8hJ";
  await openWith(
    page,
    "식별자 인자 검사",
    action({
      grantAllowed: false,
      hiddenArgs: false,
      argsJson: JSON.stringify({ filter_id: filterId }),
    }),
  );

  const card = page.getByTestId("approval-card");
  await expect(card.getByTestId("approval-args")).toContainText(filterId);
  await expect(card.getByTestId("approval-hidden-args")).toHaveCount(0);
  await expect(card.getByTestId("approval-approve")).toBeEnabled();
});

test("가려진 내용이 없는 줄에는 경고가 없고 승인 단추가 있다", async ({
  page,
}) => {
  await openWith(
    page,
    "가려지지 않은 인자 검사",
    action({ hiddenArgs: false }),
  );

  await expect(page.getByTestId("approval-approve")).toBeVisible();
  await expect(page.getByTestId("approval-hidden-args")).toHaveCount(0);
});

test("거절을 누르면 거절 요청이 가고 카드가 사라진다", async ({ page }) => {
  const { state } = await openWith(page, "거절 누르기 검사", action());
  let rejected = 0;
  await page.route(
    `**/api/connector-actions/${ACTION_ID}/reject`,
    (route: Route) => {
      rejected += 1;
      state.actions = [action({ status: "REJECTED" })];
      return route.fulfill({ json: state.actions[0] });
    },
  );

  await page.getByTestId("approval-reject").click();

  await expect(page.getByTestId("approval-list")).toHaveCount(0);
  expect(rejected).toBe(1);
});

test("이미 처리된 요청을 승인하면 문구를 보이고 목록을 다시 읽는다", async ({
  page,
}) => {
  const { reads } = await openWith(page, "이미 처리됨 검사", action());
  await page.route(
    `**/api/connector-actions/${ACTION_ID}/approve`,
    (route: Route) =>
      route.fulfill({
        status: 409,
        json: { code: "CONNECTOR_ACTION_NOT_PENDING", message: "raw upstream" },
      }),
  );
  await expect(page.getByTestId("approval-card")).toBeVisible();
  const before = reads.count;

  await page.getByTestId("approval-approve").click();

  await expect(page.getByTestId("approval-card").getByRole("alert")).toHaveText(
    "이미 처리된 요청이에요.",
  );
  await expect(page.getByText("raw upstream")).toHaveCount(0);
  await expect.poll(() => reads.count).toBeGreaterThan(before);
});

test("실행하는 중인 줄은 단추 없이 상태만 보인다", async ({ page }) => {
  await openWith(page, "실행 중 검사", action({ status: "EXECUTING" }));

  const card = page.getByTestId("approval-card");
  await expect(card.getByRole("status")).toHaveText("실행하는 중이에요");
  await expect(card.getByRole("button")).toHaveCount(0);
});

test("사람 화면에서 멈춰 기다리는 줄은 승인 단추 없이 마치고 알려 달라는 안내만 보인다", async ({
  page,
}) => {
  await openWith(page, "사람 기다림 검사", action({ status: "WAITING" }));

  const card = page.getByTestId("approval-card");
  await expect(card.getByRole("status")).toContainText(
    "「내 브라우저」에서 멈췄어요",
  );
  await expect(card.getByTestId("approval-approve")).toHaveCount(0);
  await expect(card.getByTestId("approval-reject")).toHaveCount(0);
});

test("실행했는지 모르는 줄은 승인 단추 없이 안내와 「확인했어요」 를 보이고, 누르면 확인 요청이 가고 다시 읽어도 카드가 없다", async ({
  page,
}) => {
  const { state, reads } = await openWith(
    page,
    "알 수 없음 검사",
    action({ status: "UNKNOWN" }),
  );
  let acknowledged = 0;
  await page.route(
    `**/api/connector-actions/${ACTION_ID}/acknowledge`,
    (route: Route) => {
      acknowledged += 1;
      state.actions = [
        action({ status: "UNKNOWN", acknowledgedAt: "2026-12-01T00:00:00Z" }),
      ];
      return route.fulfill({ json: state.actions[0] });
    },
  );

  const card = page.getByTestId("approval-card");
  await expect(card.getByRole("status")).toHaveText(
    "실행했는지 알 수 없어요. 그 서비스에서 확인한 뒤 「확인했어요」를 눌러 주세요. 다시 실행하지 않아요.",
  );
  await expect(card.getByTestId("approval-approve")).toHaveCount(0);
  await expect(card.getByTestId("approval-reject")).toHaveCount(0);
  await expect(card.getByTestId("approval-grant")).toHaveCount(0);
  await expect(card.getByTestId("approval-dismiss")).toHaveCount(0);

  await card.getByTestId("approval-acknowledge").click();
  await expect(page.getByTestId("approval-list")).toHaveCount(0);
  expect(acknowledged).toBe(1);

  // 새로 고쳐 확인한 줄을 다시 읽어도 카드로 그리지 않는다.
  const before = reads.count;
  // 할 일이 없으면 할 일 탭도 없으므로 탭을 열지 않고 다시 읽은 것만 기다린다.
  await page.reload();
  await expect.poll(() => reads.count).toBeGreaterThan(before);
  await expect(page.getByTestId("approval-list")).toHaveCount(0);
});

test("확인이 이미 처리된 줄이라 실패하면 문구를 보이고 목록을 다시 읽는다", async ({
  page,
}) => {
  const { reads } = await openWith(
    page,
    "확인 실패 검사",
    action({ status: "UNKNOWN" }),
  );
  await page.route(
    `**/api/connector-actions/${ACTION_ID}/acknowledge`,
    (route: Route) =>
      route.fulfill({
        status: 409,
        json: { code: "CONNECTOR_ACTION_NOT_PENDING", message: "raw upstream" },
      }),
  );
  const before = reads.count;

  await page.getByTestId("approval-acknowledge").click();

  await expect(page.getByTestId("approval-card").getByRole("alert")).toHaveText(
    "이미 처리된 요청이에요.",
  );
  await expect(page.getByText("raw upstream")).toHaveCount(0);
  await expect.poll(() => reads.count).toBeGreaterThan(before);
});

test("열린 대화에 승인 사건이 오면 목록을 다시 읽어 셈에 더하고 카드를 대화 맨 아래에 보인다", async ({
  page,
}) => {
  const conversationId = await createConversation(page, "승인 사건 검사");
  let created = false;
  let markFirstRead!: () => void;
  const firstRead = new Promise<void>((resolve) => {
    markFirstRead = resolve;
  });
  await page.route(
    `**/api/chat/conversations/${conversationId}/connector-actions`,
    async (route: Route) => {
      await route.fulfill({ json: created ? [action()] : [] });
      markFirstRead();
    },
  );
  let eventRequests = 0;
  await page.route(
    `**/api/chat/conversations/${conversationId}/events`,
    async (route: Route) => {
      eventRequests += 1;
      if (eventRequests > 1) {
        await new Promise(() => {});
        return;
      }
      // 빈 목록을 먼저 읽게 한 뒤에 사건을 보낸다. 그래야 사건으로 다시 읽은 것을 본다.
      await firstRead;
      created = true;
      await route.fulfill({
        status: 200,
        headers: {
          "Content-Type": "text/event-stream; charset=utf-8",
          "Cache-Control": "no-cache",
        },
        body: `data: ${JSON.stringify({ type: "approval", conversationId, detail: ACTION_ID })}\n\n`,
      });
    },
  );

  await page.goto(`/chat/${conversationId}`);

  // 대화를 연 뒤에 생긴 승인도 셈이 바뀌고 카드는 대화 맨 아래에 보인다. 옆 패널은 없다.
  await expect(progressLine(page)).toHaveText("확인할 일 1건");
  await expect(page.getByTestId("todo-panel")).toHaveCount(0);
  await expect(
    page.getByTestId("message-scroll").getByTestId("approval-card"),
  ).toContainText("메모 쓰기");
});

test("390px 폭에서 긴 인자도 가로로 넘치지 않는다", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 });
  await openWith(
    page,
    "승인 카드 폭 검사",
    action({
      grantAllowed: true,
      title: `메모 쓰기 ${"가".repeat(80)}`,
      argsJson: JSON.stringify({
        ["k".repeat(120)]: "a".repeat(600),
        nested: { deep: "b".repeat(300) },
        lines: Array.from({ length: 40 }, (_, index) => `줄 ${index}`),
      }),
    }),
  );

  const args = page.getByTestId("approval-args");
  await expect(args).toBeVisible();
  expect(
    await page.evaluate(
      () => document.documentElement.scrollWidth <= window.innerWidth,
    ),
  ).toBe(true);
  expect(
    await args.evaluate(
      (element) => element.scrollWidth <= element.clientWidth,
    ),
  ).toBe(true);
  // 상시 허락을 줄 수 있는 줄은 길면 카드 안에서 세로로 스크롤한다.
  expect(
    await args.evaluate(
      (element) => element.scrollHeight > element.clientHeight,
    ),
  ).toBe(true);
});

/** 라벨 만들기 승인 줄이다. 운영에서 본 모양처럼 값이 빈 인자와 원 이름 인자를 함께 싣는다. */
function labelAction(
  index: number,
  name: string,
  overrides: Record<string, unknown> = {},
): Action {
  return action({
    actionId: `0f0e0d0c-0b0a-4908-8706-0504030201${String(index).padStart(2, "0")}`,
    connectorId: "gmail",
    toolName: "create_label",
    title: "라벨 만들기",
    argsJson: JSON.stringify({
      name,
      label_list_visibility: "labelShow",
      message_list_visibility: "show",
      background_color: "",
      text_color: "",
    }),
    ...overrides,
  });
}

const LABELS = ["업무", "가족", "영수증", "뉴스레터"];

/** 승인 줄 여럿이 있는 대화를 연다. `turns` 만큼 질문을 더 보내 메시지 목록이 넘치게 한다. */
async function openWithMany(
  page: Page,
  label: string,
  actions: Action[],
  turns = 0,
) {
  const conversationId = await createConversation(page, label);
  for (let index = 0; index < turns; index += 1) {
    const sent = await page.request.post("/api/chat", {
      data: {
        conversationId,
        text: `${label} ${index}번째 물음`,
        agentCode: "browser",
      },
    });
    expect(sent.ok()).toBeTruthy();
  }
  const state = { actions };
  await holdEvents(page, conversationId);
  const reads = await routeActions(page, conversationId, () => state.actions);
  await page.goto(`/chat/${conversationId}`);
  // 승인 카드는 패널을 열지 않아도 대화 흐름에 보인다(사용자 2026-12-03).
  return { conversationId, state, reads };
}

/** 승인과 거절 요청을 대역한다. 받은 줄은 끝난 상태로 바꿔 돌려주고, 요청의 순서와 본문을 남긴다. */
async function routeDecisions(page: Page, state: { actions: Action[] }) {
  const calls: { actionId: string; kind: string; body: unknown }[] = [];
  await page.route("**/api/connector-actions/*/*", (route: Route) => {
    const [actionId, kind] = new URL(route.request().url()).pathname
      .split("/")
      .slice(-2);
    calls.push({ actionId, kind, body: route.request().postDataJSON() });
    const status = kind === "approve" ? "SUCCEEDED" : "REJECTED";
    state.actions = state.actions.map((item) =>
      item.actionId === actionId ? { ...item, status } : item,
    );
    return route.fulfill({
      json: state.actions.find((item) => item.actionId === actionId),
    });
  });
  return calls;
}

for (const [project, size] of [
  ["desktop", { width: 1040, height: 600 }],
  ["mobile", { width: 390, height: 844 }],
] as const) {
  test(`${size.width}px 에서 승인 줄이 넷 이상이어도 대화 맨 아래에 보이고 메시지 목록 안에서 스크롤된다`, async ({
    page,
  }, testInfo) => {
    test.skip(testInfo.project.name !== project, `${project} 에서만 돈다`);
    await page.setViewportSize(size);
    await openWithMany(
      page,
      "승인 여럿 화면 검사",
      // 도구가 서로 달라 묶이지 않는 카드 여덟 장이다.
      [...LABELS, ...LABELS].map((name, index) =>
        labelAction(index, name, { toolName: `create_label_${index}` }),
      ),
      4,
    );

    // 카드는 대화 맨 아래에 있고 메시지 목록을 스크롤해 마지막 카드까지 닿는다. 옆 패널은 없다.
    await expect(page.getByTestId("todo-panel")).toHaveCount(0);
    const last = page
      .getByTestId("message-scroll")
      .getByTestId("approval-card")
      .last();
    await last.scrollIntoViewIfNeeded();
    await expect(last).toBeInViewport();
    await expect(page.getByRole("textbox", { name: "메시지" })).toBeInViewport();

    // 입력창 위에는 한 줄만 남아 메시지 목록이 자리를 갖는다.
    const summary = progressLine(page);
    await expect(summary).toHaveText("확인할 일 8건");
    expect((await summary.boundingBox())!.height).toBeLessThanOrEqual(48);
    await expect(page.getByTestId("assistant-message")).toHaveCount(5);
    const list = page.getByTestId("message-scroll");
    const measured = await list.evaluate((element) => ({
      scrollHeight: element.scrollHeight,
      clientHeight: element.clientHeight,
    }));
    expect(measured.clientHeight).toBeGreaterThanOrEqual(size.height / 4);
    expect(measured.scrollHeight).toBeGreaterThan(measured.clientHeight);
    await list.evaluate((element) => {
      element.scrollTop = 0;
    });
    await expect(
      page.getByTestId("assistant-message").first(),
    ).toBeInViewport();
    await expect(
      page.getByRole("textbox", { name: "메시지" }),
    ).toBeInViewport();
    expect(
      await page.evaluate(
        () => document.documentElement.scrollWidth <= window.innerWidth,
      ),
    ).toBe(true);
  });
}

test("같은 도구의 승인 줄은 한 묶음으로 접혀 보이고 펼치면 건마다 인자가 보인다", async ({
  page,
}) => {
  await openWithMany(page, "승인 묶음 검사", [
    ...LABELS.map((name, index) => labelAction(index, name)),
    action({ title: "메모 쓰기" }),
  ]);

  const group = page.getByTestId("approval-group");
  await expect(group).toHaveCount(1);
  await expect(group).toHaveAttribute("data-count", "4");
  await expect(group).toContainText("라벨 만들기");
  await expect(group).toContainText("4건");
  await expect(group.getByTestId("approval-group-summary")).toHaveText(
    "업무, 가족, 영수증, 뉴스레터",
  );
  await expect(group.getByTestId("approval-card")).toHaveCount(0);
  await expect(group.getByTestId("approval-approve-all")).toHaveCount(0);
  // 다른 도구의 줄은 묶음 밖에 한 장으로 남는다.
  await expect(
    page.getByTestId("approval-list").getByTestId("approval-card"),
  ).toHaveCount(1);

  const toggle = group.getByTestId("approval-group-toggle");
  await expect(toggle).toHaveAttribute("aria-expanded", "false");
  await toggle.click();
  await expect(toggle).toHaveAttribute("aria-expanded", "true");
  const items = group.getByTestId("approval-card");
  await expect(items).toHaveCount(4);
  for (const [index, name] of LABELS.entries()) {
    await expect(
      items.nth(index).getByTestId("approval-args").locator("dd").first(),
    ).toHaveText(name);
  }
  await expect(group.getByTestId("approval-group-summary")).toHaveCount(0);

  await toggle.click();
  await expect(group.getByTestId("approval-card")).toHaveCount(0);
});

test("묶음 안에서 건마다 승인하고 거절하며 펼친 상태가 남는다", async ({
  page,
}) => {
  const { state } = await openWithMany(
    page,
    "묶음 한 건씩 검사",
    LABELS.map((name, index) => labelAction(index, name)),
  );
  const ids = state.actions.map((item) => item.actionId);
  const calls = await routeDecisions(page, state);
  const group = page.getByTestId("approval-group");
  await group.getByTestId("approval-group-toggle").click();

  await group
    .getByTestId("approval-card")
    .nth(1)
    .getByTestId("approval-approve")
    .click();
  await expect(group).toHaveAttribute("data-count", "3");
  await expect(group.getByTestId("approval-card")).toHaveCount(3);
  await group
    .getByTestId("approval-card")
    .nth(1)
    .getByTestId("approval-reject")
    .click();
  await expect(group).toHaveAttribute("data-count", "2");

  expect(calls).toEqual([
    { actionId: ids[1], kind: "approve", body: {} },
    { actionId: ids[2], kind: "reject", body: null },
  ]);
  await expect(
    group.getByTestId("approval-args").locator("dd").first(),
  ).toHaveText("업무");
  await expect(
    group.getByTestId("approval-args").nth(1).locator("dd").first(),
  ).toHaveText("뉴스레터");
});

test("모두 승인은 펼친 묶음에서 건마다 차례로 승인하고 카드를 치운다", async ({
  page,
}) => {
  const { state } = await openWithMany(
    page,
    "모두 승인 검사",
    LABELS.map((name, index) => labelAction(index, name)),
  );
  const ids = state.actions.map((item) => item.actionId);
  const calls = await routeDecisions(page, state);
  const group = page.getByTestId("approval-group");
  await group.getByTestId("approval-group-toggle").click();

  await group.getByTestId("approval-approve-all").click();

  await expect(page.getByTestId("approval-list")).toHaveCount(0);
  expect(calls).toEqual(
    ids.map((actionId) => ({
      actionId,
      kind: "approve",
      body: {},
    })),
  );
});

for (const [name, overrides] of [
  ["상시 허락을 닫은 도구가", { grantAllowed: false }],
  ["되돌리기 어려운 도구가", { risk: "DESTRUCTIVE" }],
  ["위험도를 모르는 줄이", { risk: null }],
  ["가려진 인자가 있는 줄이", { hiddenArgs: true }],
] as const) {
  test(`${name} 섞인 묶음에는 모두 승인이 없다`, async ({ page }) => {
    await openWithMany(page, `모두 승인 제외 검사 ${name}`, [
      labelAction(0, "업무"),
      labelAction(1, "가족", overrides),
    ]);
    const group = page.getByTestId("approval-group");
    await group.getByTestId("approval-group-toggle").click();

    await expect(group.getByTestId("approval-card")).toHaveCount(2);
    await expect(group.getByTestId("approval-approve-all")).toHaveCount(0);
  });
}

test("값이 빈 인자는 숨기고 짧은 인자 둘만 위에 보이며 나머지는 자세히에 접는다", async ({
  page,
}) => {
  await openWith(page, "빈 인자 숨김 검사", labelAction(0, "업무"));

  const card = page.getByTestId("approval-card");
  await expect(card.getByTestId("approval-args").locator("dt")).toHaveText([
    "name",
    "label_list_visibility",
  ]);
  await expect(card.getByTestId("approval-args").locator("dd")).toHaveText([
    "업무",
    "labelShow",
  ]);
  const more = card.getByTestId("approval-args-more");
  await expect(more.locator("summary")).toHaveText("자세히 (3개)");
  await expect(card.getByTestId("approval-args-folded")).toBeHidden();
  await expect(card.getByTestId("approval-args-empty")).toBeHidden();

  await more.locator("summary").click();
  await expect(
    card.getByTestId("approval-args-folded").locator("dt"),
  ).toHaveText(["message_list_visibility"]);
  await expect(card.getByTestId("approval-args-empty")).toHaveText(
    "비어 있는 항목: background_color, text_color",
  );
});

test("상시 허락을 닫은 줄은 빈 인자를 빼고 나머지를 모두 펼치며 빈 인자의 이름도 보인다", async ({
  page,
}) => {
  await openWith(
    page,
    "닫은 도구 빈 인자 검사",
    labelAction(0, "업무", { grantAllowed: false }),
  );

  const card = page.getByTestId("approval-card");
  await expect(card.getByTestId("approval-args").locator("dt")).toHaveText([
    "name",
    "label_list_visibility",
    "message_list_visibility",
  ]);
  await expect(card.getByTestId("approval-args-more")).toHaveCount(0);
  await expect(card.getByTestId("approval-args-empty")).toBeVisible();
  await expect(card.getByTestId("approval-args-empty")).toHaveText(
    "비어 있는 항목: background_color, text_color",
  );
});

test("모두 승인 중 요청이 실패하면 멈추고 오류를 보이며 목록을 다시 읽는다", async ({
  page,
}) => {
  const { state, reads } = await openWithMany(
    page,
    "모두 승인 실패 검사",
    LABELS.map((name, index) => labelAction(index, name)),
  );
  const ids = state.actions.map((item) => item.actionId);
  const calls: string[] = [];
  await page.route("**/api/connector-actions/*/approve", (route: Route) => {
    const actionId = new URL(route.request().url()).pathname.split("/").at(-2)!;
    calls.push(actionId);
    if (actionId === ids[1])
      return route.fulfill({ status: 500, json: { code: "" } });
    state.actions = state.actions.map((item) =>
      item.actionId === actionId ? { ...item, status: "SUCCEEDED" } : item,
    );
    return route.fulfill({
      json: state.actions.find((item) => item.actionId === actionId),
    });
  });
  const group = page.getByTestId("approval-group");
  await group.getByTestId("approval-group-toggle").click();
  const before = reads.count;

  await group.getByTestId("approval-approve-all").click();

  await expect(page.getByTestId("approval-bulk-error")).toHaveText(
    "요청을 처리하지 못했어요. 잠시 뒤 다시 시도해 주세요.",
  );
  expect(calls).toEqual([ids[0], ids[1]]);
  await expect.poll(() => reads.count).toBeGreaterThan(before);
  await expect(group).toHaveAttribute("data-count", "3");
});

test("모두 승인 중 실행했다고 볼 수 없는 결과가 오면 나머지를 보내지 않는다", async ({
  page,
}) => {
  const { state } = await openWithMany(
    page,
    "모두 승인 결과 모름 검사",
    LABELS.map((name, index) => labelAction(index, name)),
  );
  const calls: string[] = [];
  await page.route("**/api/connector-actions/*/approve", (route: Route) => {
    const actionId = new URL(route.request().url()).pathname.split("/").at(-2)!;
    calls.push(actionId);
    state.actions = state.actions.map((item) =>
      item.actionId === actionId ? { ...item, status: "UNKNOWN" } : item,
    );
    return route.fulfill({
      json: state.actions.find((item) => item.actionId === actionId),
    });
  });
  const group = page.getByTestId("approval-group");
  await group.getByTestId("approval-group-toggle").click();

  await group.getByTestId("approval-approve-all").click();

  await expect(page.getByTestId("approval-bulk-error")).toHaveText(
    "한 건이 끝나지 않아 나머지는 승인하지 않았어요. 남은 건을 확인해 주세요.",
  );
  expect(calls).toHaveLength(1);
  await expect(
    page
      .getByTestId("approval-card")
      .filter({ hasText: "실행했는지 알 수 없어요" }),
  ).toHaveCount(1);
  await expect(group).toHaveAttribute("data-count", "3");
});

test("모두 승인 중 묶음이 한 장이 되어도 남은 줄의 단추는 막혀 있다", async ({
  page,
}) => {
  const { state } = await openWithMany(page, "모두 승인 한 장 검사", [
    labelAction(0, "업무"),
    labelAction(1, "가족"),
  ]);
  const ids = state.actions.map((item) => item.actionId);
  let release!: () => void;
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(
    "**/api/connector-actions/*/approve",
    async (route: Route) => {
      const actionId = new URL(route.request().url()).pathname
        .split("/")
        .at(-2)!;
      if (actionId === ids[1]) await held;
      state.actions = state.actions.map((item) =>
        item.actionId === actionId ? { ...item, status: "SUCCEEDED" } : item,
      );
      return route.fulfill({
        json: state.actions.find((item) => item.actionId === actionId),
      });
    },
  );
  await page.getByTestId("approval-group-toggle").click();

  await page.getByTestId("approval-approve-all").click();

  await expect(page.getByTestId("approval-group")).toHaveCount(0);
  const card = page.getByTestId("approval-card");
  await expect(card).toHaveCount(1);
  await expect(card.getByTestId("approval-approve")).toBeDisabled();
  await expect(card.getByTestId("approval-reject")).toBeDisabled();
  await expect(card.getByTestId("approval-grant")).toHaveCount(0);
  release();
  await expect(page.getByTestId("approval-list")).toHaveCount(0);
});

test("묶음의 한 건을 보내는 동안에는 모두 승인을 누를 수 없다", async ({
  page,
}) => {
  const { state } = await openWithMany(
    page,
    "한 건 보내는 중 검사",
    LABELS.map((name, index) => labelAction(index, name)),
  );
  let release!: () => void;
  const held = new Promise<void>((resolve) => {
    release = resolve;
  });
  await page.route(
    "**/api/connector-actions/*/approve",
    async (route: Route) => {
      const actionId = new URL(route.request().url()).pathname
        .split("/")
        .at(-2)!;
      await held;
      state.actions = state.actions.map((item) =>
        item.actionId === actionId ? { ...item, status: "SUCCEEDED" } : item,
      );
      return route.fulfill({
        json: state.actions.find((item) => item.actionId === actionId),
      });
    },
  );
  const group = page.getByTestId("approval-group");
  await group.getByTestId("approval-group-toggle").click();

  await group
    .getByTestId("approval-card")
    .first()
    .getByTestId("approval-approve")
    .click();
  await expect(group.getByTestId("approval-approve-all")).toBeDisabled();
  release();
  await expect(group).toHaveAttribute("data-count", "3");
  await expect(group.getByTestId("approval-approve-all")).toBeEnabled();
});

test("두 건 묶음에서 한 건을 처리하면 남은 건은 한 장의 카드가 된다", async ({
  page,
}) => {
  const { state } = await openWithMany(page, "두 건 묶음 검사", [
    labelAction(0, "업무"),
    labelAction(1, "가족"),
  ]);
  await routeDecisions(page, state);
  await page.getByTestId("approval-group-toggle").click();

  await page
    .getByTestId("approval-card")
    .first()
    .getByTestId("approval-reject")
    .click();

  await expect(page.getByTestId("approval-group")).toHaveCount(0);
  await expect(page.getByTestId("approval-card")).toContainText("라벨 만들기");
  await expect(
    page
      .getByTestId("approval-card")
      .getByTestId("approval-args")
      .locator("dd")
      .first(),
  ).toHaveText("가족");
});

test("같은 도구라도 실행 중인 줄과 도구 이름이 없는 줄은 묶지 않는다", async ({
  page,
}) => {
  await openWithMany(page, "묶지 않는 줄 검사", [
    labelAction(0, "업무"),
    labelAction(1, "가족"),
    labelAction(2, "영수증", { status: "EXECUTING" }),
    labelAction(3, "뉴스레터", { toolName: null }),
    labelAction(4, "학교", { toolName: null }),
  ]);

  await expect(page.getByTestId("approval-group")).toHaveCount(1);
  await expect(page.getByTestId("approval-group")).toHaveAttribute(
    "data-count",
    "2",
  );
  // 실행 중인 줄 하나와 이름 없는 줄 둘이 한 장씩이다.
  await expect(
    page
      .getByTestId("approval-list")
      .locator(":scope > [data-testid=approval-card]"),
  ).toHaveCount(3);
});

/** 합성 값으로 만든 금융 요약이다. */
function financial(overrides: Record<string, unknown> = {}) {
  return {
    available: true,
    accountSeq: "7",
    operation: "CREATE",
    symbol: "TESTCO",
    market: "US",
    currency: "USD",
    side: "BUY",
    quantity: null,
    orderAmount: "12.5",
    price: null,
    orderType: "MARKET",
    timeInForce: "DAY",
    orderId: null,
    normalization: [],
    ...overrides,
  };
}

function financialAction(
  index: number,
  overrides: Record<string, unknown> = {},
): Action {
  return action({
    actionId: `0f0e0d0c-0b0a-4908-8706-0504030202${String(index).padStart(2, "0")}`,
    connectorId: "tossinvest",
    toolName: "create_order",
    title: "주문 넣기",
    risk: "FINANCIAL",
    grantAllowed: false,
    conversationGrantAllowed: false,
    argsJson: JSON.stringify({ v: 1, tool: "create_order" }),
    financial: financial(),
    ...overrides,
  });
}

test("금융 줄은 계좌 순번과 종목, 방향, 금액과 통화를 보이고 승인 단추가 있다", async ({
  page,
}) => {
  await openWith(
    page,
    "금융 요약 표시 검사",
    financialAction(0, {
      financial: financial({
        normalization: [
          { field: "orderType", before: null, after: "MARKET" },
          { field: "symbol", before: "testco", after: "TESTCO" },
        ],
      }),
    }),
  );

  const summary = page.getByTestId("approval-financial");
  await expect(summary).toContainText("계좌 순번");
  await expect(summary).toContainText("7");
  await expect(summary).toContainText("TESTCO (US)");
  await expect(summary).toContainText("매수");
  await expect(summary).toContainText("시장가");
  await expect(summary).toContainText("12.5 USD");
  await expect(summary).not.toContainText("주문 번호");
  await expect(summary).toContainText("입력을 이렇게 바꿨어요");
  await expect(summary).toContainText("orderType: 없음 → MARKET");
  await expect(summary).toContainText("symbol: testco → TESTCO");
  await expect(page.getByTestId("approval-args")).toHaveCount(0);
  await expect(page.getByTestId("approval-financial-unavailable")).toHaveCount(
    0,
  );
  await expect(page.getByTestId("approval-approve")).toBeEnabled();
  await expect(page.getByTestId("approval-grant")).toHaveCount(0);
  await expect(page.getByTestId("approval-conversation-grant")).toHaveCount(0);
});

test("금융 표시 블록을 연 줄만 승인할 수 있고 상한 칸이나 모두 승인에 들어가지 않는다", async ({ page }) => {
  const display = {
    available: true,
    title: "조건주문 취소",
    scope: [{ label: "계좌", value: "7" }],
    rows: [{ label: "목표 수익률 (%)", value: "3.5" }],
    notices: [{ tone: "warning", text: "취소하면 토스가 이 조건을 더 감시하지 않아요" }],
  };
  await openWithMany(page, "금융 표시 블록 검사", [
    financialAction(0, { toolName: "cancel_conditional_order", financial: null, display }),
    financialAction(1, { toolName: "cancel_conditional_order", financial: null, display: { available: false } }),
  ]);
  const card = page.getByTestId("approval-prepared-display");
  await expect(card).toContainText("조건주문 취소");
  await expect(card).toContainText("계좌");
  await expect(card).toContainText("7");
  await expect(card).toContainText("3.5");
  await expect(card).toContainText("더 감시하지 않아요");
  await expect(page.getByTestId("approval-financial-unavailable")).toHaveCount(1);
  await expect(page.getByTestId("approval-financial-limits")).toHaveCount(0);
  await expect(page.getByTestId("approval-approve")).toHaveCount(1);
  await expect(page.getByTestId("approval-reject")).toHaveCount(2);
  await expect(page.getByRole("button", { name: "모두 승인" })).toHaveCount(0);
});

test("금융 취소 줄은 주문 번호와 주문 취소를 보인다", async ({ page }) => {
  await openWith(
    page,
    "금융 취소 표시 검사",
    financialAction(0, {
      toolName: "cancel_order",
      financial: financial({
        operation: "CANCEL",
        orderId: "ORDER-1",
        orderAmount: null,
        quantity: "3",
        price: "9.75",
        orderType: "LIMIT",
        side: "SELL",
      }),
    }),
  );

  const summary = page.getByTestId("approval-financial");
  await expect(summary).toContainText("주문 취소");
  await expect(summary).toContainText("ORDER-1");
  await expect(summary).toContainText("매도");
  await expect(summary).toContainText("지정가");
  await expect(summary).toContainText("3주");
  await expect(summary).toContainText("9.75 USD");
});

for (const [name, overrides] of [
  [
    "요약을 열지 못한 금융 줄은",
    { financial: financial({ available: false }) },
  ],
  ["요약이 빠진 금융 줄은", { financial: null }],
] as const) {
  test(`${name} 승인 단추 없이 거절만 남기고 안내를 보인다`, async ({
    page,
  }) => {
    await openWith(page, "금융 요약 없음 검사", financialAction(0, overrides));

    const card = page.getByTestId("approval-card");
    await expect(card.getByTestId("approval-financial-unavailable")).toHaveText(
      "주문 내용을 열지 못해 승인할 수 없어요. 그만두기만 할 수 있어요.",
    );
    await expect(card.getByTestId("approval-financial")).toHaveCount(0);
    await expect(card.getByTestId("approval-args")).toHaveCount(0);
    await expect(card.getByTestId("approval-approve")).toHaveCount(0);
    await expect(card.getByTestId("approval-reject")).toBeEnabled();
  });
}

test("끝나지 않은 금융 줄도 요약을 열지 못하면 인자와 안내 없이 상태만 보인다", async ({
  page,
}) => {
  await openWith(
    page,
    "금융 실행 중 검사",
    financialAction(0, {
      status: "EXECUTING",
      financial: financial({ available: false }),
    }),
  );

  const card = page.getByTestId("approval-card");
  await expect(card).toContainText("실행하는 중이에요");
  await expect(card.getByTestId("approval-financial")).toHaveCount(0);
  await expect(card.getByTestId("approval-financial-unavailable")).toHaveCount(
    0,
  );
  await expect(card.getByTestId("approval-args")).toHaveCount(0);
});

test("같은 도구의 금융 PENDING 줄 둘은 묶이지 않고 두 장으로 보인다", async ({
  page,
}) => {
  await openWithMany(page, "금융 묶지 않음 검사", [
    financialAction(0),
    financialAction(1),
  ]);

  await expect(page.getByTestId("approval-group")).toHaveCount(0);
  await expect(
    page
      .getByTestId("approval-list")
      .locator(":scope > [data-testid=approval-card]"),
  ).toHaveCount(2);
  await expect(page.getByTestId("approval-financial")).toHaveCount(2);
});

test("금융 주문 줄을 대화 흐름에서 승인하고 거절해도 같은 서버 경로로 한 번씩만 보낸다", async ({
  page,
}) => {
  const { state } = await openWithMany(page, "금융 할 일 경로 검사", [
    financialAction(0),
    financialAction(1),
  ]);
  const calls = await routeDecisions(page, state);
  // 화면이 보내는 쓰기 요청을 모두 센다. 승인과 거절 말고 다른 쓰기가 섞이지 않아야 한다.
  const writes: string[] = [];
  page.on("request", (request) => {
    const url = new URL(request.url());
    if (request.method() !== "GET" && url.pathname.startsWith("/api/"))
      writes.push(`${request.method()} ${url.pathname}`);
  });
  const [first, second] = [financialAction(0), financialAction(1)].map(
    (item) => item.actionId as string,
  );
  const cards = page.getByTestId("approval-card");
  await expect(progressLine(page)).toHaveText("확인할 일 2건");

  await cards.first().getByTestId("approval-approve").click();
  await expect(cards).toHaveCount(1);
  await cards.first().getByTestId("approval-reject").click();
  await expect(cards).toHaveCount(0);
  await expect(progressLine(page)).toHaveCount(0);

  expect(calls).toEqual([
    { actionId: first, kind: "approve", body: {} },
    { actionId: second, kind: "reject", body: null },
  ]);
  expect(writes).toEqual([
    `POST /api/connector-actions/${first}/approve`,
    `POST /api/connector-actions/${second}/reject`,
  ]);
});

test("금융 주문 카드에 상한 표시 없이 승인할 수 있다", async ({ page }) => {
  await openWith(page, "금융 주문 카드 검사", financialAction(0));

  await expect(page.getByTestId("approval-financial")).toBeVisible();
  await expect(page.getByText("오늘 남은 한도")).toHaveCount(0);
  await expect(page.getByText("한 건 상한")).toHaveCount(0);
  await expect(page.getByTestId("approval-approve")).toBeEnabled();
});

/** 주문서 준비 줄(구매)의 카드 요약. 합성 값이다. */
function checkout(overrides: Record<string, unknown> = {}) {
  return {
    available: true,
    title: "합성 상품",
    store: "합성몰",
    options: [{ name: "색", value: "검정" }],
    quantity: 2,
    itemAmountKrw: 22000,
    shippingFeeKrw: 3000,
    expectedTotalKrw: 25000,
    regionalExtraFee: false,
    url: "https://smartstore.naver.com/shop/products/1",
    ...overrides,
  };
}

function checkoutAction(overrides: Record<string, unknown> = {}): Action {
  return action({
    actionId: "0f0e0d0c-0b0a-4908-8706-050403020399",
    connectorId: "naver-shopping",
    toolName: "fill_checkout",
    title: "주문서 채우기",
    risk: "PURCHASE",
    grantAllowed: false,
    conversationGrantAllowed: false,
    argsJson: JSON.stringify({ checkout: 1 }),
    checkout: checkout(),
    ...overrides,
  });
}

test("주문서 승인 카드는 상품, 판매처, 옵션, 수량, 금액, 지역 추가 배송비 별도를 보이고 배송지와 결제 수단 칸이 없다", async ({
  page,
}) => {
  await openWith(page, "주문서 카드 검사", checkoutAction());

  const card = page.getByTestId("approval-card");
  const summary = card.getByTestId("approval-checkout");
  await expect(summary).toContainText("합성 상품");
  await expect(summary).toContainText("합성몰");
  await expect(summary).toContainText("옵션 · 색");
  await expect(summary).toContainText("검정");
  await expect(summary).toContainText("2개");
  await expect(summary).toContainText("22,000원");
  await expect(card.getByTestId("approval-checkout-shipping")).toContainText(
    "3,000원 (지역 추가 배송비 별도)",
  );
  await expect(card.getByTestId("approval-checkout-total")).toContainText(
    "25,000원",
  );
  await expect(summary).not.toContainText("배송지");
  await expect(summary).not.toContainText("결제 수단");
  await expect(card.getByTestId("approval-args")).toHaveCount(0);
  await expect(card.getByTestId("approval-approve")).toBeEnabled();
  await expect(card.getByTestId("approval-grant")).toHaveCount(0);
  await expect(card.getByTestId("approval-conversation-grant")).toHaveCount(0);
});

test("요약을 열지 못한 주문서 줄은 승인 단추 없이 거절만 남긴다", async ({
  page,
}) => {
  await openWith(
    page,
    "주문서 요약 없음 검사",
    checkoutAction({ checkout: checkout({ available: false }) }),
  );

  const card = page.getByTestId("approval-card");
  await expect(card.getByTestId("approval-financial-unavailable")).toHaveText(
    "주문서 내용을 열지 못해 승인할 수 없어요. 그만두기만 할 수 있어요.",
  );
  await expect(card.getByTestId("approval-checkout")).toHaveCount(0);
  await expect(card.getByTestId("approval-approve")).toHaveCount(0);
  await expect(card.getByTestId("approval-reject")).toBeEnabled();
});

/** 두 단추가 같은 높이와 폭(1px 이내)이고 44px 이상이며 거절이 왼쪽인지 본다. */
async function expectTwinButtons(reject: Locator, approve: Locator) {
  const rejectBox = (await reject.boundingBox())!;
  const approveBox = (await approve.boundingBox())!;
  expect(Math.abs(rejectBox.width - approveBox.width)).toBeLessThanOrEqual(1);
  expect(Math.abs(rejectBox.height - approveBox.height)).toBeLessThanOrEqual(1);
  expect(rejectBox.height).toBeGreaterThanOrEqual(44);
  expect(rejectBox.x).toBeLessThan(approveBox.x);
}

async function shootApproval(page: Page, card: Locator, testInfo: TestInfo, name: string) {
  await page.mouse.move(0, 0);
  for (const width of [360, 1280]) {
    await page.setViewportSize({ width, height: 900 });
    for (const theme of ["light", "dark"] as const) {
      // 색 전환 도중이 찍히지 않게 전환을 끈다.
      await page.evaluate((dark) => {
        document.documentElement.classList.toggle("dark", dark);
        for (const element of document.querySelectorAll("*"))
          (element as HTMLElement).style.transition = "none";
      }, theme === "dark");
      // 폭을 바꾸면 패널이 다시 그려질 수 있어, 카드가 다시 붙은 뒤 찍힐 때까지 되풀이한다.
      await expect(card).toBeVisible();
      await expect(async () => {
        await card.screenshot({
          path: testInfo.outputPath(`warm-approval-${name}-${width}-${theme}.png`),
        });
      }).toPass();
    }
  }
  await page.evaluate(() => document.documentElement.classList.remove("dark"));
  await page.setViewportSize({ width: 360, height: 780 });
}

test.describe("360px 의 승인 단추 묶음", () => {
  test.beforeEach(async ({ page }) => {
    await page.setViewportSize({ width: 360, height: 780 });
  });

  test("구매 카드는 상품과 합계를 크게, 초록 띠 아래 같은 크기의 그만두기와 주문서까지 채우기를 보인다", async ({
    page,
  }, testInfo) => {
    await openWith(page, "주문서 단추 검사", checkoutAction());
    const card = page.getByTestId("approval-card");
    await expect(card.getByTestId("approval-checkout-title")).toHaveText("합성 상품");
    await expect(card.getByTestId("approval-checkout-title")).toHaveCSS("font-weight", "600");
    await expect(card.getByTestId("approval-checkout-total")).toHaveText("25,000원");
    const totalSize = await card
      .getByTestId("approval-checkout-total")
      .evaluate((node) => parseFloat(getComputedStyle(node).fontSize));
    expect(totalSize).toBeGreaterThanOrEqual(24);
    await expect(card.getByTestId("approval-checkout-band")).toContainText(
      "결제는 직접 해 주세요",
    );
    const reject = card.getByTestId("approval-reject");
    const approve = card.getByTestId("approval-approve");
    await expect(reject).toHaveText("그만두기");
    await expect(approve).toHaveText("주문서까지 채우기");
    await expectTwinButtons(reject, approve);
    // 띠는 단추 위에 있다.
    const band = (await card.getByTestId("approval-checkout-band").boundingBox())!;
    expect(band.y).toBeLessThan((await approve.boundingBox())!.y);
    await shootApproval(page, card, testInfo, "checkout");
  });

  test("금융 매수 카드는 띠 없이 매수 주문 넣기를 보인다", async ({ page }) => {
    await openWith(page, "매수 단추 검사", financialAction(0));
    const card = page.getByTestId("approval-card");
    await expect(card.getByTestId("approval-approve")).toHaveText("매수 주문 넣기");
    await expect(card.getByTestId("approval-checkout-band")).toHaveCount(0);
    await expect(card).not.toContainText("결제는 직접");
    await expectTwinButtons(card.getByTestId("approval-reject"), card.getByTestId("approval-approve"));
  });

  test("일반 승인 카드에는 그만두기와 승인만 같은 크기로 보인다", async ({
    page,
  }) => {
    await openWith(page, "일반 단추 검사", action({ conversationGrantAllowed: true }));
    const card = page.getByTestId("approval-card");
    const reject = card.getByTestId("approval-reject");
    const approve = card.getByTestId("approval-approve");
    await expect(reject).toHaveText("그만두기");
    await expect(approve).toHaveText("승인");
    await expectTwinButtons(reject, approve);
    await expect(card.getByTestId("approval-conversation-grant")).toHaveCount(0);
    await expect(card.getByTestId("approval-grant")).toHaveCount(0);
  });

  test("승인할 수 없는 줄은 그만두기 하나가 단추 줄의 폭을 채운다", async ({ page }) => {
    await openWith(
      page,
      "막힌 단추 검사",
      action({ argsJson: JSON.stringify({ token: "[가림]" }), hiddenArgs: true }),
    );
    const card = page.getByTestId("approval-card");
    await expect(card.getByTestId("approval-approve")).toHaveCount(0);
    const reject = (await card.getByTestId("approval-reject").boundingBox())!;
    const row = (await card.getByTestId("approval-decision").boundingBox())!;
    expect(Math.abs(reject.width - row.width)).toBeLessThanOrEqual(1);
    expect(reject.height).toBeGreaterThanOrEqual(44);
  });
});

test("브라우저 차례를 기다리는 승인 줄은 단추 없이 「끝나면 바로 실행해요」 를, 너무 오래 기다린 줄은 다시 승인하라는 글과 단추를 보인다", async ({
  page,
}) => {
  const { state } = await openWith(
    page,
    "브라우저 차례",
    action({ browserQueue: { state: "QUEUED", ahead: 1 } }),
  );
  const card = page.getByTestId("approval-card");
  await expect(card.getByTestId("approval-browser-queue")).toHaveText(
    "다른 작업이 브라우저를 쓰는 중이에요. 끝나면 바로 실행해요",
  );
  await expect(card.getByRole("button", { name: /승인/ })).toHaveCount(0);

  state.actions = [action({ browserQueue: { state: "GAVE_UP", ahead: 0 } })];
  await page.reload();
  await expect(card.getByTestId("approval-browser-queue")).toHaveText(
    "브라우저를 쓸 수 없어 실행하지 못했어요. 다시 승인해 주세요",
  );
  await expect(card.getByRole("button", { name: /승인/ }).first()).toBeVisible();
});
