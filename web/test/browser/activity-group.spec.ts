import { expect, hermesBaseUrl, test } from "./fixtures.ts";
import { openStart, waitForStartComposer } from "./helpers.ts";
import { SCRIPT_PAUSE_EVENT } from "../../../test/e2e/fake-hermes.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";

// 바로 이은 같은 일을 한 줄로 세고, 답의 첫 글에서 한 번만 접는지 본다.

async function script(input: string, events: Record<string, unknown>[]) {
  const response = await fetch((await hermesBaseUrl()) + "/__test/script", {
    method: "POST",
    body: JSON.stringify({ input, output: `${input} 답`, events }),
  });
  expect(response.ok).toBeTruthy();
}

async function send(page: Page, text: string) {
  if (test.info().project.name === "mobile")
    await page.setViewportSize({ width: 360, height: 780 });
  await openStart(page);
  await waitForStartComposer(page);
  await page.getByRole("textbox", { name: "메시지" }).fill(text);
  await page.getByRole("button", { name: "보내기", exact: true }).click();
}

test("같은 페이지 읽기가 이어지면 횟수가 오르고 답의 첫 글에서 한 번만 접힌다 @both", async ({
  page,
  hermes,
}) => {
  const input = "작업 과정 묶음 검사";
  await script(input, [
    {
      event: "tool.started",
      tool: "web_extract",
      preview: "https://example.com/a",
    },
    { event: SCRIPT_PAUSE_EVENT },
    {
      event: "tool.completed",
      tool: "web_extract",
      duration: 0.2,
      error: false,
    },
    {
      event: "tool.started",
      tool: "web_extract",
      preview: "https://example.com/b",
    },
    { event: SCRIPT_PAUSE_EVENT },
    { event: "message.delta", delta: "답이 시작됐어요" },
    { event: SCRIPT_PAUSE_EVENT },
    { event: "message.delta", delta: " 이어서" },
    { event: SCRIPT_PAUSE_EVENT },
    {
      event: "tool.completed",
      tool: "web_extract",
      duration: 0.2,
      error: false,
    },
  ]);
  let paused = 4;
  try {
    await send(page, input);
    const live = page.locator(
      '[data-testid="activity-block"][data-mode="live"]',
    );
    const toggle = live.getByTestId("activity-toggle");
    await expect(live.getByTestId("activity-current")).toContainText(
      "웹 페이지를 읽고 있어요",
    );
    await expect(live.getByTestId("activity-current")).not.toContainText(
      "(2/2)",
    );
    await expect(live.getByTestId("activity-group")).toHaveCount(0);
    await expect(live.getByTestId("activity-item")).toHaveCount(1);
    await expect(toggle).toHaveAttribute("aria-expanded", "false");

    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");

    await hermes.releaseLongActivity();
    paused -= 1;
    await expect(live.getByTestId("activity-current")).toContainText(
      "웹 페이지를 읽고 있어요 (2/2)",
    );
    const group = live.getByTestId("activity-group-toggle");
    await expect(group).toContainText("웹 페이지 2곳을 읽고 있어요");
    await expect(group).toHaveAttribute("aria-expanded", "false");
    await group.click();
    const items = live.getByTestId("activity-item");
    await expect(items).toHaveCount(2);
    await expect(items.nth(0)).toContainText("웹 페이지를 읽었어요");
    await expect(items.nth(1)).toContainText("웹 페이지를 읽고 있어요");
    await expect(items.nth(1)).toHaveAttribute("data-state", "running");
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await expect(live).toHaveAttribute("data-mode", "live");

    await hermes.releaseLongActivity();
    paused -= 1;
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await expect(live).toHaveAttribute("data-mode", "live");
    await expect(page.getByTestId("assistant-body")).toContainText(
      "답이 시작됐어요",
    );

    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await hermes.releaseLongActivity();
    paused -= 1;
    await expect(page.getByTestId("assistant-body")).toContainText("이어서");
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await expect(live).toHaveAttribute("data-mode", "live");

    await hermes.releaseLongActivity();
    paused -= 1;
  } finally {
    for (; paused > 0; paused -= 1) await hermes.releaseLongActivity();
  }
});

test("중간 안내가 첫 글을 지운 뒤 다시 펼치면 다음 글에서 작업 과정이 접히지 않는다 @both", async ({
  page,
  hermes,
}) => {
  const input = "작업 과정 재접힘 검사";
  const notice = "안내를 먼저 볼게요";
  const answer = "이어서 온 답이에요";
  await script(input, [
    {
      event: "tool.started",
      tool: "web_extract",
      preview: "https://example.com/a",
    },
    { event: SCRIPT_PAUSE_EVENT },
    { event: "message.delta", delta: notice },
    { event: "message.interim", text: notice, already_streamed: true },
    { event: SCRIPT_PAUSE_EVENT },
    { event: "message.delta", delta: answer },
    { event: SCRIPT_PAUSE_EVENT },
    {
      event: "tool.completed",
      tool: "web_extract",
      duration: 0.2,
      error: false,
    },
  ]);
  let paused = 3;
  try {
    await send(page, input);
    const live = page.locator(
      '[data-testid="activity-block"][data-mode="live"]',
    );
    const toggle = live.getByTestId("activity-toggle");
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");

    await hermes.releaseLongActivity();
    paused -= 1;
    await expect(toggle).toHaveAttribute("aria-expanded", "false");
    await expect(
      page.getByTestId("assistant-body").filter({ hasText: notice }),
    ).toHaveCount(0);
    await toggle.click();
    await expect(toggle).toHaveAttribute("aria-expanded", "true");

    await hermes.releaseLongActivity();
    paused -= 1;
    await expect(page.getByTestId("assistant-body")).toContainText(answer);
    await expect(page.getByTestId("assistant-body")).not.toContainText(notice);
    await expect(toggle).toHaveAttribute("aria-expanded", "true");
    await expect(live).toHaveAttribute("data-mode", "live");

    await hermes.releaseLongActivity();
    paused -= 1;
  } finally {
    for (; paused > 0; paused -= 1) await hermes.releaseLongActivity();
  }
});
