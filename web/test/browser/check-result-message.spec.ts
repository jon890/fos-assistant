import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

/**
 * 기본 대화의 살펴보기 결과 메시지를 그리는지 본다(check-result-message 스펙 REQ1, REQ3, REQ4, REQ5, REQ6, REQ8, REQ9).
 *
 * <p>결과 메시지의 줄을 서버가 만드는 규칙은 살펴보기가 결과 메시지를 쓰는 다음 PR 의 backend 테스트가 본다. 여기서는 서버가 남기는
 * 모양의 줄을 이력 응답 끝에 더해 화면이 그리는 것만 본다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };
const ROOT = 9_300_001;
const SPOT = "0190f5b4-0000-7000-8000-00000000a001";
const ICON =
  "data:image/svg+xml;base64,PHN2ZyB4bWxucz0iaHR0cDovL3d3dy53My5vcmcvMjAwMC9zdmciLz4=";

const finding = (title: string, url: string | null) => ({
  type: "FINDING",
  text: title,
  source: { kind: "PLUGIN", connectorId: "gmail", title: "Gmail" },
  ...(url ? { link: { kind: "ORIGINAL", url } } : {}),
});

/** 발견 5건, 질문 하나, 확인하지 못한 출처 둘, 승인 하나, 제안 둘을 담은 결과 메시지다. 서버가 쓰는 모양과 같다 */
const RESULT = {
  v: 1,
  kind: "CHECK",
  agent: {
    code: "career-helper",
    name: "커리어 담당",
    icon: null,
    color: null,
  },
  lines: [
    {
      type: "CHECKED",
      text: "Gmail 새 메일 5건을 확인했어요",
      source: { kind: "PLUGIN", connectorId: "gmail", title: "Gmail" },
    },
    { type: "CHECKED", text: "웹을 확인했어요", source: { kind: "WEB" } },
    finding("배송이 3일 늦어진다는 메일", "https://mail.example.test/m1"),
    finding(
      "[여기를 누르세요](https://evil.example.test) 카드 결제 확인",
      null,
    ),
    finding("면접 일정 안내", "https://mail.example.test/m3"),
    { type: "FINDING_MORE", text: "외 2건" },
    { type: "QUESTION", text: "이 주문을 취소할지 알려 주세요" },
    {
      type: "SOURCE_FAILURE",
      text: "네이버 쇼핑을 확인하지 못했어요",
      source: {
        kind: "PLUGIN",
        connectorId: "naver-shopping",
        title: "네이버 쇼핑",
      },
      link: { kind: "CONNECTIONS" },
    },
    {
      type: "SOURCE_FAILURE",
      text: "사내 위키 응답이 늦었어요",
      source: { kind: "WARNING" },
    },
    {
      type: "APPROVALS",
      text: "승인을 기다리는 일 1건",
      link: { kind: "APPROVAL", conversationId: SPOT },
    },
    { type: "SUGGESTIONS", text: "할 일 2건을 제안했어요" },
  ],
  rootExecutionId: ROOT,
  detail: [
    "**새로 알릴 것**",
    "",
    ...[1, 2, 3, 4, 5].map((n) => `- 발견 ${n} · 왜 중요한지: 마감이 가까워요`),
  ].join("\n"),
};

