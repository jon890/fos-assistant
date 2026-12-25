import { expect, test } from "./fixtures.ts";
import type {
  Locator,
  Page,
  Route,
} from "../../node_modules/@playwright/test/index.js";
import { messagePages, sliceMessages } from "./message-pages.ts";

/**
 * 긴 대화를 30개 단위로 나눠 받는 화면을 본다(docs/features/chat/chat-paging/spec.md 의 REQ1-REQ4, REQ6, REQ8).
 * 실제 대화 하나를 만들고 그 대화의 페이지 조회만 80줄짜리 기록으로 바꾼다. 줄 모양은 서버가 준 실제 줄을 본뜬다.
 */

const SIZE = 80;
type Row = Record<string, unknown> & {
  id: number;
  replacesMessageId: number | null;
};

async function createConversation(page: Page): Promise<string> {
  const created = await page.request.post("/api/chat", {
    data: { text: `나눠 받기 검사 ${Date.now()}`, agentCode: "browser" },
  });
  expect(created.ok()).toBeTruthy();
  return ((await created.json()) as { conversationId: string }).conversationId;
}

/** 실제 질문과 답 줄을 본떠 `SIZE` 줄의 기록을 만든다. 79번 질문은 2번 답을 집은 답장이다. */
async function longHistory(page: Page, conversationId: string): Promise<Row[]> {
  const response = await page.request.get(
    `/api/chat/conversations/${conversationId}/messages/page`,
  );
  expect(response.ok()).toBeTruthy();
  const { messages } = (await response.json()) as { messages: Row[] };
  const user = messages.find((message) => message.role === "USER")!;
  const assistant = messages.find((message) => message.role === "ASSISTANT")!;
  return Array.from({ length: SIZE }, (_, index) => {
    const id = index + 1;
    const template = id % 2 === 1 ? user : assistant;
    return {
      ...template,
      id,
      executionId: null,
      activity: null,
      replacesMessageId: null,
      content: `${id}번째 메시지\n\n긴 대화의 한 줄이에요. 화면을 채우려고 문단을 둘 둬요.`,
      reply:
        id === 79
          ? {
              messageId: 2,
              role: "ASSISTANT",
              excerpt: "2번째 메시지",
              available: true,
              images: [],
            }
          : null,
    };
  });
}

/** 페이지 조회를 기록에서 잘라 준다. `fail` 이 참을 주면 그 요청을 실패시킨다. 받은 주소를 차례로 남긴다. */
async function servePages(
  page: Page,
  conversationId: string,
  rows: Row[],
  fail: (url: URL) => boolean = () => false,
) {
  const requests: string[] = [];
  await page.route(messagePages(conversationId), async (route: Route) => {
    const url = new URL(route.request().url());
    requests.push(url.search);
    if (fail(url))
      return route.fulfill({
        status: 500,
        json: { code: "INTERNAL_ERROR", message: "실패" },
      });
    return route.fulfill({ json: sliceMessages(rows, url.toString()) });
  });
  return requests;
}

function line(page: Page, id: number): Locator {
  return page.locator(`[data-message-id="${id}"]`);
}

async function offsetOf(page: Page, id: number): Promise<number> {
  return line(page, id).evaluate((element) => {
    const scroll = document.querySelector('[data-testid="message-scroll"]')!;
    return (
      element.getBoundingClientRect().top - scroll.getBoundingClientRect().top
    );
  });
}

async function scrollToTop(page: Page) {
  await page.getByTestId("message-scroll").evaluate((element) => {
    element.scrollTop = 0;
    element.dispatchEvent(new Event("scroll"));
  });
}

/**
 * 맨 아래에 있다가 맨 위로 올린다. 화면은 직전 스크롤 위치보다 올라갔는지로 「최근 대화로」 를 켜므로, 맨 아래 자리를 먼저 알린 뒤
 * 올린다.
 */
async function scrollUpFromLatest(page: Page) {
  const scroll = page.getByTestId("message-scroll");
  await expect
    .poll(() =>
      scroll.evaluate(
        (element) =>
          element.scrollHeight - element.scrollTop - element.clientHeight,
      ),
    )
    .toBeLessThanOrEqual(2);
  await scroll.evaluate((element) =>
    element.dispatchEvent(new Event("scroll")),
  );
  await scrollToTop(page);
}

