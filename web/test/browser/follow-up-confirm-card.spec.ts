import { CONVERSATION_URL, expect, setSession, test } from "./fixtures.ts";
import { TEST_EMAIL } from "./settings.ts";
import type {
  Page,
  Route,
  TestInfo,
} from "../../node_modules/@playwright/test/index.js";

/**
 * 대화의 할 일 끝내기 확인 카드를 본다(follow-up-confirm-card 스펙 REQ1, REQ2, REQ4, REQ5, 설계 「화면」).
 *
 * <p>카드 목록과 두 단추의 응답은 대역 응답으로 준다. 서버가 카드 상태를 정하는 규칙과 거절은 backend 통합 테스트가 본다.
 */

const ADMIN = { email: TEST_EMAIL, name: "브라우저 테스트" };
type State = "ASK" | "KEPT" | "DONE" | "DROPPED" | "UNDONE" | "MISSING";
type Card = {
  followUpId: string;
  answerExecutionId: number;
  state: State;
  title: string | null;
  dueAt: string | null;
};

/** 이 대화에 보이지 않는 답(다시 생성으로 숨은 버전)의 실행 번호다. */
const HIDDEN_ANSWER = 9_999_999;

function followUpId(n: number) {
  return `0190f5b4-0000-7000-8000-0000000001${String(n).padStart(2, "0")}`;
}

async function openRoom(page: Page, testInfo: TestInfo): Promise<string> {
  const profile = `confirm${Date.now().toString(36)}${testInfo.project.name.replace(/[^a-z0-9]/g, "")}`;
  const person = { email: `${profile}@example.com`, name: "확인 카드 사람" };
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
  await composer.fill("우산 챙겼어. 그 할 일 끝내 줘.");
  await composer.press("Enter");
  await expect(page.getByTestId("assistant-message")).toHaveCount(1);
  // 말풍선은 답이 저장되기 전에도 보이므로 저장된 답이 읽힐 때까지 기다린다.
  let executionId: number | null = null;
  await expect
    .poll(
      async () => {
        const { messages } = (await (
          await page.request.get(
            `/api/chat/conversations/${roomId}/messages/page`,
          )
        ).json()) as {
          messages: { role: string; executionId: number | null }[];
        };
        executionId =
          messages.filter((row) => row.role === "ASSISTANT").at(-1)
            ?.executionId ?? null;
        return executionId;
      },
      { message: "답의 실행 번호가 없다" },
    )
    .toBeTruthy();
  return executionId!;
}

/** 카드 목록을 대역한다. `cards` 를 고치면 다음 읽기부터 그 값을 준다. */
async function routeCards(
  page: Page,
  roomId: string,
  holder: { cards: Card[] },
) {
  await page.route(
    `**/api/chat/conversations/${roomId}/follow-up-confirms`,
    (route: Route) => route.fulfill({ json: holder.cards }),
  );
}

const flowCards = (page: Page) =>
  page.getByTestId("message-scroll").getByTestId("follow-up-confirm-card");

