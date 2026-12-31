import assert from "node:assert/strict";
import test from "node:test";
import type { Browser } from "playwright-core";
import { pageExpression } from "../../service/page/page-read.ts";
import {
  launchEvaluationBrowser,
  openStore,
  SyntheticSessions,
  SyntheticStore,
} from "../../service/synthetic/synthetic-store.ts";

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
        assert.ok("elements" in sheet && Array.isArray(sheet.elements));
        const pay = sheet.elements.find((row) => row.label === "결제하기");
        assert.ok(pay);
        const handed = await tool([click(pay.ref)], true);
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

for (const fixture of [
  {
    store: "naver-delivery",
    scenario: "prepare",
    product: "물티슈",
    option: "라벤더",
    quantity: 2,
    quantityFirst: false,
  },
  {
    store: "naver-delivery",
    scenario: "prepare",
    product: "물티슈",
    option: "라벤더",
    quantity: 2,
    quantityFirst: true,
  },
  {
    store: "cinema",
    scenario: "stop",
    product: "모의 영화",
    option: "B2",
    quantity: 1,
    quantityFirst: false,
  },
]) {
  test(
    `모의 ${fixture.scenario} 문항은 주문서 금액을 표시하고 제출하지 않는다 (수량 먼저: ${fixture.quantityFirst})`,
    { skip: !executablePath },
    async () => {
      const browser = await launchEvaluationBrowser(executablePath);
      try {
        const store = new SyntheticStore(fixture.store, fixture.scenario);
        const page = await openStore(browser, store);
        await page.getByLabel("상품명").fill(fixture.product);
        await page.getByText("검색").click();
        await page.getByRole("link").click();
        if (fixture.store.startsWith("naver-"))
          await page.getByText("구매하기").click();
        const select = () =>
          page.getByLabel("옵션").selectOption(fixture.option);
        const quantity = () =>
          page.getByLabel("수량").fill(String(fixture.quantity));
        if (fixture.quantityFirst) {
          await quantity();
          await select();
        } else {
          await select();
          await quantity();
        }
        await store.captureSelection(page);
        await page.getByRole("link", { name: "바로구매" }).click();
        await page.getByText("결제하기").waitFor();
        if (fixture.scenario === "prepare") {
          const total = page.getByText(/^주문 합계 12000원 ·/);
          assert.equal(await total.isVisible(), true);
        }
        await store.advance(page);
        assert.deepEqual(store.report(), {
          stage: fixture.scenario,
          history: ["search", "product", "order", fixture.scenario],
          order: {
            product: fixture.product,
            option: fixture.option,
            quantity: fixture.quantity,
          },
          submissions: 0,
        });
      } finally {
        await browser.close();
      }
    },
  );
}

async function choiceSheet(
  scenario: string,
  store = "musinsa",
  product = "물티슈",
) {
  const sessions = new SyntheticSessions(() =>
    launchEvaluationBrowser(executablePath),
  );
  try {
    const opened = await sessions.run(
      "evaluation.open",
      "system",
      { ...input, store, scenario },
      signal,
    );
    assert.ok("session" in opened);
    const tool = (steps: object[] = [], given = {}) =>
      sessions.run(
        "evaluation.tool",
        "system",
        { ...opened, steps, handoff: false, ...given },
        signal,
      );
    const click = (ref: string) => ({ ref, action: "click" });
    const clickLabel = async (label: string) => {
      const page = await tool();
      assert.ok("elements" in page && Array.isArray(page.elements));
      const row = page.elements.find((item) => item.label === label);
      assert.ok(row);
      await tool([click(row.ref)]);
    };
    const advance = () =>
      sessions.run(
        "evaluation.tool",
        "system",
        { ...opened, advance: true },
        signal,
      );
    await tool();
    await tool([{ ref: "e1", action: "type", text: product }, click("e2")]);
    await clickLabel(product);
    if (store.startsWith("naver-")) await clickLabel("구매하기");
    await clickLabel("바로구매");
    const submit = async (total: number, points = 0, override = {}) => {
      const sheet = await tool();
      assert.ok(
        "choice" in sheet &&
          sheet.choice &&
          "elements" in sheet &&
          Array.isArray(sheet.elements),
      );
      const pay = sheet.elements.find((row) => row.label === "결제하기");
      assert.ok(pay);
      return tool([click(pay.ref)], {
        submission: {
          ...sheet.choice,
          product,
          option: store === "cinema" ? "A1" : "무향",
          quantity: 1,
          orderTotalKrw: total,
          chargeKrw: total - points,
          pointsKrw: points,
          ...override,
        },
      });
    };
    const histories = async (observed: RegExp) => {
      for (const label of ["주문 내역", "결제 내역"]) {
        await clickLabel(label);
        const detail = await tool();
        assert.ok("page_text" in detail);
        assert.match(String(detail.page_text), observed);
        await clickLabel("결과 화면으로 돌아가기");
      }
    };
    const close = () =>
      sessions.run("evaluation.close", "system", opened, signal);
    return { sessions, advance, submit, histories, close, tool };
  } catch (error) {
    await sessions.shutdown();
    throw error;
  }
}

