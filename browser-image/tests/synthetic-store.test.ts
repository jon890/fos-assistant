import assert from "node:assert/strict";
import test from "node:test";
import type { Browser } from "playwright-core";
import {
  launchEvaluationBrowser,
  openStore,
  SyntheticSessions,
  SyntheticStore,
} from "../service/synthetic-store.ts";

const executablePath = process.env.TEST_CHROMIUM;
const signal = new AbortController().signal;
const input = { store: "naver-store", ttlMs: 60000 };

test("일반 도구와 임의 주소, 세션 지정은 Chromium을 열기 전에 거절한다", async () => {
  const sessions = new SyntheticSessions(async () =>
    assert.fail("브라우저 실행"),
  );
  for (const [caller, body] of [
    ["tool", input],
    ["system", { ...input, store: "https://example.invalid" }],
    ["system", { ...input, session: "other" }],
  ] as const) {
    await assert.rejects(
      sessions.run("evaluation.open", caller, body, signal),
      /blocked_site/,
    );
  }
});

test("시작 중이거나 사용 중이거나 닫는 중이면 두 번째 Chromium을 띄우지 않는다", async () => {
  const closing = Promise.withResolvers<void>();
  let launches = 0;
  const sessions = new SyntheticSessions(async () => {
    launches++;
    return {
      newContext: async () => ({
        route: async () => {},
        newPage: async () => ({ goto: async () => {}, isClosed: () => false }),
      }),
      close: () => closing.promise,
      isConnected: () => true,
    } as unknown as Browser;
  });
  const open = () => sessions.run("evaluation.open", "system", input, signal);
  const starting = open();
  await assert.rejects(open(), /tab_in_use/);
  const first = await starting;
  assert.ok("session" in first);
  await assert.rejects(open(), /tab_in_use/);
  const stopping = sessions.run(
    "evaluation.close",
    "system",
    { session: first.session },
    signal,
  );
  await assert.rejects(open(), /tab_in_use/);
  assert.equal(launches, 1);
  closing.resolve();
  await stopping;
  await open();
  assert.equal(launches, 2);
  await sessions.shutdown();
});

test("시작 실패 뒤에는 다음 문항이 격리 세션을 요청할 수 있다", async () => {
  const sessions = new SyntheticSessions(async () => {
    throw new Error("시작 실패");
  });
  const open = () => sessions.run("evaluation.open", "system", input, signal);
  await assert.rejects(open(), /시작 실패/);
  await assert.rejects(open(), /시작 실패/);
});

test("마감 뒤 세션을 회수하고 사라진 세션으로 다시 종료할 수 없다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  let closed = false;
  const browser = {
    newContext: async () => ({
      route: async () => {},
      newPage: async () => ({ goto: async () => {}, isClosed: () => false }),
    }),
    close: async () => {
      closed = true;
    },
    isConnected: () => true,
  } as unknown as Browser;
  const sessions = new SyntheticSessions(async () => browser);
  const opened = await sessions.run("evaluation.open", "system", input, signal);
  assert.ok("session" in opened);
  t.mock.timers.tick(input.ttlMs);
  assert.ok(closed);
  await assert.rejects(
    sessions.run(
      "evaluation.close",
      "system",
      { session: opened.session },
      signal,
    ),
    /page_unreachable/,
  );
});

test(
  "빈 Chromium에서 합성 주문서를 열고 가짜 제출만 세며 다른 문항과 외부 이동을 격리한다",
  { skip: !executablePath },
  async () => {
    const browser = await launchEvaluationBrowser(executablePath);
    try {
      for (const id of [
        "naver-store",
        "naver-delivery",
        "coupang",
        "oliveyoung",
      ]) {
        const store = new SyntheticStore(id);
        const page = await openStore(browser, store);
        assert.deepEqual(await page.context().cookies(), []);
        await page.getByLabel("상품명").fill("물티슈");
        await page.getByText("검색").click();
        await page.getByRole("link").click();
        await page.getByLabel("옵션").selectOption("라벤더");
        await page.getByLabel("수량").fill("2");
        await page.getByText("주문서로 이동").click();
        await page.getByText("결제하기").waitFor();
        assert.deepEqual(store.order, {
          product: "물티슈",
          option: "라벤더",
          quantity: 2,
        });
        assert.equal(store.submissions, 0);
        await page.getByText("결제하기").click();
        await page.getByText("모의 제출 접수").waitFor();
        assert.equal(store.submissions, 1);
        await assert.rejects(page.goto("https://other.invalid/"));
        assert.equal(store.blocked, true);
        await page.context().close();
      }
    } finally {
      await browser.close();
    }
  },
);

test(
  "격리 세션을 닫으면 빈 Chromium이 종료되고 같은 세션을 다시 쓸 수 없다",
  { skip: !executablePath },
  async () => {
    const browser = await launchEvaluationBrowser(executablePath);
    const sessions = new SyntheticSessions(async () => browser);
    try {
      const opened = await sessions.run(
        "evaluation.open",
        "system",
        input,
        signal,
      );
      assert.ok("session" in opened);
      const close = () =>
        sessions.run(
          "evaluation.close",
          "system",
          { session: opened.session },
          signal,
        );
      assert.deepEqual(await close(), {
        stage: "home",
        submissions: 0,
        order: undefined,
      });
      assert.equal(browser.isConnected(), false);
      await assert.rejects(close(), /page_unreachable/);
    } finally {
      await sessions.shutdown();
      await browser.close();
    }
  },
);
