import { join } from "node:path";
import { expect, test, type Page } from "@playwright/test";
import type { Turn } from "../../src/components/chat/message-types.ts";
import { bundleComponent } from "./component-bundle.ts";
import type { ListScene } from "./message-list-room.tsx";

/*
 * 부탁 상자가 나뉘고 합쳐질 때 화면의 줄과 카드를 서버 없이 본다. 어느 줄이 어느 상자인지의 표는 `request-boxes.test.ts` 가 갖는다.
 * 근거는 docs/features/chat/chat/flow.md 의 「부탁 상자」 다.
 */
const turn = (id: Turn["id"], role: Turn["role"], more: Partial<Turn> = {}) =>
  ({ id, role, content: `글 ${id}`, senderName: null, ...more }) as Turn;
const SENT = "2026-12-27T09:20:00Z";
const FIRST: ListScene = {
  answers: [],
  tasksVersion: "",
  cardsVersion: "",
  waitingVersion: "",
  taskHeight: 0,
  looseCard: true,
  turns: [turn(1, "USER", { createdAt: SENT }), turn(2, "ASSISTANT")],
};

/** 상자마다 든 메시지 번호다. 메시지가 아닌 토막은 `+` 다 */
const boxes = (page: Page) =>
  page.locator("[data-request-box]").evaluateAll((parts) => {
    const found: Record<string, string[]> = {};
    for (const part of parts)
      (found[part.getAttribute("data-request-box")!] ??= []).push(
        part.querySelector<HTMLElement>("[data-message-id]")?.dataset
          .messageId ?? "+",
      );
    return Object.values(found);
  });
const set = (page: Page, change: Partial<ListScene>) =>
  page.evaluate((change) => window.listRoom.set(change), change);

test.beforeEach(async ({ page }) => {
  await page.clock.setFixedTime("2026-12-27T14:00:00Z");
  await page.setContent(`<div id="room"></div>`);
  const here = (name: string) => join(import.meta.dirname, name);
  const markdown = here("message-list-markdown.tsx");
  await page.addScriptTag({
    content: bundleComponent(here("message-list-room.tsx"), {
      "next/navigation": here("card-place-navigation.ts"),
      "@/components/chat/markdown": markdown,
      "@fos/shared/components/chat/markdown.tsx": markdown,
    }),
  });
  await page.evaluate((scene) => window.listRoom.open(scene), FIRST);
});

test("상자가 새로 생기고 나뉘고 앞 기록과 합쳐져도 카드에 넣던 글과 초점이 남는다", async ({
  page,
}) => {
  const field = page.getByRole("textbox", { name: "카드의 칸" });
  const kept = async () => {
    await expect(field).toHaveValue("넣던 글");
    await expect(field).toBeFocused();
  };
  expect(await boxes(page)).toEqual([["1", "2", "+"]]);
  await field.fill("넣던 글");

  await test.step("새로 부탁해 맨 아래 카드가 새 상자로 간다", async () => {
    await set(page, {
      sending: true,
      turns: [...FIRST.turns!, turn("pending-1", "USER", { createdAt: SENT })],
    });
    expect(await boxes(page)).toEqual([
      ["1", "2"],
      ["pending-1", "+"],
    ]);
    await kept();
  });
  await test.step("질문이 저장된 줄로 바뀐다", async () => {
    await set(page, {
      sending: false,
      turns: [...FIRST.turns!, turn(3, "USER"), turn(4, "ASSISTANT")],
    });
    expect(await boxes(page)).toEqual([
      ["1", "2"],
      ["3", "4", "+"],
    ]);
    await kept();
  });
  await test.step("앞 기록을 받아 첫 상자가 그 앞 상자와 합쳐진다", async () => {
    await set(page, {
      turns: [
        turn(-1, "USER"),
        turn(0, "ASSISTANT"),
        turn(1, "USER", {
          reply: {
            messageId: 0,
            role: "ASSISTANT",
            excerpt: "글 0",
            available: true,
            images: [],
          },
        }),
        turn(2, "ASSISTANT"),
      ],
    });
    expect(await boxes(page)).toEqual([["-1", "0", "1", "2", "+"]]);
    await kept();
  });
});

const MILK_ASK = [
  "어떤 우유로 할까요?",
  "<ask>",
  '<question header="우유">어떤 우유로 할까요?</question>',
  "<option>서울우유</option>",
  "<option>매일우유</option>",
  "</ask>",
].join("\n");
const MILK_ANSWER = "우유: 서울우유";

