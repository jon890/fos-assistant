import { contrast, parseRgb, readDrawnPair } from "./color.ts";
import { expect, test } from "./fixtures.ts";
import { clickAndWaitForResponse } from "./helpers.ts";
import type { Page } from "../../node_modules/@playwright/test/index.js";
import type { SiteChange } from "../../src/lib/site-change.ts";

async function openCard(page: Page, state: SiteChange["state"] = "OPEN") {
  const created = await page.request.post("/api/chat", {
    data: { text: "네이버 로그인", agentCode: "browser" },
  });
  const { conversationId, executionId } = await created.json();
  const value: SiteChange = {
    cardId: "0190f5b4-0000-7000-8000-0000000000aa",
    originExecutionId: executionId,
    site: "네이버",
    tasks: ["쿠팡 주문 내역 찾기", "배송일 확인"],
    state,
    expiresAt: new Date(Date.now() + 86400000).toISOString(),
  };
  const url = `**/api/chat/conversations/${conversationId}/login/site-changes`;
  const cards = [value];
  await page.route(url, (route) => route.fulfill({ json: cards }));
  await page.goto(`/chat/${conversationId}`);
  const card = page.getByTestId("site-change-card");
  await expect(card).toContainText("쿠팡 주문 내역 찾기, 배송일 확인");
  return {
    card,
    cards,
    value,
    post: `${url}/${value.cardId}`,
    change: card.getByRole("button", { name: "네이버로 진행" }),
    keep: card.getByRole("button", { name: "그대로 두기" }),
  };
}

test("사이트 변경을 접수하면 다시 열어도 선택과 체크가 남고 키보드로 재선택할 수 없다", async ({
  page,
}) => {
  const { card, value, post, change, keep } = await openCard(page);
  const requests: unknown[] = [];
  await page.route(post, (route) => {
    requests.push(route.request().postDataJSON());
    value.state = "ANSWERED";
    value.choice = "SWITCH";
    return route.fulfill({ json: value });
  });
  await clickAndWaitForResponse(page, change, "POST", /site-changes\/[^/]+$/);
  await expect(card.getByTestId("ask-answered")).toHaveText(
    /선택했어요.*네이버로 진행/,
  );
  await page.reload();
  await expect(change).toBeDisabled();
  await expect(change).toHaveAttribute("aria-pressed", "true");
  await expect(change.locator("svg")).toBeVisible();
  await expect(keep).toBeDisabled();
  await expect(keep).toHaveCSS("opacity", "0.75");
  for (const dark of [false, true]) {
    // 카드는 글자색과 바탕을 위쪽 요소에서 물려받는다. 테마를 바꾸기 전에 문서 전체의 전환을 꺼 바뀌는 중의 색을 읽지 않는다.
    await card.evaluate((_node, dark) => {
      for (const element of document.querySelectorAll<HTMLElement>("*"))
        element.style.transition = "none";
      document.documentElement.classList.toggle("dark", dark);
    }, dark);
    const base = await readDrawnPair(card);
    expect(contrast(base.color, base.background)).toBeGreaterThanOrEqual(4.5);
    for (const option of [keep, change]) {
      const { color, background } = await readDrawnPair(option);
      const opacity = await option.evaluate((node) =>
        Number(getComputedStyle(node).opacity),
      );
      const surface = parseRgb(base.background);
      const composite = (value: string) =>
        "rgb(" +
        parseRgb(value)
          .map((channel, i) =>
            Math.round(channel * opacity + surface[i] * (1 - opacity)),
          )
          .join(",") +
        ")";
      expect(
        contrast(composite(color), composite(background)),
        dark ? "어두운 테마" : "밝은 테마",
      ).toBeGreaterThanOrEqual(4.5);
    }
  }
  await keep.evaluate((button) => button.focus());
  await expect(keep).not.toBeFocused();
  await page.keyboard.press("Enter");
  expect(requests).toEqual([{ choice: "SWITCH" }]);
});

test("접수가 실패하면 다시 고를 수 있고 그대로 두기 응답만 유실되면 서버에서 선택 결과를 복구한다", async ({
  page,
}) => {
  const { card, value, post, change, keep } = await openCard(page);
  let calls = 0;
  await page.route(post, (route) => {
    if (++calls === 1) return route.fulfill({ status: 503, json: {} });
    expect(route.request().postDataJSON()).toEqual({ choice: "KEEP" });
    value.state = "ANSWERED";
    value.choice = "KEEP";
    return route.abort();
  });
  await change.click();
  await expect(card.getByRole("alert")).toContainText("다시 골라 주세요");
  await keep.click();
  await expect(card.getByTestId("ask-answered")).toContainText("그대로 두기");
  await expect(change).toBeDisabled();
  expect(calls).toBe(2);
});

test("기한이 지난 선택은 새 로그인을 시작하지 않았다고 알리고 두 단추를 잠근다", async ({
  page,
}) => {
  const { card, change, keep } = await openCard(page, "EXPIRED");
  await expect(card).toContainText("네이버 로그인을 시작하지 않았어요");
  await expect(change).toBeDisabled();
  await expect(keep).toBeDisabled();
  await expect(card).not.toHaveAttribute("data-flow-todo", "true");
});

test("그만둘 일이 바뀌면 이전 카드를 잠그고 새 선택 카드로 이동할 수 있다", async ({
  page,
}) => {
  const { value, cards, post, change } = await openCard(page);
  await page.route(post, (route) => {
    const next = {
      ...value,
      cardId: "0190f5b4-0000-7000-8000-0000000000bb",
      tasks: ["새 배송 조회"],
    };
    cards.push(next);
    value.state = "SUPERSEDED";
    value.message = "상황이 바뀌어 다시 확인이 필요해요";
    value.replacementId = next.cardId;
    return route.fulfill({ json: value });
  });
  await clickAndWaitForResponse(page, change, "POST", /site-changes\/[^/]+$/);
  const previous = page
    .getByTestId("site-change-card")
    .filter({ hasText: "배송일 확인" });
  await expect(previous.getByRole("button").first()).toBeDisabled();
  const next = page
    .getByTestId("site-change-card")
    .filter({ hasText: "새 배송 조회" });
  await previous.getByRole("link", { name: "새 선택 카드로 이동" }).click();
  await expect(next).toBeFocused();
  await expect(
    next.getByRole("button", { name: "네이버로 진행" }),
  ).toBeEnabled();
});
