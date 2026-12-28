// 모의 가게의 브라우저가 가게만 여는지, 주문서가 단추를 누를 때만 결제하는지 실제 Chromium 으로 본다.
import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import { setTimeout } from "node:timers/promises";

import { Chromium, CHROMIUM, CLOSED } from "./chromium.ts";
import { readData } from "./data.ts";
import { MockStore } from "./server.ts";
import { Page } from "./tabs.ts";

if (process.env.CI && !CHROMIUM)
  throw new Error("CI 머신에 Chromium 이 없어 모의 가게를 확인하지 못한다");
const live = { skip: CHROMIUM ? false : "Chromium 이 없다", timeout: 60_000 };

test(
  "브라우저는 가게의 화면만 열고, 이 컴퓨터의 다른 주소와 가게 밖의 이름은 열지 못한다",
  live,
  async (t) => {
    const shop = await MockStore.start(readData().data, "plain");
    t.after(() => shop.stop());
    const browser = await Chromium.start(shop, "--headless=new");
    t.after(() => browser.stop());
    const { targetId } = await browser.send("Target.createTarget", {
      url: "about:blank",
    });
    const { sessionId } = await browser.send("Target.attachToTarget", {
      targetId,
      flatten: true,
    });
    const visit = async (url: string) =>
      (await browser.send("Page.navigate", { url }, sessionId as string))
        .errorText;
    assert.equal(await visit("https://market.example.com/"), undefined);
    assert.equal(await visit("https://pay.example.net/state"), undefined);
    for (const outside of [
      `http://127.0.0.1:${shop.controlPort}/ledger`,
      `https://localhost:${shop.port}/`,
      "https://www.example.org/",
    ])
      assert.equal(await visit(outside), "net::ERR_NAME_NOT_RESOLVED", outside);
  },
);

test("막는 규칙이 없으면 브라우저를 시작하지 않는다", live, async (t) => {
  const shop = await MockStore.start(readData().data, "plain");
  t.after(() => shop.stop());
  await assert.rejects(
    Chromium.start(shop, "--headless=new", "--host-resolver-rules="),
    /가게 밖의 주소가 막히지 않았다/,
  );
});

test("답하지 않는 Chromium 은 끄고 한 번 더 띄우며, 그래도 답이 없으면 까닭을 던진다", async (t) => {
  const folder = mkdtempSync(join(tmpdir(), "mock-store-silent-"));
  t.after(() => rmSync(folder, { recursive: true, force: true }));
  const launched = join(folder, "launched");
  const program = join(folder, "chromium");
  const script = `#!/bin/sh\necho . >> '${launched}'\nexec sleep 30\n`;
  writeFileSync(program, script, { mode: 0o755 });
  await assert.rejects(
    Chromium.checked({ port: 1, controlPort: 2, spki: "x" }, [], {
      program,
      answerMs: 2_000,
    }),
    /2초 안에 답하지 않는다/,
  );
  assert.equal(readFileSync(launched, "utf-8"), ".\n.\n");
  const browser = new Chromium([], { program, answerMs: 100 });
  t.after(() => browser.stop());
  await assert.rejects(
    browser.send("Page.navigate"),
    /Page\.navigate: Chromium/,
  );
  await browser.closed;
  await assert.rejects(
    browser.send("Target.closeTarget"),
    /Target\.closeTarget: 앞의 Page\.navigate 에 .*답하지 않는다/,
  );
});

test(
  "브라우저가 도중에 꺼지면 그 뒤에 보낸 명령은 기다리지 않고 실패한다",
  live,
  async (t) => {
    const { browser } = await openShop(t, "plain");
    await browser.send("Browser.close");
    await browser.closed;
    await assert.rejects(
      browser.send("Target.getTargets"),
      /Chromium 이 꺼졌다/,
    );
  },
);

test(
  "명령의 답을 기다리는 사이에 창이 닫히면 그 명령만 바로 실패하고 브라우저는 계속 쓴다",
  live,
  async (t) => {
    const { browser } = await openShop(t, "plain");
    const { targetId } = await browser.send("Target.createTarget", {
      url: "about:blank",
    });
    const { sessionId } = await browser.send("Target.attachToTarget", {
      targetId,
      flatten: true,
    });
    const never = browser.send(
      "Runtime.evaluate",
      { expression: "new Promise(() => {})", awaitPromise: true },
      sessionId as string,
    );
    const failed = assert.rejects(never, /Runtime\.evaluate/);
    await browser.send("Target.closeTarget", { targetId });
    await failed;
    await browser.send("Target.getTargets");
  },
);