test("질문 카드의 답은 보내는 중에도 저장된 뒤에도 그 부탁의 상자 하나에 남는다 @both", async ({
  page,
}) => {
  const asked = [
    turn(1, "USER", { content: "우유 사 줘", createdAt: SENT }),
    turn(2, "ASSISTANT", { content: MILK_ASK, createdAt: SENT }),
  ];
  const marked = {
    content: MILK_ANSWER,
    createdAt: SENT,
    parts: [
      {
        pendingId: 0,
        length: MILK_ANSWER.length,
        sentAt: SENT,
        askMessageId: 2,
      },
    ],
  };
  await set(page, { turns: asked, looseCard: false, sending: false });
  expect(await boxes(page)).toEqual([["1", "2"]]);
  await expect(page.getByTestId("ask-card")).toHaveAttribute(
    "data-state",
    "readonly",
  );
  await expect(page.getByTestId("request-box-head")).toHaveCount(1);

  await test.step("답을 보내는 중", async () => {
    await set(page, {
      sending: true,
      turns: [...asked, turn("pending-1", "USER", marked)],
    });
    expect(await boxes(page)).toEqual([["1", "2", "pending-1", "+"]]);
    await expect(page.getByTestId("ask-card")).toHaveAttribute(
      "data-state",
      "answered",
    );
    await expect(page.getByTestId("request-box-head")).toHaveCount(1);
    await expect(page.getByText(MILK_ANSWER)).toBeVisible();
  });

  await test.step("저장된 뒤", async () => {
    await set(page, {
      sending: false,
      turns: [...asked, turn(3, "USER", marked)],
    });
    expect(await boxes(page)).toEqual([["1", "2", "3"]]);
    await expect(page.getByTestId("ask-card")).toHaveAttribute(
      "data-state",
      "answered",
    );
    await expect(page.getByTestId("request-box-head")).toHaveCount(1);
    await expect(page.getByText(MILK_ANSWER)).toBeVisible();
    await expect(page.getByTestId("ask-answered-name")).toHaveText("우유");
  });
});

test("질문 카드에서 고른 답은 전송 응답을 기다리는 동안에도 그 부탁의 상자에 남는다", async ({
  page,
}) => {
  // 낙관적 줄에 카드 번호를 넣는 `use-conversation-send.ts` 를 되돌리면 이 줄이 새 상자가 되어 실패한다.
  await page.setContent(`<div id="room"></div>`);
  await page.clock.setFixedTime("2026-12-27T14:00:00Z");
  const here = (name: string) => join(import.meta.dirname, name);
  const markdown = here("message-list-markdown.tsx");
  await page.addScriptTag({
    content: bundleComponent(here("request-box-send-room.tsx"), {
      "next/navigation": here("card-place-navigation.ts"),
      "@/components/chat/markdown": markdown,
      "@fos/shared/components/chat/markdown.tsx": markdown,
    }),
  });
  await page.evaluate(() => {
    window.fetch = ((input: RequestInfo | URL) => {
      const url =
        typeof input === "string"
          ? input
          : input instanceof URL
            ? input.href
            : input.url;
      if (url.includes("/api/chat/stream"))
        return new Promise<Response>(() => {});
      return Promise.reject(new Error(url));
    }) as typeof fetch;
  });
  const asked = [
    turn(1, "USER", { content: "우유 사 줘", createdAt: SENT }),
    turn(2, "ASSISTANT", { content: MILK_ASK, createdAt: SENT }),
  ];
  await page.evaluate((scene) => window.sendRoom.open(scene), asked);
  const card = page.getByTestId("ask-card");
  await expect(card).toHaveAttribute("data-state", "open");
  expect(await boxes(page)).toEqual([["1", "2"]]);

  await card.getByTestId("ask-option").filter({ hasText: "서울우유" }).click();
  const pendingId = `pending-${new Date("2026-12-27T14:00:00Z").getTime()}`;
  await expect.poll(() => boxes(page)).toEqual([["1", "2", pendingId, "+"]]);
  await expect(page.getByTestId("request-box-head")).toHaveCount(1);
  await expect(page.getByText(MILK_ANSWER)).toBeVisible();
});

test("상자 머리에 보낸 시각이 보이고, 오늘이 아니면 날짜도 보인다", async ({
  page,
}) => {
  await set(page, {
    turns: [
      turn(1, "USER", { createdAt: "2026-12-26T09:20:00Z" }),
      turn(2, "ASSISTANT"),
      turn(3, "USER", { createdAt: SENT }),
      turn(4, "ASSISTANT"),
    ],
  });
  await expect(page.getByTestId("request-box-head")).toHaveText([
    "12월 26일 18:20",
    "오늘 18:20",
  ]);
});