test("앞선 기록은 읽던 자리를 지키며 붙고 받지 못하면 다시 시도하며 사이 구간을 채운다 @both", async ({
  page,
}, testInfo) => {
  await test.step("긴 대화는 최근 30개로 열고 위로 올리면 앞선 기록이 읽던 자리를 지키며 붙고 처음까지 받으면 멈춘다", async () => {
    const conversationId = await createConversation(page);
    const rows = await longHistory(page, conversationId);
    const requests = await servePages(page, conversationId, rows);
    await page.goto(`/chat/${conversationId}`);

    await expect(line(page, 80)).toBeVisible();
    await expect(line(page, 51)).toHaveCount(1);
    await expect(line(page, 50)).toHaveCount(0);
    expect(requests[0]).toBe("");

    await scrollToTop(page);
    await expect(line(page, 50)).toHaveCount(1);
    // 앞선 기록은 시간순으로 위에 붙는다
    expect(await offsetOf(page, 50)).toBeLessThan(await offsetOf(page, 51));

    await scrollToTop(page);
    await expect(line(page, 1)).toHaveCount(1);
    await scrollToTop(page);
    await expect(page.locator("[data-page-edge]")).toHaveCount(0);
    expect(requests).toEqual(["", "?before=51", "?before=21"]);
    // 앞선 기록을 붙인 것은 새 답 도착이 아니다
    await expect(page.getByRole("button", { name: "새 메시지" })).toHaveCount(
      0,
    );
  });

  await test.step("앞선 기록을 붙이면 화면에 보던 메시지가 같은 자리에 남는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page);
    const rows = await longHistory(page, conversationId);
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    await page.route(messagePages(conversationId), async (route: Route) => {
      const url = new URL(route.request().url());
      if (url.searchParams.has("before")) await held;
      return route.fulfill({ json: sliceMessages(rows, url.toString()) });
    });
    await page.goto(`/chat/${conversationId}`);
    await expect(line(page, 80)).toBeVisible();

    await scrollToTop(page);
    await expect(page.locator('[data-page-edge="before:51"]')).toContainText(
      "불러오는 중",
    );
    const before = await offsetOf(page, 51);
    release();
    await expect(line(page, 50)).toHaveCount(1);
    await expect.poll(() => offsetOf(page, 51)).toBeCloseTo(before, -1);
  });

  await test.step("받지 않은 원문을 가리키는 답장 상자를 누르면 주변만 열고 사이 구간을 양쪽에서 채우면 구간이 사라진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page);
    const rows = await longHistory(page, conversationId);
    const requests = await servePages(page, conversationId, rows);
    await page.goto(`/chat/${conversationId}`);
    await expect(line(page, 80)).toBeVisible();

    await page.getByTestId("reply-box").click();
    await expect(line(page, 2)).toHaveAttribute("data-highlight", "true");
    expect(requests).toContain("?around=2");
    // 원문 주변과 최근 기록 사이는 아직 받지 않았다
    await expect(line(page, 40)).toHaveCount(0);

    await page.getByTestId("page-gap").scrollIntoViewIfNeeded();
    await expect(page.getByTestId("page-gap")).toHaveCount(0);
    for (let id = 1; id <= SIZE; id += 1)
      await expect(line(page, id)).toHaveCount(1);
  });

  await test.step("앞선 기록을 받지 못하면 읽던 화면을 두고 다시 시도로 한 번만 붙인다", async () => {
    if (testInfo.project.name !== "desktop") return;
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page);
    const rows = await longHistory(page, conversationId);
    let failures = 0;
    await servePages(
      page,
      conversationId,
      rows,
      (url) => url.searchParams.has("before") && failures++ === 0,
    );
    await page.goto(`/chat/${conversationId}`);
    await expect(line(page, 80)).toBeVisible();

    await scrollToTop(page);
    const retry = page.getByTestId("page-retry");
    await expect(retry).toBeVisible();
    await expect(line(page, 51)).toHaveCount(1);
    await expect(line(page, 50)).toHaveCount(0);

    await retry.click();
    await expect(line(page, 50)).toHaveCount(1);
    await expect(page.getByTestId("page-retry")).toHaveCount(0);
  });
});