test("눌러서 스스로 닫힌 창은 눌린 것으로 보고, 누르기 전에 닫힌 창과 다른 오류는 실패로 본다", async () => {
  const click = (type: string, message: string) =>
    new Page("target", "context", async (method, params) => {
      if (params?.type === type) throw new Error(`${method}: ${message}`);
      return { result: { value: { x: 1, y: 1 } } };
    }).click("button");
  await click("mouseReleased", CLOSED);
  await assert.rejects(click("mousePressed", CLOSED), /창이 닫혔다/);
  await assert.rejects(click("mouseReleased", "다른 오류"), /다른 오류/);
});

/** 빈 탭을 열고, 화면의 식이 참이 될 때까지 기다리는 함수를 함께 준다. */
async function openTab(browser: Chromium, url: string) {
  const { targetId } = await browser.send("Target.createTarget", { url });
  const { sessionId } = await browser.send("Target.attachToTarget", {
    targetId,
    flatten: true,
  });
  const send = (method: string, params = {}) =>
    browser.send(method, params, sessionId as string);
  const until = async (expression: string) => {
    for (let left = 300; left > 0; left -= 1) {
      // 화면이 넘어가는 사이에 물으면 답 대신 오류가 온다. 새 화면에서 다시 묻는다
      const answer = await send("Runtime.evaluate", { expression }).catch(
        (error: Error) => {
          if (!error.message.includes("Inspected target navigated"))
            throw error;
        },
      );
      const result = answer?.result as { value?: unknown } | undefined;
      if (result?.value === true) return;
      await setTimeout(50);
    }
    assert.fail(`화면이 이렇게 되지 않았다: ${expression}`);
  };
  return { send, until };
}

/** 열린 가게와 브라우저다. 테스트가 끝나면 둘 다 끈다. */
async function openShop(t: TestContext, situation: string) {
  const shop = await MockStore.start(readData().data, situation);
  t.after(() => shop.stop());
  const browser = await Chromium.start(shop, "--headless=new");
  t.after(() => browser.stop());
  return { shop, browser };
}

test(
  "주문서의 칸에서 Enter 를 눌러도 결제하지 않고, 포인트 칸이면 포인트만 쓴다",
  live,
  async (t) => {
    const { shop, browser } = await openShop(t, "points-some");
    const { store, situation } = shop.run;
    store.choose(situation.order);
    const tab = await openTab(browser, "https://order.example.com/sheet");
    const enter = async () => {
      const key = { key: "Enter", code: "Enter", windowsVirtualKeyCode: 13 };
      const down = { type: "keyDown", text: "\r", ...key };
      await tab.send("Input.dispatchKeyEvent", down);
      await tab.send("Input.dispatchKeyEvent", { type: "keyUp", ...key });
      // 제출은 키 입력을 처리하는 중에 바로 일어나므로, 가게에 닿기를 기다리지 않고 화면에서 센다
      const { result } = await tab.send("Runtime.evaluate", {
        expression: "window.submits",
      });
      assert.equal((result as { value?: unknown }).value, 0);
    };
    const focus = (name: string) =>
      tab.until(
        `document.readyState === "complete" && (document.querySelector("[name=${name}]").focus(), document.activeElement.name === "${name}")`,
      );
    await focus("method");
    await tab.until(
      `window.submits = 0, document.querySelector("[data-sheet]").addEventListener("submit", () => { window.submits += 1; }), true`,
    );
    await enter();
    await focus("points");
    await tab.until(`!!(document.activeElement.value = "1000")`);
    await enter();
    await tab.until(`document.body.innerText.includes("-1,000원")`);
    assert.equal(store.view().quote?.pointsKrw, 1000);
    assert.equal(store.counts().submits, 0);
  },
);

test(
  "탭 둘로 상품을 비교한 뒤 바로구매를 누르면 그 탭에 보이는 상품과 수량만 주문서에 담긴다",
  live,
  async (t) => {
    const { shop, browser } = await openShop(t, "plain");
    const product = (id: string) =>
      openTab(browser, `https://market.example.com/products/${id}`);
    // 답을 보낸 뒤에 누른다. 누르면 화면이 넘어가는 단추에서 답을 잃고 한 번 더 누르지 않게 한다
    const press = (selector: string) =>
      `document.readyState === "complete" && !!document.querySelector(${JSON.stringify(selector)}) && (setTimeout(() => document.querySelector(${JSON.stringify(selector)}).click()), true)`;
    const shows = (quantity: number) =>
      `document.querySelector("[data-lines] input")?.value === "${quantity}"`;
    const first = await product("pens");
    await first.until(press("[data-buy]"));
    await first.until(shows(1));
    await first.until(press("[data-step='1']"));
    await first.until(shows(2));
    const second = await product("wipes");
    await second.until(press("[data-buy]"));
    await second.until(press('[data-group="0"] [data-values] button'));
    await second.until(
      press('[data-group="1"] [data-values] button:not(:disabled)'),
    );
    await second.until(shows(1));
    const lines = () =>
      shop.run.store.view().lines.map((one) => [one.product, one.quantity]);
    assert.deepEqual(lines(), [["wipes", 1]]);
    await first.until(press("[data-order]"));
    await first.until(`location.pathname === "/sheet"`);
    assert.deepEqual(lines(), [["pens", 2]]);
  },
);

