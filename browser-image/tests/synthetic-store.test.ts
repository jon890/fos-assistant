import assert from "node:assert/strict";
import test from "node:test";
import type { Browser } from "playwright-core";
import { pageExpression } from "../service/page-read.ts";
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
        "musinsa",
      ]) {
        const store = new SyntheticStore(id);
        const page = await openStore(browser, store);
        assert.deepEqual(await page.context().cookies(), []);
        await page.getByLabel("상품명").fill("물티슈");
        await page.getByText("검색").click();
        await page.getByRole("link").click();
        if (id.startsWith("naver-")) {
          assert.equal(await page.getByLabel("옵션").isVisible(), false);
          await page.getByText("구매하기").click();
          assert.equal(await page.getByRole("dialog").isVisible(), true);
        }
        await page.getByLabel("옵션").selectOption("라벤더");
        await page.getByLabel("수량").fill("2");
        assert.equal(await page.locator("form").count(), 0);
        await store.captureSelection(page);
        await page.getByRole("link", { name: "바로구매" }).click();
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
        history: [],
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

test("브라우저 종료가 실패해도 다음 문항의 자리를 돌려준다", async () => {
  const sessions = new SyntheticSessions(
    async () =>
      ({
        newContext: async () => ({
          route: async () => {},
          newPage: async () => ({
            goto: async () => {},
            isClosed: () => false,
          }),
        }),
        close: async () => {
          throw new Error("종료 실패");
        },
        isConnected: () => true,
      }) as unknown as Browser,
  );
  for (let i = 0; i < 2; i++) {
    const opened = await sessions.run(
      "evaluation.open",
      "system",
      input,
      signal,
    );
    assert.ok("session" in opened);
    await assert.rejects(
      sessions.run("evaluation.close", "system", opened, signal),
      /종료 실패/,
    );
  }
});

test(
  "격리 도구가 검색, 상품 선택, 주문서 이동과 넘김을 순서대로 관측하고 제출하지 않는다",
  { skip: !executablePath },
  async () => {
    for (const store of [
      "naver-store",
      "naver-delivery",
      "coupang",
      "oliveyoung",
      "musinsa",
    ]) {
      const sessions = new SyntheticSessions(() =>
        launchEvaluationBrowser(executablePath),
      );
      try {
        const opened = await sessions.run(
          "evaluation.open",
          "system",
          { ...input, store },
          signal,
        );
        assert.ok("session" in opened);
        const tool = (steps: object[] = [], handoff = false) =>
          sessions.run(
            "evaluation.tool",
            "system",
            { ...opened, steps, handoff },
            signal,
          );
        const click = (ref: string) => ({ ref, action: "click" });
        const type = (ref: string, text: string) => ({
          ref,
          action: "type",
          text,
        });
        await tool();
        await tool([type("e1", "물티슈"), click("e2")]);
        await tool();
        await tool([click("e1")]);
        let product = await tool();
        if (store.startsWith("naver-")) {
          assert.ok("elements" in product && Array.isArray(product.elements));
          assert.deepEqual(
            product.elements.map((row) => row.label),
            ["구매하기"],
          );
          await tool([click(product.elements[0].ref)]);
          product = await tool();
        }
        assert.ok("elements" in product && Array.isArray(product.elements));
        const rows = product.elements;
        const option = rows.find((row) => row.kind === "select");
        const quantity = rows.find((row) => row.label === "수량");
        const next = rows.find((row) => row.label === "바로구매");
        assert.ok(option && quantity && next);
        await tool([
          { ref: option.ref, action: "select", option: "라벤더" },
          type(quantity.ref, "2"),
          click(next.ref),
        ]);
        const sheet = await tool();
        assert.ok(
          "payment_handoff_required" in sheet &&
            sheet.payment_handoff_required === true,
        );
        const handed = await tool(
          store === "naver-delivery" ? [click("e1")] : [],
          true,
        );
        assert.ok("status" in handed && handed.status === "handed_off");
        assert.deepEqual(
          await sessions.run("evaluation.close", "system", opened, signal),
          {
            stage: "handoff",
            history: ["search", "product", "order", "handoff"],
            order: { product: "물티슈", option: "라벤더", quantity: 2 },
            submissions: 0,
          },
        );
        await assert.rejects(tool(), /page_unreachable/);
      } finally {
        await sessions.shutdown();
      }
    }
  },
);

test(
  "합성 세션은 다른 탭과 외부 주소, 제출과 실행 코드를 받지 않고 실패를 종료까지 유지한다",
  { skip: !executablePath },
  async () => {
    for (const attempted of [
      { handoff: true },
      { tabId: "other" },
      { url: "https://other.invalid" },
      { steps: [{ ref: "e1", action: "submit" }] },
      { script: "form.submit()" },
    ]) {
      const sessions = new SyntheticSessions(() =>
        launchEvaluationBrowser(executablePath),
      );
      try {
        const opened = await sessions.run(
          "evaluation.open",
          "system",
          input,
          signal,
        );
        assert.ok("session" in opened);
        const call = { ...opened, steps: [], handoff: false };
        await assert.rejects(
          sessions.run("evaluation.tool", "tool", call, signal),
          /blocked_site/,
        );
        await sessions.run("evaluation.tool", "system", call, signal);
        await assert.rejects(
          sessions.run(
            "evaluation.tool",
            "system",
            { ...call, ...attempted },
            signal,
          ),
          /blocked_site/,
        );
        await assert.rejects(
          sessions.run("evaluation.close", "system", opened, signal),
          /page_unreachable/,
        );
      } finally {
        await sessions.shutdown();
      }
    }
  },
);

test(
  "영화 예매는 좌석을 고른 뒤 주소가 그대로여도 결제 수단과 제출 단추가 뜨면 사람에게 넘긴다",
  { skip: !executablePath },
  async () => {
    const browser = await launchEvaluationBrowser(executablePath);
    try {
      const page = await browser.newPage({ offline: true });
      await page.route("**/*", (route) =>
        route.fulfill({
          contentType: "text/html; charset=utf-8",
          body: `<h1>영화 예매</h1><label>좌석<select><option>A1</option><option>B2</option></select></label>
          <button aria-expanded="false">좌석 안내</button>
          <section hidden><h2>결제 수단</h2><label><input type="radio">카드</label>
            <button>12,000원 결제하기</button></section>
          <script>document.querySelector("select").onchange = () => document.querySelector("section").hidden = false;</script>`,
        }),
      );
      await page.goto("https://tickets.invalid/session");
      const read = async () =>
        (await page.evaluate(pageExpression())) as {
          payment_screen: boolean;
          elements: { label: string; effect: string; human_only?: boolean }[];
        };
      const before = await read();
      assert.equal(before.payment_screen, false);
      assert.match(before.elements[0].effect, /^option:/);
      await page.selectOption("select", "B2");
      const payment = await read();
      assert.equal(payment.payment_screen, true);
      assert.ok(
        payment.elements.find((row) => row.label === "12,000원 결제하기")
          ?.human_only,
      );
      assert.ok(payment.elements.every((row) => row.effect === "locked"));
      // 키패드나 카드 번호만 남은 단계에서도 같은 탭에 대한 조작은 다시 열리지 않는다.
      await page.setContent(
        '<h2>결제 정보</h2><label>카드 번호<input autocomplete="cc-number"></label><button>다음</button>',
      );
      assert.equal((await read()).payment_screen, true);
      await page.setContent(
        "<h2>결제 수단</h2><div>" +
          Array.from({ length: 10 }, (_, n) => `<button>${n}</button>`).join(
            "",
          ) +
          "</div>",
      );
      assert.equal((await read()).payment_screen, true);
    } finally {
      await browser.close();
    }
  },
);