/** 마지막 답에 대화 링크 둘, 다른 대화 링크, 바깥 링크, 각주를 넣은 기록이다. */
function withPlaceLinks(rows: Row[], conversationId: string): Row[] {
  const place = (id: number) => `/chat/${conversationId}?atMessage=${id}`;
  return rows.map((row) =>
    row.id === 80
      ? {
          ...row,
          content: `[11월 2일](${place(4)}) 과 [11월 9일](${place(38)} "그날 대화") 에 얘기했어요.[^1] [다른 대화](/chat/${OTHER_CONVERSATION}?atMessage=4) [가게 안내](https://example.com/shop)\n\n[^1]: 각주 글`,
        }
      : row,
  );
}

const OTHER_CONVERSATION = "11111111-2222-4333-8444-555555555555";
const answerLink = (page: Page, name: string) =>
  line(page, 80).getByRole("link", { name, exact: true });
const messageInput = (page: Page) =>
  page.getByRole("textbox", { name: "메시지" });

test("답 안의 대화 링크는 같은 창에서 각각의 메시지로 가며 쓰던 글을 지키고 다른 링크는 새 창으로 연다 @both", async ({
  page,
  context,
}) => {
  const conversationId = await createConversation(page);
  const requests = await servePages(
    page,
    conversationId,
    withPlaceLinks(await longHistory(page, conversationId), conversationId),
  );
  await page.goto(`/chat/${conversationId}`);
  for (const name of ["다른 대화", "가게 안내"])
    await expect(answerLink(page, name)).toHaveAttribute("target", "_blank");
  await expect(answerLink(page, "11월 2일")).not.toHaveAttribute("target");
  await expect(answerLink(page, "11월 9일")).toHaveAttribute(
    "title",
    "그날 대화",
  );
  await expect(line(page, 80).locator("[data-footnote-ref]")).toHaveAttribute(
    "aria-describedby",
    "footnote-label",
  );
  await expect(
    line(page, 80).locator("[data-footnote-backref]"),
  ).toHaveAttribute("aria-label", /.+/);
  await messageInput(page).fill("쓰던 글");
  // 화면을 새로 열면 사라지는 표시다. 대화 화면이 그대로 있는지 본다.
  await page.evaluate(() => {
    document.documentElement.dataset.samePage = "yes";
  });
  const entries = await page.evaluate(() => window.history.length);

  for (const [name, id] of [
    ["11월 2일", 4],
    ["11월 9일", 38],
    ["11월 9일", 38],
  ] as const) {
    await test.step(`${name} 링크를 누른다`, async () => {
      await answerLink(page, name).click();
      await expect(line(page, id)).toHaveAttribute("data-highlight", "true");
      await expect(line(page, id)).toBeInViewport();
      await expect(page).toHaveURL(`/chat/${conversationId}`);
      await expect(line(page, id)).not.toHaveAttribute(
        "data-highlight",
        "true",
      );
    });
  }

  expect(requests).toContain("?around=4");
  expect(requests).toContain("?around=38");
  expect(context.pages()).toHaveLength(1);
  await expect(messageInput(page)).toHaveValue("쓰던 글");
  await expect(page.locator("html")).toHaveAttribute("data-same-page", "yes");
  expect(await page.evaluate(() => window.history.length)).toBe(entries);
});