async function signInAsNewPerson(page: Page, testInfo: TestInfo) {
  const profile = `checkres${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name: "결과 사람" };
  await setSession(page.context(), ADMIN);
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: person.email,
      displayName: person.name,
      hermesProfile: profile,
    },
  });
  expect(
    added.ok(),
    `사람을 더하지 못했다: ${added.status()} ${await added.text()}`,
  ).toBeTruthy();
  await setSession(page.context(), person);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
}

function line(base: Record<string, unknown>, id: number, content: string) {
  return {
    ...base,
    id,
    role: "SYSTEM",
    content,
    senderName: null,
    executionId: null,
    status: null,
    replacesMessageId: null,
    delegations: [],
    deliveredResults: [],
    attachments: [],
    artifacts: [],
    reply: null,
    notice: null,
  };
}

/** 누르면 보낼 글이다. 줄바꿈과 Markdown 기호를 그대로 보이는지 함께 본다 */
const START_TEXT =
  "배송 지연 문의에 답장 초안을 써 줘.\n**보내기 전에** 나에게 보여 줘";

function suggestion(id: string, title: string, status: "PROPOSED" | "OPEN") {
  return {
    id,
    title,
    status,
    dueAt: null,
    waiting: false,
    conversationId: null,
    proposed: true,
    createdAt: "2026-12-04T00:00:00Z",
    acceptedAt: status === "OPEN" ? "2026-12-04T00:01:00Z" : null,
    closedAt: null,
    startText: START_TEXT,
    proposal: {
      reason: "고객이 이틀째 답을 기다려요. [여기](https://evil.example.test)",
      source: "Gmail",
      offer: "답장 초안을 써서 보여 드려요.",
    },
  };
}

/** 기본 대화를 열고 이력 끝에 결과 메시지와 읽지 못한 결과 메시지를 더한다. 제안 두 건과 플러그인 아이콘도 대역으로 준다 */
async function openRoomWithResult(page: Page, testInfo: TestInfo) {
  await signInAsNewPerson(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = new URL(page.url()).pathname.split("/").at(-1)!;
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("오늘 날씨 어때?");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);

  await page.route(
    `**/api/chat/conversations/${roomId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      await route.fulfill({
        response,
        json: asPage([
          ...turns,
          line(
            turns[0]!,
            9_000_000_030,
            `[결과 메시지] ${JSON.stringify(RESULT)}`,
          ),
          line(turns[0]!, 9_000_000_031, "[결과 메시지] {깨진"),
        ]),
      });
    },
  );
  const statuses: Record<string, "PROPOSED" | "OPEN"> = {
    s1: "PROPOSED",
    s2: "PROPOSED",
  };
  const ids = {
    s1: "0190f5b4-0000-7000-8000-00000000b001",
    s2: "0190f5b4-0000-7000-8000-00000000b002",
  };
  await page.route(
    `**/api/chat/conversations/${roomId}/tasks`,
    (route: Route) =>
      route.fulfill({
        json: {
          cards: [],
          recheckAt: null,
          elsewhere: [
            {
              conversationId: SPOT,
              title: "주문 살펴보기",
              approvals: 1,
              handoffs: 0,
            },
          ],
        },
      }),
  );
  await page.route(
    `**/api/chat/conversations/${roomId}/follow-ups`,
    (route: Route) =>
      route.fulfill({
        json: [
          {
            followUp: suggestion(
              ids.s1,
              "배송 지연 문의 답장하기",
              statuses.s1!,
            ),
            answerExecutionId: ROOT,
          },
          {
            followUp: suggestion(ids.s2, "카드 결제 확인하기", statuses.s2!),
            answerExecutionId: ROOT,
          },
        ].filter((row) => !rejected.has(row.followUp.id)),
      }),
  );
  await page.route(`**/api/follow-ups/${ids.s1}/start`, (route: Route) => {
    expect(
      route.request().postDataJSON(),
      "글 없이 제안을 눌렀다고만 알린다",
    ).toEqual({ proposal: true });
    statuses.s1 = "OPEN";
    return route.fulfill({
      json: { outcome: "STARTED", conversationId: roomId },
    });
  });
  const rejected = new Set<string>();
  await page.route(`**/api/follow-ups/${ids.s2}/reject`, (route: Route) => {
    rejected.add(ids.s2);
    return route.fulfill({
      json: suggestion(ids.s2, "카드 결제 확인하기", "PROPOSED"),
    });
  });
  await page.route("**/api/connectors/icons", (route: Route) =>
    route.fulfill({
      json: [{ id: "naver-shopping", title: "네이버 쇼핑", icon: ICON }],
    }),
  );
  await page.reload();
  return page.getByTestId("result-message").first();
}

