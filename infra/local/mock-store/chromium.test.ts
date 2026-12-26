// 모의 가게의 브라우저가 가게만 열고 그 밖의 주소는 열지 못하는지 실제 Chromium 으로 본다.
import assert from "node:assert/strict";
import test from "node:test";

import { Chromium, CHROMIUM } from "./chromium.ts";
import { readData } from "./data.ts";
import { MockStore } from "./server.ts";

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
