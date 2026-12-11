import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";
import { asPage } from "./message-pages.ts";

/**
 * 사람이 없을 때 생긴 결과가 기본 대화에 남은 줄을 그리는지 본다(single-chat-ui 스펙 REQ13, REQ4).
 *
 * <p>옮긴 줄과 알림 줄, 조용히 끝난 예약 turn 을 서버가 남기는 일은 backend 통합 테스트가 본다. 여기서는 그 줄이 든 이력을 그리는 것만
 * 본다. 이력 응답 끝에 서버가 남기는 모양의 줄을 더한다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };

async function signInAsNewPerson(page: Page, testInfo: TestInfo) {
  const profile = `results${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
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

function line(
  base: Record<string, unknown>,
  id: number,
  role: string,
  content: string,
  extra: Record<string, unknown> = {},
) {
  return {
    ...base,
    id,
    role,
    content,
    senderName: role === "USER" ? base.senderName : null,
    executionId: role === "ASSISTANT" ? 9_100 + id : null,
    status: role === "ASSISTANT" ? "SUCCEEDED" : null,
    replacesMessageId: null,
    delegations: [],
    deliveredResults: [],
    attachments: [],
    artifacts: [],
    reply: null,
    notice: null,
    ...extra,
  };
}

test("옮긴 줄은 첫 줄과 「펼쳐 보기」 로, 알림 줄은 갈 곳 링크와, 조용히 끝난 예약 turn 은 한 줄로 보인다", async ({
  page,
}, testInfo) => {
  await signInAsNewPerson(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = new URL(page.url()).pathname.split("/").at(-1);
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
      const base = turns[0]!;
      // 조용히 끝난 예약 turn 은 사람의 질문보다 앞에 있었던 것으로 둔다. 화면은 번호 순서로 그린다
      const first = Math.min(...turns.map((turn) => turn.id as number)) - 3;
      await route.fulfill({
        response,
        json: asPage([
          line(base, first, "SYSTEM", "예약 작업 「뉴스」 을 시작했어요"),
          line(base, first + 1, "USER", "오늘 뉴스를 정리해 줘"),
          line(base, first + 2, "ASSISTANT", "[SILENT]"),
          ...turns,
          line(
            base,
            9_000_000_010,
            "SYSTEM",
            // 본문의 결과 블록은 답과 같은 결과 카드로 그린다(warm-companion 설계 "결과 블록(PR3)").
            '[옮긴 결과] 「Gmail 담당」 이 새 메일을 살펴봤어요\n\n**새 메일 둘**이 왔어요\n\n<result title="새 메일">\n<item emoji="📧" note="오늘 오전">학교 알림</item>\n</result>',
          ),
          line(base, 9_000_000_011, "SYSTEM", "Gmail 다시 연결이 필요해요", {
            notice: {
              kind: "CONNECTOR_RECONNECT_REQUIRED",
              targetType: "CONNECTIONS",
              targetId: null,
            },
          }),
        ]),
      });
    },
  );
  await page.reload();

  await expect(
    page.getByText("예약 작업 「뉴스」 · 알릴 것이 없어 조용히 끝났어요"),
  ).toBeVisible();
  await expect(page.getByText("[SILENT]")).toHaveCount(0);
  await expect(page.getByText("오늘 뉴스를 정리해 줘")).toHaveCount(0);

  const transfer = page.getByTestId("room-transfer");
  await expect(transfer).toContainText(
    "「Gmail 담당」 이 새 메일을 살펴봤어요 · 펼쳐 보기",
  );
  await expect(transfer.getByText("새 메일 둘")).toBeHidden();
  await transfer.getByText("펼쳐 보기").click();
  await expect(
    transfer.locator("strong", { hasText: "새 메일 둘" }),
  ).toBeVisible();
  await expect(transfer.getByTestId("result-card")).toHaveAttribute(
    "data-layout",
    "lines",
  );
  await expect(transfer.getByTestId("result-card")).toContainText("학교 알림");
  await expect(transfer).not.toContainText("<result");
  await transfer.getByTestId("room-transfer-reply").click();
  await expect(page.getByTestId("reply-chip")).toContainText(
    "「Gmail 담당」 이 새 메일을 살펴봤어요",
  );

  await expect(page.getByTestId("room-notice-link")).toHaveAttribute(
    "href",
    "/connections",
  );
});

test("대화 단위 SSE 로 온 알림 줄은 이력을 다시 읽기 전에도 갈 곳 링크가 있다", async ({
  page,
}, testInfo) => {
  await signInAsNewPerson(page, testInfo);
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  const roomId = new URL(page.url()).pathname.split("/").at(-1)!;
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("오늘 할 일 알려 줘");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);

  let firstMessagesServed!: () => void;
  const messagesServed = new Promise<void>((resolve) => {
    firstMessagesServed = resolve;
  });
  await page.route(
    `**/api/chat/conversations/${roomId}/messages/page*`,
    async (route: Route) => {
      await route.continue();
      firstMessagesServed();
    },
  );
  let requests = 0;
  await page.route(
    `**/api/chat/conversations/${roomId}/events`,
    async (route: Route) => {
      requests += 1;
      if (requests === 1) {
        await messagesServed;
        const event = {
          type: "system",
          conversationId: roomId,
          messageId: 9_000_000_020,
          text: "Gmail 다시 연결이 필요해요",
          notice: {
            kind: "CONNECTOR_RECONNECT_REQUIRED",
            targetType: "CONNECTIONS",
            targetId: null,
          },
        };
        await route.fulfill({
          status: 200,
          headers: {
            "Content-Type": "text/event-stream; charset=utf-8",
            "Cache-Control": "no-cache",
          },
          body: `data: ${JSON.stringify(event)}\n\n`,
        });
        return;
      }
      await new Promise(() => {});
    },
  );
  await page.reload();

  await expect(page.getByTestId("room-notice-link")).toHaveAttribute(
    "href",
    "/connections",
  );
});