test("살펴보기 결과는 에이전트 이름표를 단 메시지로 출처 아이콘 줄과 링크를 보이고, 회색 접힌 줄이 아니다 @both", async ({
  page,
}, testInfo) => {
  const result = await openRoomWithResult(page, testInfo);

  // REQ1: 이름표를 단 메시지이고 회색 접힌 줄과 "살펴봤어요" 글이 없다
  await expect(result.getByTestId("answer-agent-name")).toHaveText(
    "커리어 담당",
  );
  await expect(page.getByTestId("room-transfer")).toHaveCount(0);
  await expect(page.getByText("살펴봤어요")).toHaveCount(0);

  const lines = result.getByTestId("result-line");
  // REQ3: 발견 줄 3개와 "외 2건", 원문 링크는 판정을 통과한 주소로 간다
  await expect(lines.and(page.locator('[data-type="FINDING"]'))).toHaveCount(3);
  await expect(
    lines.and(page.locator('[data-type="FINDING_MORE"]')),
  ).toHaveText("외 2건");
  await expect(
    lines.filter({ hasText: "배송이 3일" }).getByTestId("result-line-link"),
  ).toHaveAttribute("href", "https://mail.example.test/m1");
  // REQ8: 모델 글의 Markdown 링크는 평문이고 링크가 아니다
  const markdown = lines.filter({ hasText: "카드 결제 확인" });
  await expect(markdown).toContainText(
    "[여기를 누르세요](https://evil.example.test)",
  );
  await expect(markdown.locator("a")).toHaveCount(0);

  // REQ4: 질문 글이 보인다
  await expect(lines.and(page.locator('[data-type="QUESTION"]'))).toHaveText(
    "이 주문을 취소할지 알려 주세요",
  );

  // REQ6: 플러그인을 아는 실패는 그 아이콘과 연결 화면 링크, 모르는 실패는 경고 표시만이고 링크가 없다
  const naver = lines.filter({ hasText: "네이버 쇼핑을 확인하지 못했어요" });
  await expect(naver.getByTestId("result-line-icon")).toHaveAttribute(
    "data-connector",
    "naver-shopping",
  );
  await expect(naver.getByTestId("connector-icon")).toHaveAttribute(
    "src",
    ICON,
  );
  await expect(naver.getByTestId("result-line-link")).toHaveAttribute(
    "href",
    "/connections",
  );
  const unknown = lines.filter({ hasText: "사내 위키 응답이 늦었어요" });
  await expect(unknown.getByTestId("result-line-icon")).toHaveAttribute(
    "data-kind",
    "WARNING",
  );
  await expect(unknown.getByTestId("result-line-link")).toHaveCount(0);

  // REQ9: 승인 줄의 링크는 승인 카드가 보이는 자리로 간다
  await expect(
    lines
      .filter({ hasText: "승인을 기다리는 일 1건" })
      .getByTestId("result-line-link"),
  ).toHaveAttribute("href", `?todo=${SPOT}`);

  // 웹 출처는 종류 아이콘이다
  await expect(
    lines
      .filter({ hasText: "웹을 확인했어요" })
      .getByTestId("result-line-icon"),
  ).toHaveAttribute("data-kind", "WEB");

  // 자세히 보기를 펼치면 발견 5건과 이유가 보인다
  await expect(result.getByTestId("result-detail")).toHaveCount(0);
  await result.getByTestId("result-detail-toggle").click();
  const detail = result.getByTestId("result-detail");
  await expect(detail.getByRole("listitem")).toHaveCount(5);
  await expect(detail).toContainText("왜 중요한지");

  // 읽지 못한 결과 메시지는 결과를 보이지 못했다는 글이다
  await expect(page.getByTestId("result-message").last()).toContainText(
    "결과를 보이지 못했어요",
  );

  const room = page.url();
  await result.getByRole("link", { name: "승인 카드로 가기" }).click();
  await expect(page).toHaveURL(room);
  await expect(
    page
      .getByTestId("elsewhere-conversation")
      .filter({ hasText: "주문 살펴보기" }),
  ).toBeInViewport();
});

test("결과 메시지 아래에 그 살펴보기의 제안 카드가 까닭과 보낼 글을 그대로 보이고, 바로 진행하면 챙기는 할 일이 되며 필요 없다고 하면 빠지고, 답장하기는 그 결과를 집는다 @both", async ({
  page,
}, testInfo) => {
  const result = await openRoomWithResult(page, testInfo);

  // REQ5: 제안 줄과 그 아래 카드 2장, 대화 맨 아래에는 같은 카드가 없다
  await expect(
    result
      .getByTestId("result-line")
      .filter({ hasText: "할 일 2건을 제안했어요" }),
  ).toBeVisible();
  const cards = result.getByTestId("follow-up-card");
  await expect(cards).toHaveCount(2);
  await expect(page.getByTestId("follow-up-card")).toHaveCount(2);
  const first = cards.filter({ hasText: "배송 지연 문의 답장하기" });
  await expect(first).toContainText("이어서 할 일 · Gmail에서 봤어요");
  await expect(first.getByTestId("follow-up-offer")).toHaveText(
    "답장 초안을 써서 보여 드려요.",
  );
  // 모델이 쓴 글은 평문이라 링크와 굵은 글씨가 되지 않는다
  await expect(first.getByTestId("follow-up-reason")).toContainText(
    "[여기](https://evil.example.test)",
  );
  const text = first.getByTestId("follow-up-start-text");
  expect(await text.textContent()).toBe(START_TEXT);
  await expect(first.locator("a, strong")).toHaveCount(0);
  await expect(first.getByRole("button")).toHaveText([
    "지금 바로 진행하기",
    "필요 없어요",
  ]);
  await first.getByRole("button", { name: "지금 바로 진행하기" }).click();
  await expect(first).toContainText("챙기는 할 일");

  const second = cards.filter({ hasText: "카드 결제 확인하기" });
  await second.getByRole("button", { name: "필요 없어요" }).click();
  await expect(second).toHaveCount(0);

  // REQ4: 답장하기를 누르면 그 결과를 집은 답장 표시가 생기고 JSON 이 아닌 글이다
  await result.getByTestId("result-reply").click();
  const chip = page.getByTestId("reply-chip");
  await expect(chip).toContainText("커리어 담당의 결과");
  await expect(chip).not.toContainText('"lines"');
});

