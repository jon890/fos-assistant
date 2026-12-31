// 문서를 여는 제출만 남은 조작 시간까지 기다리는지 대역으로 확인한다.
import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import { syncBuiltinESMExports } from "node:module";
import { setImmediate as turn } from "node:timers/promises";
import test, { type TestContext } from "node:test";
import type { CDPSession } from "playwright-core";
import type { ElementCommand } from "../../service/act/acts.ts";
import { paymentNavigation } from "../../service/payment/payment-navigation.ts";

const command: ElementCommand = {
  ref: "button",
  kind: "button",
  label: "결제 확정",
  seen: { document: "document", state: "", same: 1 },
};
const framed = { command, frameId: "CHILD" };
const HTTP = "https://shop.example.org/submit";
function clock(t: TestContext) {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  syncBuiltinESMExports();
  t.after(() => {
    t.mock.timers.reset();
    syncBuiltinESMExports();
  });
}
function fixture() {
  const emitter = new EventEmitter();
  let binding: string;
  const session = Object.assign(emitter, {
    async send(method: string, params?: { name?: string }) {
      if (method === "Page.getFrameTree")
        return { frameTree: { frame: { id: "TOP" } } };
      if (method === "Page.createIsolatedWorld")
        return { executionContextId: 42 };
      if (method === "Runtime.addBinding") binding = params!.name!;
      return {};
    },
  }) as unknown as CDPSession;
  const submit = (payload: string) =>
    emitter.emit("Runtime.bindingCalled", {
      name: binding,
      executionContextId: 42,
      payload,
    });
  const payment = paymentNavigation(session, { ownedSites: [] });
  let clicks = 0;
  let result: string | undefined;
  const begin = async (
    destination?: string,
    left = 15_000,
    outcome = "ok",
    frame = true,
  ) => {
    const done = payment
      .click(
        command,
        async () => {
          clicks++;
          if (destination !== undefined) submit(destination);
          return outcome;
        },
        frame ? framed : undefined,
        () => left,
      )
      .then((value) => {
        result = value;
      });
    await turn();
    return { done };
  };
  return { submit, payment, begin, clicks: () => clicks, result: () => result };
}

for (const destination of [
  "javascript:void(0)",
  "app-pay://confirm",
  undefined,
]) {
  test(`비 문서 제출(${destination})은 1초 뒤 누르기 결과를 그대로 돌려준다`, async (t) => {
    clock(t);
    const f = fixture();
    const { done } = await f.begin(destination);
    t.mock.timers.tick(999);
    await turn();
    assert.equal(f.result(), undefined);
    t.mock.timers.tick(1);
    await turn();
    assert.equal(f.result(), "ok");
    await done;
    assert.equal(f.clicks(), 1);
    assert.equal(
      f.payment.allowed({
        requestId: "late",
        top: false,
        frameId: "CHILD",
        method: "POST",
        url: HTTP,
      }),
      false,
    );
  });
}

test("관측 중 늦게 받은 앱 주소도 추가로 기다리지 않는다", async (t) => {
  clock(t);
  const f = fixture();
  const { done } = await f.begin();
  t.mock.timers.tick(500);
  f.submit("app-pay://confirm");
  t.mock.timers.tick(500);
  await turn();
  assert.equal(f.result(), "ok");
  await done;
  assert.equal(f.clicks(), 1);
});

test("남은 조작 시간이 1초보다 짧으면 그 시간만 기다린다", async (t) => {
  clock(t);
  const f = fixture();
  const { done } = await f.begin("javascript:void(0)", 200);
  t.mock.timers.tick(199);
  await turn();
  assert.equal(f.result(), undefined);
  t.mock.timers.tick(1);
  await turn();
  assert.equal(f.result(), "ok");
  await done;
});

for (const destination of [HTTP, "http://shop.example.org/submit"]) {
  test(`문서 제출(${destination})에는 기존 조작 시간을 그대로 쓴다`, async (t) => {
    clock(t);
    const f = fixture();
    const { done } = await f.begin(destination);
    t.mock.timers.tick(1000);
    await turn();
    assert.equal(f.result(), undefined);
    t.mock.timers.tick(14_000);
    await turn();
    assert.equal(f.result(), "ok");
    await done;
    assert.equal(f.clicks(), 1);
  });
}

test("관측 중 받은 HTTPS 목적지는 문서 요청까지 기다리고 정확한 POST만 허용한다", async (t) => {
  clock(t);
  const f = fixture();
  const { done } = await f.begin();
  t.mock.timers.tick(500);
  f.submit(HTTP);
  t.mock.timers.tick(500);
  await turn();
  const post = {
    requestId: "1",
    top: false,
    method: "POST",
    url: HTTP,
    frameId: "CHILD",
  };
  assert.equal(f.payment.allowed({ ...post, frameId: "OTHER" }), false);
  await turn();
  assert.equal(f.result(), undefined);
  assert.equal(f.payment.allowed(post), true);
  await done;
  assert.equal(f.result(), "ok");
  assert.equal(f.clicks(), 1);
  assert.equal(f.payment.allowed(post), false);
  assert.equal(
    f.payment.allowed({
      ...post,
      requestId: "2",
      method: "GET",
      redirectedRequestId: "1",
    }),
    true,
  );
});

test("최상위 화면과 실패한 누르기는 대기 없이 기존 결과를 돌려준다", async (t) => {
  clock(t);
  const f = fixture();
  await (
    await f.begin(HTTP, 15_000, "ok", false)
  ).done;
  assert.equal(f.result(), "ok");
  await (
    await f.begin(HTTP, 15_000, "stale")
  ).done;
  assert.equal(f.result(), "stale");
  assert.equal(f.clicks(), 2);
});
