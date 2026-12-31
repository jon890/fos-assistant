import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import test from "node:test";
import { orderLookup } from "../../service/server/order-lookup.ts";
import { type Result, SHOP } from "../support/live-browser.ts";
import { desk, RULES } from "./dialog-desk.ts";

// Control Plane의 PageReadScript.screen이 전송하는 주문서 지문이다.
function fingerprint(page: Result["page"]) {
  return createHash("sha256")
    .update(page.url + "\n" + page.document)
    .digest("hex");
}

test("주문서와 새 창이 같거나 내역의 출처가 다르거나 지켜야 하는 창이면 조회를 거절한다", () => {
  const pair = {
    sheet: "parent",
    popup: "child",
    sheetUrl: SHOP + "checkout",
    document: "doc",
  };
  const request = { ...RULES, orderLookup: pair, ordersUrl: SHOP + "orders" };
  for (const change of [
    { orderLookup: { ...pair, popup: pair.sheet } },
    { ordersUrl: "https://elsewhere.example.org/orders" },
    { ordersUrl: pair.sheetUrl },
    { excludedTabIds: ["child"] },
    { excludedTabIds: ["parent"] },
    { url: SHOP + "orders" },
  ]) {
    assert.throws(() => orderLookup({ ...request, ...change }));
  }
});

test(
  "내역 조회는 제출 당시 원래 문서에서만 한 번 하고, 늦은 안내를 표시할 새 창은 현재 화면으로 남긴다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 60000 },
  async (t) => {
    const { live, go, read, loaded } = await desk(t);
    live.pages.set(
      "/checkout",
      '<p>원래 주문서</p><a href="/orders">주문 내역</a>',
    );
    live.pages.set(
      "/pending",
      `<p>처리 중</p><script>window.channel=new BroadcastChannel('orders');channel.onmessage=e=>{if(e.data==='listed') document.querySelector('p').textContent='인증 안내'}</script>`,
    );
    live.pages.set(
      "/orders",
      `<p>주문 내역</p><script>new BroadcastChannel("orders").postMessage("listed")</script>`,
    );
    await go("checkout");
    const previous = (await read()).answer.result!;
    live.pages.set(
      "/checkout",
      '<p>다시 연 주문서</p><a href="/orders">주문 내역</a>',
    );
    await live.inject(previous.tabId, "location.reload()");
    await loaded("다시 연 주문서", previous.tabId);
    const parent = (await read()).answer.result!;
    assert.equal(parent.page.url, previous.page.url);
    assert.notEqual(parent.page.document, previous.page.document);
    await live.inject(parent.tabId, `window.open('/pending','payment')`);
    await loaded("처리 중");
    const child = (await read()).answer.result!;
    assert.notEqual(child.tabId, parent.tabId);
    const pair = {
      sheet: parent.tabId,
      popup: child.tabId,
      sheetUrl: parent.page.url,
      document: fingerprint(parent.page),
    };
    const lookup = (change: object = {}) =>
      live.call("screen.navigate", {
        ...RULES,
        closeAlerts: false,
        orderLookup: { ...pair, ...change },
        ordersUrl: SHOP + "orders",
      });
    for (const change of [
      { sheet: "lost" },
      { popup: "replaced" },
      { document: fingerprint(previous.page) },
      { document: parent.page.document },
    ]) {
      assert.equal((await lookup(change)).ok, false);
      assert.equal((await read()).answer.result!.tabId, child.tabId);
    }
    const unknown = await live.call("screen.navigate", {
      ...RULES,
      closeAlerts: false,
      orderLookup: pair,
      ordersUrl: SHOP + "unlisted",
    });
    assert.equal(unknown.ok, false);
    assert.equal((await read()).answer.result!.tabId, child.tabId);
    const orders = await lookup();
    assert.equal(orders.ok, true, orders.code);
    assert.equal(orders.result!.tabId, parent.tabId);
    assert.match(orders.result!.page.text, /주문 내역/);
    await loaded("인증 안내", child.tabId);
    assert.equal((await lookup()).ok, false);
    assert.equal((await read()).answer.result!.tabId, child.tabId);
  },
);
