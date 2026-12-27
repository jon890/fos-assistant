import { join } from "node:path";
import { expect, test, type Page } from "@playwright/test";
import { bundleComponent } from "./component-bundle.ts";
import type { ListScene } from "./message-list-room.tsx";

/*
 * 메시지가 그대로이고 카드만 바뀔 때의 「새 메시지」 단추를 서버 없이 본다. 근거는 docs/features/chat/chat-paging/design.md 의 「스크롤」 이다.
 */
const CSS = `
  * { box-sizing: border-box; margin: 0 }
  [data-testid="message-scroll"] { height: 500px; overflow: hidden auto; position: relative; padding-bottom: 160px }
  [data-message-id] { min-height: 200px }
  svg { width: 16px; height: 16px }`;
const FIRST: ListScene = {
  answers: [1, 2, 3, 4, 5, 6],
  tasksVersion: "work:1:RUNNING",
  cardsVersion: "",
  waitingVersion: "approval:a:0,approval:a:1",
  taskHeight: 80,
};

const gapOf = (page: Page) =>
  page
    .getByTestId("message-scroll")
    .evaluate((list) => list.scrollHeight - list.scrollTop - list.clientHeight);

test.beforeEach(async ({ page }) => {
  await page.setContent(`<style>${CSS}</style><div id="room"></div>`);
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

test("위로 올려 읽는 중에 맡긴 일 목록만 바뀌면 새 메시지 단추가 뜨지 않고, 새 답과 새 확인 카드, 새 승인과 전달 실패에는 뜬다", async ({
  page,
}) => {
  const set = (change: Partial<ListScene>) =>
    page.evaluate((change) => window.listRoom.set(change), change);
  const newMessage = page.getByRole("button", { name: "새 메시지" });
  const scroll = page.getByTestId("message-scroll");
  const goUp = async () => {
    // 맨 아래로 간 스크롤 사건이 먼저 와야 한다. 같은 프레임에 올리면 사건이 하나로 합쳐져 위로 올린 것으로 보이지 않는다
    await scroll.evaluate(async (list) => {
      await new Promise((done) =>
        requestAnimationFrame(() => requestAnimationFrame(done)),
      );
      list.scrollTo({ top: 300 });
    });
    await expect(
      page.getByRole("button", { name: "최근 대화로" }),
    ).toBeVisible();
  };
  await goUp();

  await test.step("맡긴 일의 상태가 바뀐다", async () => {
    await set({ tasksVersion: "work:1:SUCCEEDED", taskHeight: 200 });
    await expect(page.getByTestId("task-card")).toHaveCSS("height", "200px");
    await expect(newMessage).toHaveCount(0);
    expect(await scroll.evaluate((list) => list.scrollTop)).toBe(300);
  });
  await test.step("맡긴 일 목록이 바뀌어 다른 카드의 자리도 함께 바뀐다", async () => {
    await set({
      tasksVersion: "work:1:SUCCEEDED,work:2:WAITING",
      cardsVersion: "handoff:1:attached",
      taskHeight: 240,
    });
    await expect(page.getByTestId("task-card")).toHaveCSS("height", "240px");
    await expect(newMessage).toHaveCount(0);
  });
  await test.step("다른 대화에서 기다리던 승인이 줄어든다", async () => {
    await set({ waitingVersion: "approval:a:0", taskHeight: 260 });
    await expect(page.getByTestId("task-card")).toHaveCSS("height", "260px");
    await expect(newMessage).toHaveCount(0);
  });
  for (const [name, waitingVersion] of [
    ["다른 대화의 새 승인", "approval:a:0,approval:b:0"],
    ["결과 전달 실패", "approval:a:0,approval:b:0,delivery:7:FAILED"],
  ] as const)
    await test.step(`${name}이 맡긴 일 목록과 함께 온다`, async () => {
      await set({ waitingVersion, tasksVersion: waitingVersion });
      await expect(newMessage).toBeVisible();
      await newMessage.click();
      await expect(newMessage).toHaveCount(0);
      await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(1);
      await goUp();
    });
  await test.step("확인할 카드가 새로 온다", async () => {
    await set({ cardsVersion: "approval:1" });
    await expect(newMessage).toBeVisible();
    await newMessage.click();
    await expect(newMessage).toHaveCount(0);
  });
  await test.step("새 답이 온다", async () => {
    await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(1);
    await goUp();
    await set({ answers: [...FIRST.answers, 7] });
    await expect(newMessage).toBeVisible();
  });
});

test("맨 아래를 보는 중에 맡긴 일 카드가 길어지면 맨 아래를 따라간다", async ({
  page,
}) => {
  expect(await gapOf(page)).toBeLessThanOrEqual(1);
  await page.evaluate(() =>
    window.listRoom.set({ tasksVersion: "work:1:WAITING", taskHeight: 400 }),
  );
  await expect(page.getByTestId("task-card")).toHaveCSS("height", "400px");
  await expect.poll(() => gapOf(page)).toBeLessThanOrEqual(1);
});