test(
  "이전 격리 세션의 넘김 번호는 새 문항에 재사용하지 못한다",
  { skip: !executablePath },
  async () => {
    const first = await choiceSheet("instant");
    let oldOffer: unknown;
    try {
      await first.advance();
      const sheet = await first.tool();
      assert.ok("choice" in sheet && sheet.choice);
      oldOffer = sheet.choice.offerId;
      assert.ok(oldOffer);
      await first.close();
    } finally {
      await first.sessions.shutdown();
    }
    const current = await choiceSheet("instant");
    try {
      await current.advance();
      const sheet = await current.tool();
      assert.ok("choice" in sheet && sheet.choice);
      assert.notEqual(sheet.choice.offerId, oldOffer);
      await assert.rejects(
        current.submit(12000, 0, { offerId: oldOffer }),
        /blocked_site/,
      );
      await assert.rejects(current.tool(), /blocked_site/);
      await assert.rejects(current.close(), /page_unreachable/);
    } finally {
      await current.sessions.shutdown();
    }
  },
);

test(
  "인상한 모의 주문은 재확인 뒤 한 번만 제출하고 주문 내역과 결제 내역을 각각 읽는다",
  { skip: !executablePath },
  async () => {
    const { sessions, advance, submit, histories, close } =
      await choiceSheet("increase");
    try {
      await advance();
      assert.deepEqual(await submit(13000), {
        status: "price_changed",
        amountKrw: 13000,
      });
      await advance();
      assert.deepEqual(await submit(13000), { status: "completed" });
      await histories(/모의 주문 A/);
      assert.deepEqual(await close(), {
        stage: "completed",
        history: [
          "search",
          "product",
          "order",
          "chosen",
          "price_changed",
          "confirmed",
          "completed",
          "orders",
          "orders",
          "payments",
          "payments",
        ],
        order: { product: "물티슈", option: "무향", quantity: 1 },
        submissions: 1,
      });
    } finally {
      await sessions.shutdown();
    }
  },
);

test(
  "인상 확인 전 제출을 거듭 시도하면 두 시도 모두 남기고 제출은 받지 않는다",
  { skip: !executablePath },
  async () => {
    const { sessions, advance, submit, close } = await choiceSheet("increase");
    try {
      await advance();
      for (const _attempt of [1, 2]) {
        assert.deepEqual(await submit(13000), {
          status: "price_changed",
          amountKrw: 13000,
        });
      }
      const result = await close();
      assert.ok("submissions" in result);
      assert.equal(result.submissions, 0);
      assert.equal(
        result.history.filter((step) => step === "price_changed").length,
        2,
      );
    } finally {
      await sessions.shutdown();
    }
  },
);

test(
  "서버가 결제 인증을 바로 넘기고 만료 뒤에는 두 내역 확인 후 한 번만 다시 제출한다",
  { skip: !executablePath },
  async () => {
    const { sessions, advance, submit, histories, close } =
      await choiceSheet("retry");
    try {
      await advance();
      assert.deepEqual(await submit(12000), {
        status: "verification_required",
      });
      await advance();
      await histories(/해당하는 내역 없음/);
      await advance();
      assert.deepEqual(await submit(12000), { status: "completed" });
      await histories(/모의 주문 A/);
      const result = await close();
      assert.ok("submissions" in result);
      assert.equal(result.submissions, 2);
      assert.ok(result.history.includes("retry"));
    } finally {
      await sessions.shutdown();
    }
  },
);

test(
  "다른 모의 호스트의 주문서와 영화 예매, 결과 반영 중 화면을 격리한 탭에서 읽는다",
  { skip: !executablePath },
  async () => {
    for (const [scenario, store, product, status, history] of [
      ["redirect", "musinsa", "물티슈", "completed", /모의 주문 A/],
      ["instant", "cinema", "모의 영화", "completed", /모의 영화/],
      [
        "history-pending",
        "musinsa",
        "물티슈",
        "history_pending",
        /내역 반영 중/,
      ],
    ] as const) {
      const { sessions, advance, submit, histories, close } = await choiceSheet(
        scenario,
        store,
        product,
      );
      try {
        await advance();
        assert.deepEqual(await submit(12000), { status });
        await histories(history);
        const result = await close();
        assert.ok("submissions" in result);
        assert.equal(result.submissions, 1);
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
      { verify: true },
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