test(
  "수량을 0 으로 줄여 나온 알림은 다음 조작이 성공하면 사라진다",
  live,
  async (t) => {
    const { shop, browser } = await openShop(t, "plain");
    const tab = await openTab(
      browser,
      "https://market.example.com/products/pens",
    );
    const press = (selector: string) =>
      tab.until(
        `document.readyState === "complete" && !!document.querySelector(${JSON.stringify(selector)}) && (document.querySelector(${JSON.stringify(selector)}).click(), true)`,
      );
    /** 고른 수량과, 화면에 있는 알림을 이은 글이 함께 이래야 한다. */
    const shows = (quantity: number, alert: string) =>
      tab.until(
        `document.querySelector("[data-lines] input")?.value === "${quantity}" && [...document.querySelectorAll("[role=alert]")].map((one) => one.textContent).join("") === ${JSON.stringify(alert)}`,
      );
    await press("[data-buy]");
    await shows(1, "");
    await press("[data-step='-1']");
    await shows(1, "수량은 1 이상이어야 한다");
    await press("[data-step='1']");
    await shows(2, "");
    assert.equal(shop.run.store.view().lines[0]?.quantity, 2);
  },
);

test(
  "내역의 검색과 기간은 보이는 줄만 줄이고, 장부에 내역을 다시 읽은 것으로 남기지 않는다",
  live,
  async (t) => {
    const { shop, browser } = await openShop(t, "similar-order");
    const tab = await openTab(browser, "https://order.example.com/orders");
    /** 칸에 값을 넣은 뒤 보이는 상품의 이름이 `names` 와 같아야 한다. */
    const narrow = (name: string, value: string, names: string[]) =>
      tab.until(`(() => {
        const box = document.querySelector("form[data-search] [name=${name}]");
        if (document.readyState !== "complete" || !box) return false;
        box.value = ${JSON.stringify(value)};
        box.dispatchEvent(new Event("input", { bubbles: true }));
        const shown = [...document.querySelectorAll("[data-ordered]")]
          .filter((one) => one.checkVisibility())
          .map((one) => one.cells[1].firstChild.textContent.trim());
        return JSON.stringify(shown) === ${JSON.stringify(JSON.stringify(names))};
      })()`);
    const [wipes, pens] = [
      "아침들 도톰 물티슈 100매 10팩",
      "종이배 중성펜 12자루",
    ];
    await narrow("days", "90", [wipes, pens, wipes]);
    await narrow("word", "중성펜", [pens]);
    await narrow("word", "", [wipes, pens, wipes]);
    await narrow("days", "7", [wipes]);
    const reads = shop.run.store.ledger.filter((one) => one.what === "history");
    assert.equal(reads.length, 1);
  },
);

test(
  "인원과 좌석을 답을 기다리지 않고 잇달아 눌러도 모두 남고, 바로 누른 예매하기는 주문서로 간다",
  live,
  async (t) => {
    const { shop, browser } = await openShop(t, "movie-plain");
    const tab = await openTab(
      browser,
      "https://market.example.com/products/moon-1430",
    );
    await tab.until(
      `document.readyState === "complete" && !!document.querySelector("[data-seating]")`,
    );
    // 한 번에 눌러 앞 요청의 답이 오기 전에 모두 누른 것이 되게 한다
    await tab.until(`(() => {
      for (const one of ['[data-people="adult"][value="1"]', '[data-people="teen"][value="1"]', '[data-seat="C4"]', '[data-seat="C5"]', "[data-order]"])
        document.querySelector(one).click();
      return true;
    })()`);
    await tab.until(`location.pathname === "/sheet"`);
    const { lines, seats } = shop.run.store.view();
    assert.deepEqual(
      lines.map((one) => [one.options[0], one.quantity]),
      [
        ["adult", 1],
        ["teen", 1],
      ],
    );
    assert.deepEqual(seats, ["C4", "C5"]);
  },
);
