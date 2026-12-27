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