test("답 안의 대화 링크의 기록이 늦거나 실패해도 뒤에 누른 자리를 지키고 받지 못하면 알린다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  const rows = withPlaceLinks(
    await longHistory(page, conversationId),
    conversationId,
  );
  let release: () => void = () => {};
  const held = new Promise<void>((resolve) => (release = resolve));
  let late = false;
  const failing = new Set<string>();
  await page.route(messagePages(conversationId), async (route: Route) => {
    const url = new URL(route.request().url());
    const around = url.searchParams.get("around");
    if (around !== null && failing.has(around))
      return route.fulfill({
        status: 404,
        json: { code: "MESSAGE_NOT_FOUND", message: "없음" },
      });
    if (around === "4") {
      await held;
      late = true;
    }
    return route.fulfill({ json: sliceMessages(rows, url.toString()) });
  });
  await page.goto(`/chat/${conversationId}`);

  await test.step("받지 못하면 알리고, 다시 누르면 간다", async () => {
    failing.add("38");
    await answerLink(page, "11월 9일").click();
    const notice = page.getByText("원래 메시지를 불러오지 못했어요");
    await expect(notice).toBeVisible();
    await expect(notice).toHaveCount(0);
    failing.clear();
  });

  await test.step("카드로 가는 주소 진입이면 받지 못해도 알리지 않는다", async () => {
    const notice = page.getByText("원래 메시지를 불러오지 못했어요");
    const enter = async (query: string) => {
      failing.add("38");
      const failed = page.waitForResponse((response) =>
        response.url().includes("around=38"),
      );
      await page.goto(`/chat/${conversationId}?atMessage=38${query}`);
      await (await failed).finished();
      await expect(page).toHaveURL(`/chat/${conversationId}`);
    };
    await enter("");
    await expect(notice).toBeVisible();
    await enter("&card=task:1");
    // 안내는 응답을 다룬 다음 그림에 뜬다. 두 그림 뒤에도 없는지 본다.
    await page.evaluate(
      () =>
        new Promise((resolve) =>
          requestAnimationFrame(() => requestAnimationFrame(resolve)),
        ),
    );
    await expect(notice).toHaveCount(0, { timeout: 1 });
    failing.clear();
    await page.goto(`/chat/${conversationId}`);
  });

  await test.step("앞 링크의 기록이 늦게 와도 뒤에 누른 자리에 있다", async () => {
    await answerLink(page, "11월 2일").click();
    await answerLink(page, "11월 9일").click();
    await expect(line(page, 38)).toHaveAttribute("data-highlight", "true");
    release();
    await expect.poll(() => late).toBe(true);
    await expect(line(page, 38)).not.toHaveAttribute("data-highlight", "true");
    await expect(line(page, 38)).toBeInViewport();
    await expect(line(page, 4)).not.toHaveAttribute("data-highlight", "true");
  });
});

test("같은 대화 링크를 빠르게 두 번 누른 뒤 다시 눌러도 그 메시지로 간다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  await servePages(
    page,
    conversationId,
    withPlaceLinks(await longHistory(page, conversationId), conversationId),
  );
  await page.goto(`/chat/${conversationId}`);
  await answerLink(page, "11월 9일").evaluate((element) => {
    (element as HTMLElement).click();
    (element as HTMLElement).click();
  });
  await expect(line(page, 38)).toHaveAttribute("data-highlight", "true");
  await expect(page).toHaveURL(`/chat/${conversationId}`);
  await expect(line(page, 38)).not.toHaveAttribute("data-highlight", "true");
  await answerLink(page, "11월 9일").click();
  await expect(line(page, 38)).toHaveAttribute("data-highlight", "true");
});

/** 79번의 답장 상자다. 2번을 가리킨다. */
const quoteBox = (page: Page) =>
  line(page, 79).getByRole("button", { name: /2번째 메시지/ });

/** 주변 조회의 기록을 번호마다 따로 붙잡는다. `hold` 가 돌려준 함수를 부르면 그 번호의 기록이 온다. */
async function holdAround(page: Page, conversationId: string, rows: Row[]) {
  const held = new Map<string, Promise<void>>();
  const served: string[] = [];
  const hold = (around: string) => {
    let release: () => void = () => {};
    held.set(around, new Promise<void>((resolve) => (release = resolve)));
    return release;
  };
  await page.route(messagePages(conversationId), async (route: Route) => {
    const url = new URL(route.request().url());
    const around = url.searchParams.get("around");
    if (around !== null) await held.get(around);
    await route.fulfill({ json: sliceMessages(rows, url.toString()) });
    if (around !== null) served.push(around);
  });
  return { held, served, hold };
}

/**
 * 스크롤 사건이 화면에 닿지 않게 붙잡는다. 브라우저는 스크롤한 다음 그림 때 사건을 보내므로 그 전에 기록이 붙을 수 있는데, 그 순서를 늘
 * 같게 만든다. 돌려준 함수를 부르면 밀린 사건을 하나로 보낸다.
 */
async function holdScrollEvents(page: Page): Promise<() => Promise<void>> {
  await page.evaluate(() => {
    const stop = (event: Event) => event.stopPropagation();
    window.addEventListener("scroll", stop, true);
    window.addEventListener(
      "test-scroll-resume",
      () => window.removeEventListener("scroll", stop, true),
      { once: true },
    );
  });
  return () =>
    page.evaluate(() => {
      window.dispatchEvent(new Event("test-scroll-resume"));
      document
        .querySelector('[data-testid="message-scroll"]')!
        .dispatchEvent(new Event("scroll"));
    });
}