test("답 아래 확인 카드는 여섯 상태를 그리고, 물음(ASK) 카드에만 「다 했어요」 와 「아직이에요」 단추가 있다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const holder: { cards: Card[] } = { cards: [] };
  await routeCards(page, roomId, holder);
  const answer = await answerOnce(page, roomId);
  // 빈 목록이면 아무것도 그리지 않는다(설계 「배포 순서」). 읽기 응답을 받은 뒤에 센다.
  const emptyRead = page.waitForResponse((response) =>
    response
      .url()
      .endsWith(`/api/chat/conversations/${roomId}/follow-up-confirms`),
  );
  await page.reload();
  await emptyRead;
  await expect(page.getByTestId("message-scroll")).toBeVisible();
  await expect(flowCards(page)).toHaveCount(0);

  const states: State[] = [
    "ASK",
    "KEPT",
    "DONE",
    "DROPPED",
    "UNDONE",
    "MISSING",
  ];
  holder.cards = states.map((state, index) => ({
    followUpId: followUpId(index + 1),
    answerExecutionId: answer,
    state,
    title: state === "MISSING" ? null : `할 일 ${state}`,
    dueAt: state === "ASK" ? "2099-12-24T00:00:00Z" : null,
  }));
  await page.reload();

  const cards = flowCards(page);
  await expect(cards).toHaveCount(6);
  const ask = cards.and(page.locator('[data-confirm-state="ASK"]'));
  await expect(ask).toContainText("이 할 일은 다 하셨나요?");
  // 제목과 기한은 목록 응답의 할 일 값이다(REQ4).
  await expect(ask).toContainText("할 일 ASK");
  await expect(ask).toContainText("기한");
  await expect(
    ask.getByRole("button", { name: "다 했어요", exact: true }),
  ).toBeVisible();
  await expect(ask.getByRole("button", { name: "아직이에요" })).toBeVisible();

  const settled: [State, string][] = [
    ["KEPT", "할 일 목록에 그대로 있어요"],
    ["DONE", "다 한 일로 옮겼어요"],
    ["DROPPED", "그만둔 할 일이에요"],
    ["UNDONE", "되돌린 제안이에요"],
    ["MISSING", "지워진 할 일이에요"],
  ];
  for (const [state, text] of settled) {
    const card = cards.and(page.locator(`[data-confirm-state="${state}"]`));
    await expect(card.getByTestId("follow-up-confirm-result")).toHaveText(text);
    await expect(card.getByRole("button")).toHaveCount(0);
  }
  await expect(
    cards.and(page.locator('[data-confirm-state="DONE"]')),
  ).toContainText("할 일 DONE");
});

test("「다 했어요」 는 할 일 끝냄 API 를 부르고 다시 읽어 다 한 일로 옮겼다고, 「아직이에요」 는 그대로 둠 API 를 부르고 목록에 그대로 있다고 보인다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const holder: { cards: Card[] } = { cards: [] };
  await routeCards(page, roomId, holder);
  const answer = await answerOnce(page, roomId);
  holder.cards = [
    {
      followUpId: followUpId(1),
      answerExecutionId: answer,
      state: "ASK",
      title: "우산 챙기기",
      dueAt: null,
    },
    {
      followUpId: followUpId(2),
      answerExecutionId: answer,
      state: "ASK",
      title: "병원 예약",
      dueAt: null,
    },
  ];
  const done: string[] = [];
  await page.route("**/api/follow-ups/*/done", async (route: Route) => {
    const id = new URL(route.request().url()).pathname.split("/").at(-2)!;
    done.push(id);
    holder.cards = holder.cards.map((card) =>
      card.followUpId === id ? { ...card, state: "DONE" } : card,
    );
    await route.fulfill({ json: { id, title: "우산 챙기기", status: "DONE" } });
  });
  const kept: string[] = [];
  await page.route(
    "**/api/follow-ups/*/confirms/*/keep",
    async (route: Route) => {
      const parts = new URL(route.request().url()).pathname.split("/");
      kept.push(`${parts.at(-4)}:${parts.at(-2)}`);
      holder.cards = holder.cards.map((card) =>
        card.followUpId === parts.at(-4) ? { ...card, state: "KEPT" } : card,
      );
      await route.fulfill({
        json: holder.cards.find((card) => card.followUpId === parts.at(-4)),
      });
    },
  );
  await page.reload();

  const umbrella = flowCards(page).filter({ hasText: "우산 챙기기" });
  await umbrella
    .getByRole("button", { name: "다 했어요", exact: true })
    .click();
  await expect(umbrella.getByTestId("follow-up-confirm-result")).toHaveText(
    "다 한 일로 옮겼어요",
  );
  await expect(umbrella.getByRole("button")).toHaveCount(0);
  expect(done).toEqual([followUpId(1)]);

  const clinic = flowCards(page).filter({ hasText: "병원 예약" });
  await clinic.getByRole("button", { name: "아직이에요" }).click();
  await expect(clinic.getByTestId("follow-up-confirm-result")).toHaveText(
    "할 일 목록에 그대로 있어요",
  );
  await expect(clinic.getByRole("button")).toHaveCount(0);
  expect(kept).toEqual([`${followUpId(2)}:${answer}`]);
  expect(done).toEqual([followUpId(1)]);
});

