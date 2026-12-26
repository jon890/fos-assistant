import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 대화에서 시작해 비서가 내린 제안의 한 줄과 되돌리기를 본다(attention flow 「대화에서 시작한 제안」).
 *
 * <p>목록과 되돌리기는 대역 응답으로 준다. 서버가 제안을 내리고 되돌리는 규칙은 backend 통합 테스트가 본다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };
type Start = { followUpId: string; answerExecutionId: number; title: string };

function followUpId(n: number) {
  return `0190f5b4-0000-7000-8000-0000000002${String(n).padStart(2, "0")}`;
}

async function openRoom(page: Page, testInfo: TestInfo): Promise<string> {
  const profile = `started${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name: "대화 시작 사람" };
  await setSession(page.context(), ADMIN);
  const added = await page.request.post("/api/admin/people", {
    data: {
      email: person.email,
      displayName: person.name,
      hermesProfile: profile,
    },
  });
  expect(added.ok(), `사람을 더하지 못했다: ${added.status()}`).toBeTruthy();
  await setSession(page.context(), person);
  expect((await page.request.get("/api/me")).ok()).toBeTruthy();
  await page.goto("/");
  await expect(page).toHaveURL(CONVERSATION_URL);
  return new URL(page.url()).pathname.split("/").at(-1)!;
}

/** 메시지를 보내 답 하나를 받고 그 답의 실행 번호를 돌려준다. */
async function answerOnce(page: Page, roomId: string): Promise<number> {
  const composer = page.getByRole("textbox", { name: "메시지" });
  await composer.fill("책 반납하는 날 좀 알려 줘.");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  const { messages } = (await (
    await page.request.get(`/api/chat/conversations/${roomId}/messages/page`)
  ).json()) as { messages: { role: string; executionId: number | null }[] };
  const answer = messages.filter((row) => row.role === "ASSISTANT").at(-1);
  expect(answer?.executionId, "답의 실행 번호가 없다").toBeTruthy();
  return answer!.executionId!;
}

/** 내린 제안 목록을 대역한다. `starts` 를 고치면 다음 읽기부터 그 값을 준다. */
async function routeStarts(
  page: Page,
  roomId: string,
  holder: { starts: Start[] },
) {
  await page.route(
    `**/api/chat/conversations/${roomId}/follow-up-chat-starts`,
    (route: Route) => route.fulfill({ json: holder.starts }),
  );
}

test("내린 제안은 그 답 아래 한 줄로 보이고, 되돌리면 그 줄만 없어진다. 숨은 답의 줄은 그리지 않는다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const holder: { starts: Start[] } = { starts: [] };
  await routeStarts(page, roomId, holder);
  const answer = await answerOnce(page, roomId);
  holder.starts = [
    { followUpId: followUpId(1), answerExecutionId: answer, title: "책 반납" },
    { followUpId: followUpId(2), answerExecutionId: answer, title: "공과금" },
    {
      followUpId: followUpId(3),
      answerExecutionId: 9_999_999,
      title: "숨은 답",
    },
  ];
  const undone: string[] = [];
  await page.route(
    "**/api/follow-ups/*/chat-starts/*/undo",
    async (route: Route) => {
      const parts = new URL(route.request().url()).pathname.split("/");
      undone.push(`${parts.at(-4)}:${parts.at(-2)}`);
      holder.starts = holder.starts.filter(
        (start) => start.followUpId !== parts.at(-4),
      );
      await route.fulfill({
        json: { id: parts.at(-4), title: "책 반납", status: "PROPOSED" },
      });
    },
  );
  await page.reload();

  const lines = page
    .getByTestId("message-scroll")
    .getByTestId("follow-up-chat-start");
  await expect(lines).toHaveCount(2);
  await expect(lines.first()).toContainText(
    "대화에서 시작해 제안을 내렸어요 · 책 반납",
  );
  await lines.first().getByRole("button", { name: "되돌리기" }).click();

  await expect(lines).toHaveCount(1);
  await expect(lines).toContainText("공과금");
  expect(undone).toEqual([`${followUpId(1)}:${answer}`]);
});

test("되돌리지 못하면 줄 아래에 까닭을 알리고 단추를 남긴다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const holder: { starts: Start[] } = { starts: [] };
  await routeStarts(page, roomId, holder);
  const answer = await answerOnce(page, roomId);
  holder.starts = [
    { followUpId: followUpId(1), answerExecutionId: answer, title: "책 반납" },
  ];
  await page.route("**/api/follow-ups/*/chat-starts/*/undo", (route: Route) =>
    route.fulfill({
      status: 409,
      json: { code: "FOLLOW_UP_STATE_CONFLICT", message: "" },
    }),
  );
  await page.reload();

  const line = page
    .getByTestId("message-scroll")
    .getByTestId("follow-up-chat-start");
  await line.getByRole("button", { name: "되돌리기" }).click();

  await expect(line).toContainText("되돌리지 못했어요.");
  await expect(line.getByRole("button", { name: "되돌리기" })).toBeEnabled();
});