test("답장 상자와 대화 링크를 이어 누르면 앞의 기록이 늦게 와도 뒤에 누른 자리에 있다", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  const rows = withPlaceLinks(
    await longHistory(page, conversationId),
    conversationId,
  );
  const { held, served, hold } = await holdAround(page, conversationId, rows);
  const quote = quoteBox(page);

  await test.step("답장 상자를 누르고 링크를 누른다", async () => {
    const release = hold("2");
    await page.goto(`/chat/${conversationId}`);
    await quote.click();
    await answerLink(page, "11월 9일").click();
    await expect(line(page, 38)).toHaveAttribute("data-highlight", "true");
    release();
    await expect.poll(() => served).toContain("2");
    await expect(line(page, 2)).toHaveCount(1);
    await expect(line(page, 38)).not.toHaveAttribute("data-highlight", "true");
    await expect(line(page, 38)).toBeInViewport();
    await expect(line(page, 2)).not.toBeInViewport();
  });

  await test.step("링크를 누르고 답장 상자를 누른다", async () => {
    served.length = 0;
    held.clear();
    const release = hold("38");
    await page.goto(`/chat/${conversationId}`);
    await answerLink(page, "11월 9일").click();
    await quote.click();
    await expect(line(page, 2)).toHaveAttribute("data-highlight", "true");
    release();
    await expect.poll(() => served).toContain("38");
    await expect(line(page, 38)).toHaveCount(1);
    await expect(line(page, 2)).not.toHaveAttribute("data-highlight", "true");
    await expect(line(page, 2)).toBeInViewport();
    await expect(line(page, 38)).not.toBeInViewport();
  });
});

test("누른 자리로 간 뒤 스크롤 사건보다 앞의 기록이 먼저 붙어도 누른 자리에 있다 @both", async ({
  page,
}) => {
  const conversationId = await createConversation(page);
  const rows = withPlaceLinks(
    await longHistory(page, conversationId),
    conversationId,
  );
  const { held, hold } = await holdAround(page, conversationId, rows);
  const quote = quoteBox(page);
  const link = answerLink(page, "11월 9일");

  for (const { name, first, second, late, target } of [
    {
      name: "링크로 간 자리 위에 답장 원문의 기록이 붙는다",
      first: quote,
      second: link,
      late: 2,
      target: 38,
    },
    {
      name: "답장 원문으로 간 자리 아래에 링크의 기록이 붙는다",
      first: link,
      second: quote,
      late: 38,
      target: 2,
    },
  ]) {
    await test.step(name, async () => {
      held.clear();
      const release = hold(String(late));
      await page.goto(`/chat/${conversationId}`);
      await first.click();
      const resume = await holdScrollEvents(page);
      await second.click();
      await expect(line(page, target)).toHaveAttribute(
        "data-highlight",
        "true",
      );
      const before = await offsetOf(page, target);
      await expect(line(page, late)).toHaveCount(0);

      release();
      await expect(line(page, late)).toHaveCount(1);
      expect(await offsetOf(page, target)).toBeCloseTo(before, -1);

      // 밀린 스크롤 사건을 받은 뒤에도 그대로다
      await resume();
      await expect(line(page, target)).toBeInViewport();
      expect(await offsetOf(page, target)).toBeCloseTo(before, -1);
    });
  }
});