/** 승인 뒤 점검 자리에서 이어진 답에 결과 블록이 없거나 블록에 요약만 있을 때의 결과 메시지다(REQ12). 서버가 쓰는 모양과 같다 */
const checkAnswer = (detail: string) => ({
  v: 1,
  kind: "CHECK_ANSWER",
  agent: {
    code: "career-helper",
    name: "커리어 담당",
    icon: null,
    color: null,
  },
  lines: [],
  rootExecutionId: ROOT + 1,
  detail,
});

const LONG_ANSWER = [
  "승인한 메일을 보냈어요. 받는 사람이 회신하면 다음 살펴보기에서 알려 드릴게요.",
  "",
  "보낸 메일에는 면접 일정 변경 요청과 가능한 시간 세 가지를 넣었어요. 상대가 고른 시간이 오면 일정에 넣을지 다시 물어볼게요.",
  "",
  "그 사이 새로 온 메일은 없었고, 지원한 회사의 공고도 그대로였어요.",
  "",
  "마지막 문장은 자세히 보기에서만 보여요.",
].join("\n");

const LIST_ANSWER = [
  "- 보낸 메일: 면접 일정 변경 요청",
  "- 받는 사람: 채용 담당자",
  "- 넣은 시간: 화요일 오전, 수요일 오후, 목요일 오전",
  "- 다음 할 일: 회신이 오면 일정에 넣을지 묻기",
  "- 목록 끝 문장은 자세히 보기에서만 보여요",
].join("\n");

const CARD_ANSWER = [
  "<ask>",
  "<question>답장도 보낼까요?</question>",
  "<option>네</option>",
  "<option>아니요</option>",
  "</ask>",
  "",
  "카드 뒤의 글",
].join("\n");

test("승인 뒤 이어진 답은 이름표를 단 결과 메시지로 앞부분을 세 줄 높이까지 보이고, 카드로 시작하는 답은 앞부분과 카드를 바로 보이지 않는다 @both", async ({
  page,
}, testInfo) => {
  await signInAsNewPerson(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = new URL(page.url()).pathname.split("/").at(-1)!;
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("오늘 날씨 어때?");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  await page.route(
    `**/api/chat/conversations/${roomId}/messages/page*`,
    async (route: Route) => {
      const response = await route.fetch();
      const turns = (await response.json()).messages as Record<
        string,
        unknown
      >[];
      await route.fulfill({
        response,
        json: asPage([
          ...turns,
          line(
            turns[0]!,
            9_000_000_040,
            `[결과 메시지] ${JSON.stringify(checkAnswer(LONG_ANSWER))}`,
          ),
          line(
            turns[0]!,
            9_000_000_041,
            `[결과 메시지] ${JSON.stringify(checkAnswer(LIST_ANSWER))}`,
          ),
          line(
            turns[0]!,
            9_000_000_042,
            `[결과 메시지] ${JSON.stringify(checkAnswer(CARD_ANSWER))}`,
          ),
        ]),
      });
    },
  );
  await page.reload();

  const results = page.getByTestId("result-message");
  await expect(results).toHaveCount(3);
  await expect(page.getByTestId("room-transfer")).toHaveCount(0);
  await expect(page.getByText("그 대화 열기")).toHaveCount(0);

  for (const index of [0, 1]) {
    const result = results.nth(index);
    await expect(result.getByTestId("answer-agent-name")).toHaveText(
      "커리어 담당",
    );
    await expect(result.getByTestId("result-line")).toHaveCount(0);
    // 앞부분은 화면 폭으로 접힌 세 줄 높이다. 첫 문단 위 여백 없이 세 줄이 온전히 보인다
    const excerpt = result.getByTestId("result-excerpt");
    const { height, lineHeight } = await excerpt.evaluate((element) => ({
      height: element.getBoundingClientRect().height,
      lineHeight: Number.parseFloat(getComputedStyle(element).lineHeight),
    }));
    expect(
      height,
      `앞부분 높이 ${height}px, 줄 높이 ${lineHeight}px`,
    ).toBeLessThanOrEqual(lineHeight * 3 + 0.5);
    expect(
      height,
      `앞부분 높이 ${height}px, 줄 높이 ${lineHeight}px`,
    ).toBeGreaterThanOrEqual(lineHeight * 2.5);
    await result.getByTestId("result-detail-toggle").click();
    await expect(result.getByTestId("result-detail")).toContainText(
      "자세히 보기에서만 보여요",
    );
  }

  // 카드로 시작하는 답은 바로 보이는 글이 없고, 카드 단추는 자세히 보기 안에만 있다
  const card = results.nth(2);
  await expect(card.getByTestId("result-excerpt")).toHaveCount(0);
  await expect(card.getByRole("button", { name: "네" })).toHaveCount(0);
  await card.getByTestId("result-detail-toggle").click();
  await expect(card.getByTestId("result-detail")).toContainText("카드 뒤의 글");
});