test("다른 곳에서 먼저 바뀌어 「다 했어요」 나 「아직이에요」 가 409 이면 오류 대신 다시 읽은 상태를 보이고, 다른 실패는 카드 안에 알린다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const holder: { cards: Card[] } = { cards: [] };
  await routeCards(page, roomId, holder);
  const answer = await answerOnce(page, roomId);
  const ask = (n: number, title: string): Card => ({
    followUpId: followUpId(n),
    answerExecutionId: answer,
    state: "ASK",
    title,
    dueAt: null,
  });
  holder.cards = [
    ask(1, "우산 챙기기"),
    ask(2, "병원 예약"),
    ask(3, "세금 내기"),
  ];
  await page.reload();
  await expect(flowCards(page)).toHaveCount(3);
  // 카드를 그린 뒤 「할 일」 화면에서 바꾼 것처럼, 누르기 직전에 그 카드의 목록 값만 바꾼다.
  const settle = (n: number, state: State) => {
    holder.cards = holder.cards.map((card) =>
      card.followUpId === followUpId(n) ? { ...card, state } : card,
    );
  };
  const conflict = {
    status: 409,
    json: { code: "FOLLOW_UP_STATE_CONFLICT", message: "" },
  };
  await page.route("**/api/follow-ups/*/done", (route: Route) =>
    new URL(route.request().url()).pathname.includes(followUpId(3))
      ? route.fulfill({
          status: 500,
          json: { code: "INTERNAL_ERROR", message: "" },
        })
      : route.fulfill(conflict),
  );
  await page.route("**/api/follow-ups/*/confirms/*/keep", (route: Route) =>
    route.fulfill(conflict),
  );

  const umbrella = flowCards(page).filter({ hasText: "우산 챙기기" });
  settle(1, "DONE");
  await umbrella
    .getByRole("button", { name: "다 했어요", exact: true })
    .click();
  await expect(umbrella.getByTestId("follow-up-confirm-result")).toHaveText(
    "다 한 일로 옮겼어요",
  );
  const clinic = flowCards(page).filter({ hasText: "병원 예약" });
  settle(2, "DROPPED");
  await clinic.getByRole("button", { name: "아직이에요" }).click();
  await expect(clinic.getByTestId("follow-up-confirm-result")).toHaveText(
    "그만둔 할 일이에요",
  );
  await expect(umbrella).not.toContainText("못했어요");
  await expect(clinic).not.toContainText("못했어요");

  // 다시 읽어도 바뀌지 않는 실패는 카드 안에 알리고 단추를 남긴다.
  const tax = flowCards(page).filter({ hasText: "세금 내기" });
  await tax.getByRole("button", { name: "다 했어요", exact: true }).click();
  await expect(tax).toContainText("할 일을 바꾸지 못했어요. 다시 눌러 주세요.");
  await expect(
    tax.getByRole("button", { name: "다 했어요", exact: true }),
  ).toBeEnabled();
});

test("숨은 답의 물음 카드는 보이는 답 뒤 대화 맨 아래에 그리고, 숨은 답의 끝난 카드는 그리지 않는다", async ({
  page,
}, testInfo) => {
  const roomId = await openRoom(page, testInfo);
  const holder: { cards: Card[] } = { cards: [] };
  await routeCards(page, roomId, holder);
  await answerOnce(page, roomId);
  holder.cards = [
    {
      followUpId: followUpId(1),
      answerExecutionId: HIDDEN_ANSWER,
      state: "ASK",
      title: "택배 찾기",
      dueAt: null,
    },
    {
      followUpId: followUpId(2),
      answerExecutionId: HIDDEN_ANSWER,
      state: "DONE",
      title: "세금 내기",
      dueAt: null,
    },
  ];
  await page.reload();

  const cards = flowCards(page);
  await expect(cards).toHaveCount(1);
  await expect(cards).toContainText("택배 찾기");
  await expect(
    cards.getByRole("button", { name: "다 했어요", exact: true }),
  ).toBeVisible();
  // 맨 아래 목록은 마지막 답보다 뒤에 있다.
  const answer = page.getByTestId("assistant-message").last();
  const after = await answer.evaluate(
    (node, card) =>
      Boolean(
        node.compareDocumentPosition(card!) & Node.DOCUMENT_POSITION_FOLLOWING,
      ),
    await cards.elementHandle(),
  );
  expect(after, "숨은 답의 물음 카드가 마지막 답보다 앞에 있다").toBe(true);
});