test("알림 줄만 있거나 답이 끝나 끝부분을 다시 읽어도 읽던 자리와 기록이 그대로다 @both", async ({
  page,
}) => {
  await test.step("질문 없이 알림 줄만 쌓인 끝부분에서 앞선 기록을 붙여도 읽던 알림 줄이 제자리에 있고 새 메시지 단추가 켜지지 않는다", async () => {
    const conversationId = await createConversation(page);
    const rows = (await longHistory(page, conversationId)).map((row) =>
      row.id > 40
        ? { ...row, role: "SYSTEM", content: `${row.id}번째 알림`, reply: null }
        : row,
    );
    let release: () => void = () => {};
    const held = new Promise<void>((resolve) => (release = resolve));
    const requests: string[] = [];
    await page.route(messagePages(conversationId), async (route: Route) => {
      const url = new URL(route.request().url());
      requests.push(url.search);
      if (url.searchParams.has("before")) await held;
      return route.fulfill({ json: sliceMessages(rows, url.toString()) });
    });
    await page.goto(`/chat/${conversationId}`);
    await expect(line(page, 80)).toContainText("80번째 알림");

    await scrollToTop(page);
    await expect(page.locator('[data-page-edge="before:51"]')).toContainText(
      "불러오는 중",
    );
    const before = await offsetOf(page, 51);
    release();
    await expect(line(page, 50)).toContainText("50번째 알림");
    expect(requests).toContain("?before=51");
    // 알림 줄도 위치를 지키는 기준이 된다
    await expect.poll(() => offsetOf(page, 51)).toBeCloseTo(before, -1);
    await expect(page.getByRole("button", { name: "새 메시지" })).toHaveCount(
      0,
    );
  });

  await test.step("앞선 기록을 붙인 뒤 답이 끝나 끝부분을 다시 읽어도 읽어 둔 기록이 남고 겹치지 않는다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page);
    const rows = await longHistory(page, conversationId);
    let sent = false;
    page.on("request", (request) => {
      if (
        request.method() === "POST" &&
        new URL(request.url()).pathname === "/api/chat/stream"
      )
        sent = true;
    });
    const question = { ...rows[78], id: 81, reply: null, content: "새 질문" };
    const answer = { ...rows[79], id: 82, content: "끝부분을 다시 읽은 답" };
    await page.route(messagePages(conversationId), async (route: Route) => {
      const url = new URL(route.request().url());
      const all = sent ? [...rows, question, answer] : rows;
      return route.fulfill({ json: sliceMessages(all, url.toString()) });
    });
    await page.goto(`/chat/${conversationId}`);
    await expect(line(page, 80)).toBeVisible();
    await scrollToTop(page);
    await expect(line(page, 50)).toHaveCount(1);

    await page.getByRole("textbox", { name: "메시지" }).fill("새 질문");
    await page.getByRole("button", { name: "보내기" }).click();
    await expect(line(page, 82)).toContainText("끝부분을 다시 읽은 답");
    await expect(line(page, 50)).toHaveCount(1);
    await expect(line(page, 81)).toHaveCount(1);
    const ids = await page
      .locator("[data-message-id]")
      .evaluateAll((elements) =>
        elements.map((element) => element.getAttribute("data-message-id")),
      );
    expect(new Set(ids).size).toBe(ids.length);
  });
});

test("최근 대화로 단추는 올려 읽을 때 보이고 겹친 자리에서도 눌리며 스킬 목록 아래에 있다 @both", async ({
  page,
}) => {
  await test.step("위로 한 화면 넘게 올려 읽으면 새 메시지가 없어도 최근 대화로 단추가 보이고 누르면 맨 아래로 간다", async () => {
    const conversationId = await createConversation(page);
    await servePages(
      page,
      conversationId,
      await longHistory(page, conversationId),
    );
    await page.goto(`/chat/${conversationId}`);
    await expect(line(page, 80)).toBeVisible();
    const scroll = page.getByTestId("message-scroll");
    const latest = page.getByRole("button", { name: "최근 대화로" });
    const gap = () =>
      scroll.evaluate(
        (element) =>
          element.scrollHeight - element.scrollTop - element.clientHeight,
      );
    const scrollBy = (delta: number) =>
      scroll.evaluate((element, by) => {
        element.scrollTop += by;
        element.dispatchEvent(new Event("scroll"));
      }, delta);
    // 맨 아래에서는 보이지 않는다
    await expect.poll(gap).toBeLessThanOrEqual(2);
    await expect(latest).toHaveCount(0);

    // 화면 높이의 절반만 올리면 아직 보이지 않는다
    const height = await scroll.evaluate((element) => element.clientHeight);
    await scrollBy(-height / 2);
    await expect(latest).toHaveCount(0);

    // 한 화면 넘게 올리면 보인다. 앞선 기록을 붙여도 그대로이고, 새 답이 온 것이 아니니 「새 메시지」 는 켜지지 않는다
    await scrollToTop(page);
    await expect(line(page, 50)).toHaveCount(1);
    await expect(latest).toBeVisible();
    await expect(page.getByRole("button", { name: "새 메시지" })).toHaveCount(
      0,
    );

    // 단추는 직전 스크롤 위치보다 올라갔는지로 켠다. 브라우저는 스크롤 사건을 다음 그림 때 보내고, 테스트는 움직임을 꺼서 누르면 한 번에 맨 아래로 간다.
    // 맨 아래 자리를 알리는 사건이 오기 전에 다시 올리면 화면은 그 전 자리와 비교해 단추를 켜지 않으므로, 그 사건을 받은 뒤에 올린다.
    await scroll.evaluate((element) => {
      const target = element as HTMLElement & { atBottom?: Promise<void> };
      target.atBottom = new Promise((resolve) => {
        const onScroll = () => {
          if (
            element.scrollHeight - element.scrollTop - element.clientHeight >
            2
          )
            return;
          element.removeEventListener("scroll", onScroll);
          resolve();
        };
        element.addEventListener("scroll", onScroll);
      });
    });
    await latest.click();
    await scroll.evaluate(
      (element) =>
        (element as HTMLElement & { atBottom?: Promise<void> }).atBottom,
    );
    await expect.poll(gap).toBeLessThanOrEqual(2);
    await expect(latest).toHaveCount(0);

    // 다시 올렸다가 맨 아래 근처로 직접 돌아와도 숨는다
    await scrollBy(-height * 2);
    await expect(latest).toBeVisible();
    await scroll.evaluate((element) => {
      element.scrollTop = element.scrollHeight;
      element.dispatchEvent(new Event("scroll"));
    });
    await expect(latest).toHaveCount(0);
  });

  await test.step("떠 있는 최근 대화로 단추가 답 아래 단추 줄과 겹친 자리를 눌러도 단추가 받아 맨 아래로 간다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page);
    await servePages(
      page,
      conversationId,
      await longHistory(page, conversationId),
    );
    await page.goto(`/chat/${conversationId}`);
    await expect(line(page, 80)).toBeVisible();
    await scrollUpFromLatest(page);
    await expect(line(page, 50)).toHaveCount(1);
    const latest = page.getByRole("button", { name: "최근 대화로" });
    await expect(latest).toBeVisible();

    // 답 아래 단추 줄의 가운데를 떠 있는 단추의 가운데에 맞춘다.
    const row = line(page, 60)
      .getByRole("button", { name: "답 복사" })
      .locator("xpath=ancestor::div[contains(@class, 'mt-2')][1]");
    const middle = (target: Locator) =>
      target.evaluate((element) => {
        const box = element.getBoundingClientRect();
        return box.top + box.height / 2;
      });
    await expect
      .poll(async () => {
        const gap = (await middle(row)) - (await middle(latest));
        await page
          .getByTestId("message-scroll")
          .evaluate((element, by) => element.scrollBy(0, by), gap);
        return Math.abs((await middle(row)) - (await middle(latest)));
      })
      .toBeLessThanOrEqual(1);

    const receiver = await latest.evaluate((element) => {
      const box = element.getBoundingClientRect();
      const hit = document.elementFromPoint(
        box.left + box.width / 2,
        box.top + box.height / 2,
      );
      return element.contains(hit) ? "최근 대화로" : (hit?.className ?? null);
    });
    expect(receiver).toBe("최근 대화로");
    await latest.click();
    await expect(line(page, 80)).toBeInViewport();
  });

  await test.step("입력창 위의 스킬 목록은 떠 있는 최근 대화로 단추보다 위에 그려진다", async () => {
    await page.unrouteAll({ behavior: "ignoreErrors" });
    const conversationId = await createConversation(page);
    await servePages(
      page,
      conversationId,
      await longHistory(page, conversationId),
    );
    await page.route("**/api/chat/skill-delegations/targets", (route) =>
      route.fulfill({
        json: [
          {
            agentCode: "career-fake",
            agentName: "커리어",
            skills: ["one", "two", "three", "four", "five"],
            skillDescriptions: {},
          },
        ],
      }),
    );
    await page.goto(`/chat/${conversationId}`);
    await expect(line(page, 80)).toBeVisible();
    await scrollUpFromLatest(page);
    const latest = page.getByRole("button", { name: "최근 대화로" });
    await expect(latest).toBeVisible();
    const box = (await latest.boundingBox())!;

    await page.getByRole("textbox", { name: "메시지" }).fill("/커리");
    const skills = page.getByRole("listbox", { name: "스킬 고르기" });
    await expect(skills.getByRole("option")).toHaveCount(5);
    await expect(latest).toBeVisible();
    const covered = (await skills.boundingBox())!;
    const y = box.y + box.height / 2;
    // 목록이 단추 자리까지 올라와야 층을 볼 수 있다.
    expect(covered.y).toBeLessThan(y);
    expect(
      await skills.evaluate(
        (element, [px, py]) =>
          element.contains(document.elementFromPoint(px!, py!)),
        [box.x + box.width / 2, y],
      ),
    ).toBe(true);
  });
});
