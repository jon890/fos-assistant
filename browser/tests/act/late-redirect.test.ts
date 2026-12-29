// 비서가 시작한 이동의 응답이 늦게 와서 다른 주소로 넘어갈 때에도 시작한 동작의 규칙으로 보는지,
// 끝내 오지 않으면 그 이동을 끊어 같은 탭에서 이어서 쓸 수 있는지, 사람이 연 이동은 언제 끊고 언제 남기는지 실제 Chromium 으로 확인한다.

import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import { test, type TestContext } from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession } from "playwright-core";
import {
  BrowserConnection,
  guardSession,
} from "../../service/server/connection.ts";
import {
  fetchGuard,
  type NavigationRequest,
} from "../../service/act/document-guard.ts";
import { gotoThrough } from "../../service/act/navigation.ts";
import { submittableAddress } from "../../service/page/page-address.ts";
import { pageExpression } from "../../service/page/page-read.ts";
import {
  PaymentWatch,
  PaymentWatches,
} from "../../service/payment/payment-watch.ts";
import { desk, RULES } from "./dialog-desk.ts";
import {
  CARD,
  OTHER,
  paymentShop,
  RESULT,
  SHEET,
  SUBMIT,
} from "../support/payment-shop.ts";
import { type Answer, SHOP, until } from "../support/live-browser.ts";

/** 저장을 누르는 요청의 마감이다. 응답은 누르기가 끝난 뒤에 보내므로 늘 이만큼 걸린다. */
const DEADLINE_MS = 5000;
const live = { skip: !process.env.TEST_CHROMIUM, timeout: 90_000 };
const noWindows = async () => async () => 0;

/** 저장한 양식을 늦게 결제 주소로 본문째 넘기고(307), `/slow` 도 늦게 결제 주소로 넘기는(302) 합성 판매처다. */
async function shop(t: TestContext) {
  const tools = await desk(t);
  const { live: site, button } = tools;
  site.pages.set(
    "/offer",
    `<p>혜택 안내</p>${button("다음", "document.querySelector('p').textContent='눌림'")}
    <form method="post" action="/slow-save"><button>저장</button></form>`,
  );
  site.redirects.set("/slow", { status: 302, location: "/hop" });
  site.redirects.set("/hop", { status: 302, location: "/pay" });
  site.redirects.set("/slow-save", { status: 307, location: "/hop-save" });
  site.redirects.set("/hop-save", { status: 307, location: "/pay" });
  const reached = (path: string) =>
    site.requests.filter((each) => each.endsWith(" " + path)).length;
  let release = () => {};
  /** 비서가 저장을 누른다. 응답을 붙잡아 두어 누르기가 마감으로 먼저 끝난다. */
  const save = async () => {
    release();
    release = site.hold("/slow-save");
    await tools.fresh();
    assert.equal((await tools.go("offer")).answer.ok, true);
    site.requests.length = 0;
    const seen = (await tools.read()).answer;
    const { answer } = await tools.act(
      seen,
      ["저장"],
      {},
      "write",
      DEADLINE_MS,
    );
    assert.equal(reached("/slow-save"), 1, JSON.stringify(answer));
    return seen;
  };
  /** 붙잡아 둔 응답을 보낸다. */
  const respond = () => release();
  /** 늦은 응답을 보낸 뒤에 결제 주소로 가지 않았고 화면이 멈추지 않고 그대로 답하는지 본다. */
  const kept = async () => {
    respond();
    await until(async () => reached("/hop-save") === 1, 10_000, "넘어간 이동");
    await pause(500);
    assert.equal(reached("/pay"), 0, site.requests.join(", "));
    const { answer } = await tools.read();
    assert.equal(answer.result!.page.url, SHOP + "offer");
    // 끊은 뒤에도 같은 탭에서 이어서 쓸 수 있어야 한다
    assert.equal((await tools.go("")).answer.ok, true);
    assert.match(await tools.texts(), /기본 화면/);
  };
  return { ...tools, site, reached, save, respond, kept };
}

test(
  "실제 Chromium 에서 비서가 누른 저장의 응답이 마감보다 늦게 결제 주소로 넘어가도 요청을 보내지 않는다",
  live,
  async (t) => {
    const { save, kept } = await shop(t);
    await save();
    await kept();
  },
);

test(
  "실제 Chromium 에서 응답을 기다리는 사이 비서가 다음 단추를 누르면 앞 이동은 앞 규칙으로 끊고 다음 누르기는 이어서 끝난다",
  live,
  async (t) => {
    const { save, act, read, reached, respond, kept } = await shop(t);
    const seen = await save();
    const pressing = act(seen, ["다음"], {}, "write", 12_000);
    await pause(500);
    respond();
    const next = await pressing;
    assert.equal(next.answer.result?.done, 1, JSON.stringify(next.answer));
    assert.equal(reached("/hop-save"), 1, "앞 이동의 응답이 온 뒤에 끝난다");
    assert.match((await read()).answer.result!.page.text, /눌림/);
    await kept();
  },
);

test(
  "실제 Chromium 에서 응답을 기다리는 동안 비서가 읽기만 해도 결제 주소로 넘어가는 요청을 보내지 않는다",
  live,
  async (t) => {
    const { save, timed, kept } = await shop(t);
    await save();
    // 이동을 기다리는 동안 렌더러가 답하지 않아 읽기는 마감으로 끝난다. 그때 동작의 세션을 떼어도 감시는 남아야 한다
    await timed("screen.read", RULES, { deadline: 700 });
    await kept();
  },
);

test(
  "실제 Chromium 에서 비서의 이동이 응답을 기다리는 동안과 끊긴 뒤에 사람이 연 결제 주소는 리다이렉트까지 막지 않는다",
  live,
  async (t) => {
    const { live: site, save, kept, timed, reached } = await shop(t);
    // 원격 화면의 주소 칸이 보내는 요청이다
    const open = async (path: string) => {
      const before = reached("/pay");
      const { answer } = await timed(
        "screen.navigate",
        { url: SHOP + path, ownedSites: [] },
        { deadline: 10_000, caller: "screen" },
      );
      assert.equal(answer.ok, true, JSON.stringify(answer));
      assert.equal(reached("/pay"), before + 1, site.requests.join(", "));
    };
    for (const path of ["pay", "slow"]) {
      await save();
      await open(path);
    }
    await save();
    await kept();
    await open("slow");
    // 화면 안의 링크와 스크립트로 가는 이동도 같다
    const [{ id }] = await site.tabs();
    await site.inject(id, "location.href='/slow'");
    await until(async () => reached("/pay") === 2, 10_000, "결제 화면 요청");
  },
);

/** 새 탭에 장치를 붙일 세션을 준다. */
async function attach(t: TestContext) {
  const tools = await shop(t);
  const connection = new BrowserConnection(tools.site.cdpPort);
  const tab = await tools.fresh();
  const { page, session } = (await connection.session(tab, t.signal))!;
  return { ...tools, page, session, tab };
}

test(
  "실제 Chromium 에서 다음 장치를 켜는 사이에 온 앞 이동의 리다이렉트도 앞 규칙으로 끊고 다음 장치가 끊은 수에 넣지 않는다",
  live,
  async (t) => {
    const { page, session, site, reached, tab } = await attach(t);
    await page.goto(SHOP + "offer");
    const rule = ({ url }: NavigationRequest) => submittableAddress(url);
    const first = await fetchGuard(session, noWindows, rule);
    const release = site.hold("/slow");
    await site.inject(tab, "location.href='/slow'");
    await until(async () => reached("/slow") === 1);
    assert.equal(first.idle(), false);
    await first.stop();
    release();
    // 창의 문서를 묻는 명령이 이동의 응답 뒤에야 답해, 새 장치는 앞 이동이 끝나야 켜진다
    const next = await fetchGuard(session, noWindows, () => true);
    assert.equal(next.idle(), true, "앞 이동은 다음 장치의 이동이 아니다");
    await until(async () => reached("/hop") === 1);
    await pause(300);
    assert.equal(reached("/pay"), 0);
    assert.deepEqual(await next.stop(), { cut: 0, closed: 0 });
    assert.equal(page.url(), SHOP + "offer");
  },
);

test(
  "실제 Chromium 에서 끼워진 화면의 늦은 리다이렉트도 장치를 끈 뒤와 다음 장치를 켠 동안 모두 앞 규칙으로 끊는다",
  live,
  async (t) => {
    const { page, session, site, reached } = await attach(t);
    site.pages.set("/framed", `<p>본문</p><iframe src="/slow"></iframe>`);
    const rule = ({ url }: NavigationRequest) => submittableAddress(url);
    for (const again of [false, true]) {
      site.requests.length = 0;
      const release = site.hold("/slow");
      const first = await fetchGuard(session, noWindows, rule);
      await page.goto(SHOP + "framed", { waitUntil: "commit" });
      await until(async () => reached("/slow") === 1);
      await first.stop();
      // 끼워진 화면만 기다리는 동안에는 창이 답해 다음 장치를 켤 수 있다
      const next = again
        ? await fetchGuard(session, noWindows, () => true)
        : undefined;
      release();
      await until(async () => reached("/hop") === 1);
      await pause(500);
      assert.equal(reached("/pay"), 0, site.requests.join(", "));
      if (next) assert.deepEqual(await next.stop(), { cut: 0, closed: 0 });
    }
  },
);

test(
  "실제 Chromium 에서 늦은 응답이 카드사 앱 주소이거나 주소가 비어 있으면 그 뒤에 사람이 연 화면을 멈춰 세우지 않는다",
  live,
  async (t) => {
    const { page, session, site, tab, reached } = await attach(t);
    let paused = 0;
    guardSession(session).on("Fetch.requestPaused", () => void paused++);
    for (const location of ["ispmobile://pay?id=1", ""]) {
      site.redirects.set("/slow", { status: 302, location });
      await page.goto(SHOP + "offer");
      site.requests.length = 0;
      const release = site.hold("/slow");
      const guard = await fetchGuard(session, noWindows, () => true);
      await site.inject(tab, "location.href='/slow'");
      await until(async () => reached("/slow") === 1);
      await guard.stop();
      paused = 0;
      release();
      await until(async () => paused === 1, 5000, "늦은 응답");
      await pause(300);
      await page.goto(SHOP + "pay");
      assert.equal(reached("/pay"), 1);
      assert.equal(paused, 1, `가로채기가 남았다(${location})`);
    }
  },
);

/** 실제로 나가는 대신 정한 응답을 늦게 돌려주는 세션이다. https 결제사를 밖으로 나가지 않고 흉내 낸다. */
function answered(session: CDPSession, sent: string[], stops: string[]) {
  const pending = new Map<string, { key: string; url: string }>();
  session.on("Fetch.requestPaused", ({ requestId, request, ...event }) => {
    if (event.responseStatusCode === undefined)
      pending.set(requestId, {
        key: `${request.method} ${request.url}`,
        url: request.url,
      });
  });
  return new Proxy(session, {
    get(target, name) {
      if (name !== "send") return Reflect.get(target, name);
      return async (method: string, params: { requestId: string }) => {
        const each = pending.get(params?.requestId);
        if (!each || method !== "Fetch.continueRequest")
          return target.send(method as "Fetch.enable", params as object);
        pending.delete(params.requestId);
        sent.push(each.key);
        const next = stops[stops.indexOf(each.url) + 1];
        await pause(400);
        return target.send("Fetch.fulfillRequest", {
          requestId: params.requestId,
          responseCode: next ? 303 : 200,
          responseHeaders: next
            ? [{ name: "Location", value: next }]
            : [{ name: "Content-Type", value: "text/html; charset=utf-8" }],
          body: Buffer.from("<p>done</p>").toString("base64"),
        });
      };
    },
  });
}

test(
  "실제 Chromium 에서 승인한 결제 제출은 장치를 끄고 다음 동작의 장치를 켠 뒤에도 카드사와 간편결제 주소를 거쳐 끝까지 간다",
  live,
  async (t) => {
    const { page, session } = await attach(t);
    const stops = [
      "https://shop.example.org/payment/submit",
      "https://card.example.net/checkout/auth",
      "https://pay.example.net/payment/approve",
      "https://shop.example.org/payment/result",
    ];
    await page.route("https://shop.example.org/checkout", (route) =>
      route.fulfill({
        contentType: "text/html; charset=utf-8",
        body: `<form method="post" action="${stops[0]}"><button>결제 확정</button></form>`,
      }),
    );
    await page.goto("https://shop.example.org/checkout");
    await page.unroute("https://shop.example.org/checkout");
    const sent: string[] = [];
    const slow = answered(session, sent, stops);
    const payment = new PaymentWatch(slow, { ownedSites: [] }, stops[0]);
    const guard = await fetchGuard(slow, noWindows, (request) =>
      payment.allowed(request),
    );
    const { frameTree } = await session.send("Page.getFrameTree");
    const { executionContextId } = await session.send(
      "Page.createIsolatedWorld",
      { frameId: frameTree.frame.id, worldName: "fos-read" },
    );
    const { result } = await session.send("Runtime.evaluate", {
      contextId: executionContextId,
      expression: pageExpression(),
      returnByValue: true,
    });
    const raw = result.value;
    const row = raw.elements[0];
    const command = {
      ref: row.ref,
      kind: row.kind,
      label: row.label,
      effect: "payment-confirm",
      payment: { url: raw.url, human: !!row.human_only },
      seen: { document: raw.document, state: "" as const, same: 1 },
    };
    await payment.click(
      guard,
      async () => {
        const box = (await page.getByRole("button").boundingBox())!;
        await page.mouse.click(box.x + 5, box.y + 5);
        await until(async () => sent.length === 1, 5000, "결제 제출");
        return "ok";
      },
      undefined,
      { command, form: row.submits.form },
    );
    await guard.stop();
    const next = await fetchGuard(slow, noWindows, () => false);
    await until(
      async () => page.url() === stops[3],
      10_000,
      () => `결제 결과 화면(${page.url()}, ${sent.join(", ")})`,
    );
    assert.deepEqual(sent, [
      "POST " + stops[0],
      ...stops.slice(1).map((url) => "GET " + url),
    ]);
    assert.deepEqual(await next.stop(), { cut: 0, closed: 0 });
  },
);

/** 결제 확정을 누른 화면이 조금 뒤에 그 양식을 action 으로 보낸다. */
const later = (action: string, ms: number) =>
  `event.preventDefault();setTimeout(()=>{this.action='${action}';this.submit()},${ms})`;
const places = [
  ["최상위 화면", false],
  ["끼운 화면", true],
] as const;

for (const [place, framed] of places)
  test(
    `${place}의 결제 확정 뒤에 나가는 결제 요청은 승인한 주소면 한 번 보내고 다른 주소면 보내지 않는다`,
    { ...live, concurrency: 3 },
    (t) =>
      Promise.all(
        [300, 1200, 3000].map((ms, index) =>
          t.test(`${index + 1}번째 화면`, live, async (t) => {
            const shop = await paymentShop(t);
            await shop.open(framed, shop.pane(later(SUBMIT, ms)));
            const right = await shop.press(framed);
            // 누르기의 답은 결제 요청을 기다리지 않는다
            assert.ok(right.ms < 2500, `${Math.round(right.ms)}ms`);
            await until(async () => shop.sent.includes("GET " + RESULT));
            assert.deepEqual(shop.posts(), ["POST " + SUBMIT]);
            assert.equal(await shop.finish(right.actId), 0);

            await shop.open(framed, shop.pane(later(OTHER, ms)));
            const wrong = await shop.press(framed);
            await pause(ms + 700);
            assert.deepEqual(shop.posts(), ["POST " + SUBMIT]);
            assert.equal(await shop.finish(wrong.actId), 1);
            assert.equal(await shop.finish(wrong.actId), undefined);
          }),
        ),
      ).then(() => {}),
  );

for (const [place, framed] of places)
  test(
    `${place}의 결제 확정 뒤에도 다른 탭과 다른 조작은 그대로 되고, 결제 요청 확인은 이어진다`,
    live,
    async (t) => {
      const shop = await paymentShop(t);
      // 같은 탭의 다른 단추를 누른 뒤에도 승인한 요청은 보낸다
      await shop.open(framed, shop.pane(later(SUBMIT, 2500)));
      await shop.press(framed);
      await shop.press(framed, "다음에", "payment-dismiss");
      assert.deepEqual(shop.posts(), []);
      await until(async () => shop.sent.includes("GET " + RESULT));
      assert.deepEqual(shop.posts(), ["POST " + SUBMIT]);

      // 다른 탭의 화면 열기와 양식은 막지 않는다
      await shop.open(framed, shop.pane(later(OTHER, 2500)));
      const { actId } = await shop.press(framed);
      const other = await shop.tab();
      await shop.open(false, shop.pane(""));
      await other.getByText("결제 확정").click();
      await other.waitForURL(RESULT);
      assert.equal(shop.posts().length, 2);
      await pause(3000);
      assert.deepEqual(shop.posts(), ["POST " + SUBMIT, "POST " + SUBMIT]);
      assert.equal(await shop.finish(actId), 1);
    },
  );

test(
  "결제 확정 뒤에 다음 화면이 열리거나 서버가 결제를 끝내면 그 탭의 요청을 더 막지 않는다",
  live,
  async (t) => {
    const shop = await paymentShop(t);
    const onward = `<form method="post" action="${OTHER}"></form><script>document.forms[0].submit()</script>`;
    for (const [, framed] of places) {
      shop.sent.length = 0;
      shop.pages.set(RESULT, onward);
      // 결제사가 결과를 판매처로 넘기는 화면이다
      await shop.open(framed, shop.pane(""));
      const { actId } = await shop.press(framed);
      await until(async () => shop.posts().length === 2);
      assert.deepEqual(shop.posts(), ["POST " + SUBMIT, "POST " + OTHER]);
      assert.equal(await shop.finish(actId), 0);
      shop.pages.delete(RESULT);

      await shop.open(framed, shop.pane(later(OTHER, 1500)));
      assert.equal(await shop.finish((await shop.press(framed)).actId), 0);
      await until(async () => shop.posts().length === 3);
    }
    // 서버가 보낼 주소를 주지 않았거나 문서를 요청하지 않는 주소여도 답을 늦추지 않는다
    for (const action of ["javascript:void 0", "cardapp://pay"]) {
      await shop.open(true, shop.pane("", action));
      const { ms } = await shop.press(true);
      assert.ok(ms < 2500, `${Math.round(ms)}ms`);
    }
    // 같은 탭에서 연 다음 화면은 앞 결제의 확인을 받지 않는다
    await shop.open(false, shop.pane(later(OTHER, 60_000)));
    await shop.press(false);
    shop.sent.length = 0;
    await shop.open(false, onward);
    await until(async () => shop.posts().length === 1);
    assert.deepEqual(shop.sent.slice(0, 2), ["GET " + SHEET, "POST " + OTHER]);
  },
);

test(
  "결제 확정 뒤에 끼운 화면의 다음 화면이 다른 사이트여도 바깥 화면의 요청을 더 막지 않는다",
  live,
  async (t) => {
    const shop = await paymentShop(t);
    shop.moves.to = CARD;
    const outer = `<form method="post" action="${OTHER}"></form><script>addEventListener('message',()=>document.forms[0].submit())</script>`;
    shop.pages.set(CARD, "<script>parent.postMessage('done','*')</script>");
    await shop.open(true, shop.pane(""), outer);
    const { actId } = await shop.press(true);
    await until(async () => shop.posts().length === 2);
    assert.deepEqual(shop.posts(), ["POST " + SUBMIT, "POST " + OTHER]);
    assert.equal(await shop.finish(actId), 0);
  },
);

test(
  "결제 확정 뒤에 다른 탭의 입력과 같은 탭의 다른 조작이 있어도 결제 요청 확인은 이어진다",
  live,
  async (t) => {
    const shop = await paymentShop(t);
    const { browser } = shop;
    const click = async (
      screen: Awaited<ReturnType<typeof browser.screen>>,
    ) => {
      for (const action of ["down", "up"] as const)
        await screen.send({ type: "mouse", action, x: 0.9, y: 0.9 })(5000);
    };
    // 다른 조작의 장치가 켜져 있는 동안 끊은 요청도 센다
    await shop.open(false, shop.pane(later(OTHER, 1500)));
    const first = await shop.press(false);
    await pause(600);
    await shop.press(false, "다음에", "payment-dismiss");
    await pause(1500);
    assert.deepEqual(shop.posts(), []);
    assert.equal(await shop.finish(first.actId), 1);

    // 하지 못한 조작도 확인을 끝내지 않는다
    await shop.open(false, shop.pane(later(OTHER, 2500)));
    const second = await shop.press(false);
    await shop.press(false, "다음에", "approved", 0);
    const payTab = await shop.tab();
    await payTab.goto(SHEET);
    const screen = await browser.screen();
    await until(
      async () => screen.seen.tabId && screen.seen.tabId !== second.tab,
    );
    await click(screen);
    await pause(2500);
    assert.deepEqual(shop.posts(), []);
    assert.equal(await shop.finish(second.actId), 1);

    // 사람이 누르면 그 화면이 양식을 보낸다
    await shop.open(
      false,
      shop.pane(
        `event.preventDefault();window.addEventListener('mouseup',()=>{this.action='${OTHER}';this.submit()})`,
      ),
    );
    const third = await shop.press(false);
    await screen.shows(third.tab);
    await click(screen);
    await until(async () => shop.posts().length === 1);
    assert.equal(await shop.finish(third.actId), 0);
    await screen.close();
  },
);

const source = {
  command: {
    ref: "e1",
    label: "결제",
    kind: "button",
    seen: { document: "doc", state: "" as const, same: 1 },
  },
  form: "a".repeat(32),
};

function paymentSession() {
  const events = new EventEmitter();
  let name = "";
  const session = Object.assign(events, {
    send: async (op: string, params: { name: string }) => {
      if (op === "Runtime.addBinding") name = params.name;
      return { frameTree: { frame: { id: "top" } }, result: { value: true } };
    },
  }) as unknown as CDPSession;
  return {
    events,
    session,
    original: () =>
      events.emit("Runtime.bindingCalled", { name, payload: "original" }),
  };
}

test("결제 확정을 누르기 직전에 끝내라는 요청이 와도 누르는 동안만 허용하고 후속 조작에서 다시 보내지 않는다", async () => {
  const { session, original } = paymentSession();
  let released = 0;
  const guard = {
    retain: () => {},
    release: () => void released++,
  } as unknown as Awaited<ReturnType<typeof fetchGuard>>;
  const watch = new PaymentWatch(session, { ownedSites: [] }, SUBMIT);
  const post = (url: string) =>
    watch.allowed({
      url,
      method: "POST",
      top: true,
      frameId: "top",
      requestId: url,
    });
  const pressing = watch.click(
    guard,
    async () => {
      assert.equal(post(OTHER), false);
      original();
      assert.equal(post(SUBMIT), true);
      watch.yielding++;
      original();
      assert.equal(post(SUBMIT), false);
      return "ok";
    },
    undefined,
    source,
  );
  watch.end();
  await pressing;
  assert.equal(released, 1);
  assert.equal(watch.refused, 2);
});

test("결제 확정 뒤 다른 조작을 하는 중에도 쓴 승인은 되살아나지 않고 같은 주소의 새 승인은 한 번만 쓴다", async () => {
  const { session, original } = paymentSession();
  const guard = { retain: () => {}, release: () => {} } as unknown as Awaited<
    ReturnType<typeof fetchGuard>
  >;
  const tabs = new PaymentWatches();
  const approve = async (id: string) => {
    const watch = new PaymentWatch(session, { ownedSites: [] }, SUBMIT);
    tabs.add("tab", id, watch, ["tab"]);
    await watch.click(guard, async () => "ok", undefined, {
      ...source,
      form: id.repeat(32),
    });
    return watch;
  };
  const post = {
    method: "POST",
    url: SUBMIT,
    top: true,
    frameId: "top",
    requestId: "first",
  };
  const first = await approve("a");
  original();
  assert.equal(first.allowed(post), true);
  await tabs.during("tab", async () => {
    original();
    assert.equal(first.matches(post), true);
    assert.equal(first.allowed({ ...post, requestId: "again" }), false);
  });
  original();
  const next = await approve("b");
  assert.equal(next.allowed({ ...post, requestId: "old" }), false);
  original();
  assert.equal(next.allowed({ ...post, requestId: "next" }), true);
  original();
  assert.equal(next.allowed({ ...post, requestId: "repeat" }), false);
  assert.equal(tabs.finish("b"), 2);
});

test("끼운 화면을 치운 것은 결제의 끝으로 보지 않고, 다음 화면이 열린 것은 끝으로 본다", async () => {
  const { events, session, original } = paymentSession();
  const guard = { retain: () => {}, release: () => {} } as unknown as Awaited<
    ReturnType<typeof fetchGuard>
  >;
  const watch = new PaymentWatch(session, { ownedSites: [] }, SUBMIT);
  const post = (url: string, frameId: string) =>
    watch.allowed({
      url,
      method: "POST",
      top: frameId === "top",
      frameId,
      requestId: url,
    });
  await watch.click(guard, async () => "ok", "pane", source);
  original();
  assert.equal(post(SUBMIT, "pane"), true);
  events.emit("Page.frameDetached", { frameId: "pane", reason: "remove" });
  assert.equal(post(OTHER, "top"), false);
  events.emit("Page.frameDetached", { frameId: "pane", reason: "swap" });
  assert.equal(post(OTHER, "top"), true);
  assert.equal(events.listenerCount("Page.frameDetached"), 0);
});

/** 응답하지 않는 주소로 간 탭에서 앞 화면을 바로 읽고, 다음 주소를 열어 읽는다. */
async function usable(
  tools: Pick<Awaited<ReturnType<typeof desk>>, "go" | "read" | "texts">,
) {
  const { answer } = await tools.read();
  assert.equal(answer.ok, true, JSON.stringify(answer));
  const next = await tools.go("");
  assert.equal(next.answer.ok, true, JSON.stringify(next.answer));
  assert.match(await tools.texts(), /기본 화면/);
}

test(
  "실제 Chromium 에서 응답하지 않거나 연결되지 않는 주소를 연 뒤에도 같은 탭에서 정상 주소를 열고 읽는다",
  live,
  async (t) => {
    const tools = await desk(t);
    tools.live.hold("/dead");
    for (const [url, caller] of [
      [SHOP + "dead", "tool"],
      [SHOP + "dead", "screen"],
      // 문서용으로 비워 둔 주소라 답하는 서버가 없다. 망이 없는 곳에서는 바로 실패한다
      ["http://192.0.2.1/", "tool"],
    ]) {
      await tools.fresh();
      assert.equal((await tools.go("pay")).answer.ok, true);
      const { answer } = await tools.timed(
        "screen.navigate",
        { url, ownedSites: [] },
        { deadline: 3000, caller },
      );
      assert.match(answer.code!, /^(page_unreachable|navigation_retryable)$/);
      if (url.startsWith(SHOP)) {
        assert.equal(answer.code, "page_unreachable");
        await usable(tools);
      } else {
        assert.equal((await tools.go("")).answer.ok, true);
        assert.match(await tools.texts(), /기본 화면/);
      }
    }
  },
);

test(
  "실제 Chromium 에서 응답을 기다리던 이동의 요청이 취소돼도 같은 탭에서 정상 주소를 열고 읽는다",
  live,
  async (t) => {
    const tools = await desk(t);
    await tools.fresh();
    assert.equal((await tools.go("pay")).answer.ok, true);
    tools.live.hold("/dead");
    const reached = tools.live.requested("/dead");
    const cancel = new AbortController();
    const moving = tools.live.call(
      "screen.navigate",
      { url: SHOP + "dead", ownedSites: [] },
      { deadline: 20_000, signal: cancel.signal },
    );
    const cancelled = assert.rejects(moving, { name: "AbortError" });
    await reached;
    cancel.abort();
    await cancelled;
    await usable(tools);
  },
);

/** 화면의 첫 링크가 가리키는 주소로 가는 단계다. */
async function follow(
  { read, timed }: Pick<Awaited<ReturnType<typeof desk>>, "read" | "timed">,
  href: string,
) {
  const { tabId, page } = (await read()).answer.result!;
  const { ref, label, effect } = page.elements.find((e) =>
    e.effect?.startsWith("link:"),
  )!;
  return timed(
    "screen.act",
    {
      ...RULES,
      actId: crypto.randomUUID(),
      tabId,
      documentUrl: page.url,
      document: page.document,
      steps: [
        {
          action: "goto",
          effect,
          href,
          free: true,
          target: { ref, kind: "link", label, human: false, state: "" },
        },
      ],
    },
    { deadline: 3000 },
  );
}

test(
  "실제 Chromium 에서 응답하지 않는 링크로 간 조작 뒤에도 같은 탭에서 정상 주소를 열고 읽는다",
  live,
  async (t) => {
    const tools = await desk(t);
    await tools.fresh();
    tools.live.hold("/dead");
    tools.live.pages.set("/links", `<a href="/dead">소식</a>`);
    assert.equal((await tools.go("links")).answer.ok, true);
    const { answer } = await follow(tools, SHOP + "dead");
    assert.equal(answer.result?.stopped, "failed", JSON.stringify(answer));
    assert.ok(tools.live.requests.includes("GET /dead"));
    await usable(tools);
  },
);

test(
  "실제 Chromium 에서 떠나기 확인에 멈춘 이동은 끊지 않아, 이동의 기다림이 끝난 뒤에 떠나기를 골라도 그 주소로 간다",
  live,
  async (t) => {
    const tools = await desk(t);
    tools.live.pages.set(
      "/leave",
      `<p>작성 중</p><a href="/">나가기</a><script>addEventListener('beforeunload',(e)=>{e.preventDefault();e.returnValue='x'})</script>`,
    );
    for (const by of ["주소로 가기", "링크로 가는 단계"]) {
      const tab = await tools.fresh();
      assert.equal((await tools.go("leave")).answer.ok, true);
      // 사람이 한 번 다룬 화면만 떠나기를 묻는다
      await tools.live.inject(tab, "0");
      if (by === "주소로 가기") {
        const { answer } = await tools.go("", undefined, 2000);
        assert.equal(answer.code, "dialog_open", JSON.stringify(answer));
      } else {
        const { answer } = await follow(tools, SHOP);
        const kind = answer.result?.dialog?.kind;
        assert.equal(kind, "beforeunload", JSON.stringify(answer));
      }
      await pause(2500);
      await tools.live.answer(tab, true);
      await tools.loaded("기본 화면");
    }
  },
);

test(
  "실제 Chromium 에서 다른 탭의 확인 창에 막힌 이동은 기다림이 마감보다 먼저 끝나도 그 창을 알리고, 창에 답하면 그 주소로 간다",
  live,
  async (t) => {
    const tools = await desk(t);
    const { live: site, ways } = tools;
    const parent = await tools.fresh();
    await tools.go("");
    // 같은 사이트의 창을 연 탭이라 렌더러를 함께 쓴다
    await site.inject(parent, "window.open('/pay')");
    await tools.loaded("주문서");
    site.pages.set("/slow", "<p>느린 상품</p>");
    const release = site.hold("/slow");
    const requested = site.requested("/slow");
    // 이동의 기다림은 10초에 끝나고, 마감 직전의 판단은 12초 뒤다
    const moving = tools.go("slow", undefined, 12_500);
    await requested;
    await site.inject(parent, `setTimeout(()=>${ways.confirm},0)`);
    await site.shown(parent);
    release();
    const { answer } = await moving;
    assert.equal(answer.code, "dialog_open", JSON.stringify(answer));
    await site.answer(parent, true);
    await tools.loaded("느린 상품");
  },
);

/** 원격 화면을 열어 둔 새 탭이다. `/first` 다음에 `/second` 를 연 탐색 기록을 갖는다. */
async function remote(t: TestContext) {
  // 뒤로 가기가 저장해 둔 화면을 되살리지 않고 다시 요청하게 한다
  const tools = await desk(t, ["BackForwardCache"]);
  const { live: site } = tools;
  site.pages.set("/first", "<p>첫 화면</p>");
  site.unstored.add("/first");
  site.pages.set("/second", "<p>둘째 화면</p>");
  site.pages.set("/slow", "<p>느린 화면</p>");
  site.pages.set(
    "/form",
    `<p>작성 중</p><form method="post" action="/saved"><button>저장</button></form>`,
  );
  site.pages.set("/saved", "<p>저장됨</p>");
  const start = async () => {
    const tab = await tools.fresh();
    for (const path of ["first", "second"])
      assert.equal((await tools.go(path)).answer.ok, true);
    const screen = await site.screen();
    t.after(() => screen.close());
    await screen.shows(tab);
    return { tab, screen };
  };
  const reached = (request: string) =>
    site.requests.filter((each) => each === request).length;
  return { ...tools, site, start, reached };
}

/** 사람이 주소로 여는 세 동작과, 응답을 붙잡아 둘 경로, 끊긴 뒤 남는 화면이다. */
const HUMAN = [
  { input: { type: "navigate", url: SHOP + "dead" }, path: "/dead" },
  { input: { type: "reload" }, path: "/second" },
  { input: { type: "back" }, path: "/first" },
] as const;

test(
  "실제 Chromium 에서 사람이 연 주소, 새로고침, 뒤로 가기가 응답하지 않아도 비서가 이어받아 앞 화면을 읽고 다음 주소를 연다",
  live,
  async (t) => {
    const tools = await remote(t);
    const { site, start } = tools;
    for (const { input, path } of HUMAN)
      for (const first of ["읽기", "열기"]) {
        const name = `${input.type} 뒤 ${first}`;
        const { screen } = await start();
        const release = site.hold(path);
        const requested = site.requested(path);
        const result = screen.send(input);
        await requested;
        // 이 확인이 1초 안에 오지 않으면 Control Plane 은 비서의 차례를 시작하지 않는다
        assert.equal(await result(1000), "done", name);
        // 원격 화면을 닫아도 어느 이동을 사람이 열었는지 잊지 않는다
        if (first === "열기") await screen.close();
        if (first === "읽기") {
          const { answer } = await tools.read();
          assert.equal(answer.ok, true, `${name}: ${JSON.stringify(answer)}`);
          assert.equal(answer.result!.page.url, SHOP + "second", name);
          assert.match(answer.result!.page.text, /둘째 화면/, name);
        }
        const next = await tools.go("");
        assert.equal(next.answer.ok, true, `${name}: ${next.answer.code}`);
        assert.match(await tools.texts(), /기본 화면/, name);
        release();
        await screen.close();
      }
  },
);

test(
  "실제 Chromium 에서 비서가 쓰지 않는 동안에는 사람이 연 느린 이동을 끊지 않고, 비서가 읽기 시작해도 잠시 기다려 열린 화면을 읽는다",
  live,
  async (t) => {
    const { site, start, timed, reached, texts } = await remote(t);
    const { screen, tab } = await start();
    const release = site.hold("/slow");
    const requested = site.requested("/slow");
    screen.send({ type: "navigate", url: SHOP + "slow" });
    await requested;
    // 사람이 쥔 동안에도 도는 조회다
    const looks = { caller: "screen", deadline: 700 };
    await timed("screen.tabs", {}, looks);
    await timed("screen.frame", { tabId: tab, ownedSites: [] }, looks);
    await pause(1000);
    const reading = timed("screen.read", RULES, { deadline: 10_000 });
    await pause(1000);
    release();
    const { answer } = await reading;
    if (answer.ok) assert.match(answer.result!.page.text, /느린 화면/);
    // 응답이 온 직후라 문서가 바뀌는 사이를 읽었으면 다시 읽으라고 답한다
    else assert.equal(answer.code, "page_changed");
    assert.match(await texts(), /느린 화면/);
    assert.equal(reached("GET /slow"), 1, "끊고 다시 열지 않았다");
  },
);

test(
  "실제 Chromium 에서 제출이 만든 이동은 비서가 읽거나 다음 주소를 열어도 끊지 않고 기다린다고 알리며, 응답이 오면 그대로 이어진다",
  live,
  async (t) => {
    const tools = await remote(t);
    const { site, start, reached } = tools;
    const press = (tab: string) =>
      site.inject(tab, "document.querySelector('button').click()");
    /** 제출로 이동을 만든다. 끝나면 그 이동이 응답을 기다리고, 돌려준 함수가 응답을 보낸다. */
    const ways: Record<
      string,
      (opened: Awaited<ReturnType<typeof start>>) => Promise<() => void>
    > = {
      "양식 제출": async ({ tab }) => {
        const release = site.hold("/saved");
        await press(tab);
        return release;
      },
      "응답 없는 주소를 기다리는 사이 화면이 스스로 한 제출": async ({
        tab,
        screen,
      }) => {
        const release = site.hold("/saved");
        const requested = site.requested("/dead");
        await site.inject(
          tab,
          "setTimeout(()=>document.querySelector('button').click(),700)",
        );
        screen.send({ type: "navigate", url: SHOP + "dead" });
        await requested;
        return release;
      },
      "제출 결과의 새로고침": async ({ tab, screen }) => {
        await press(tab);
        await tools.loaded("저장됨");
        site.requests.length = 0;
        const release = site.hold("/saved");
        screen.send({ type: "reload" });
        return release;
      },
      "제출의 응답이 GET 으로 넘긴 주소": async ({ tab }) => {
        site.redirects.set("/saved", { status: 303, location: "/result" });
        const release = site.hold("/result");
        const requested = site.requested("/result");
        await press(tab);
        await requested;
        return () => {
          site.redirects.delete("/saved");
          release();
        };
      },
    };
    site.pages.set("/result", "<p>저장됨</p>");
    site.hold("/dead");
    for (const [name, submit] of Object.entries(ways)) {
      const opened = await start();
      assert.equal((await tools.go("form")).answer.ok, true);
      site.requests.length = 0;
      const seen = (await tools.read()).answer;
      const release = await submit(opened);
      await until(async () => reached("POST /saved") === 1, 5000, name);
      for (const next of [
        tools.read,
        () => tools.go("", undefined, 3000),
        // 제출하기 전에 읽은 화면의 단추를 누른다
        () => tools.act(seen, ["저장"], {}, "write", 3000),
      ]) {
        const { answer } = await next();
        assert.equal(
          answer.code,
          "page_waiting",
          `${name}: ${JSON.stringify(answer)}`,
        );
      }
      assert.equal(reached("GET /"), 0, name);
      release();
      await tools.loaded("저장됨");
      assert.equal(reached("POST /saved"), 1, name);
      await opened.screen.close();
    }
  },
);

test(
  "실제 Chromium 에서 사람이 연 주소가 떠나기 확인 창에 멈췄으면 비서가 읽으려 해도 끊지 않고, 떠나기를 고르면 그 주소로 간다",
  live,
  async (t) => {
    const tools = await remote(t);
    const { site, start, reached } = tools;
    const { tab, screen } = await start();
    assert.equal((await tools.go("leave")).answer.ok, true);
    await site.inject(tab, "0");
    screen.send({ type: "navigate", url: SHOP + "slow" });
    await screen.asks();
    const { answer } = await tools.read();
    assert.equal(answer.code, "dialog_open", JSON.stringify(answer));
    assert.equal(reached("GET /slow"), 0);
    screen.send({ type: "dialog", action: "accept" });
    await tools.loaded("느린 화면");
  },
);

/** 떠나기 확인 창을 이보다 오래 띄워 둔다. 이동을 기다리는 상한과 요청을 기다리는 상한이 모두 10초다. */
const LONG_ASK_MS = 10_500;

for (const { input, path } of HUMAN)
  test(
    `실제 Chromium 에서 사람이 떠나기 확인 창을 10초 넘게 두었다가 나가기를 고른 이동(${input.type})은 곧 열리면 끊지 않고, 응답이 없으면 끊는다`,
    live,
    async (t) => {
      const tools = await remote(t);
      const { site, start, reached } = tools;
      site.pages.set("/dead", "<p>늦게 열린 화면</p>");
      const asks = `<script>addEventListener('beforeunload',(e)=>{e.preventDefault();e.returnValue='x'})</script>`;
      site.pages.set("/second", `<p>둘째 화면</p>${asks}`);
      site.unstored.add("/second");
      /** 창에 오래 머문 뒤 나가기를 고른다. 돌려준 함수가 응답을 보낸다. */
      const leave = async () => {
        const { tab, screen } = await start();
        await site.inject(tab, "0");
        const release = site.hold(path);
        site.requests.length = site.dropped.length = 0;
        screen.send(input);
        await screen.asks();
        await pause(LONG_ASK_MS);
        assert.equal(reached("GET " + path), 0);
        const left = site.requested(path);
        screen.send({ type: "dialog", action: "accept" });
        await left;
        return { screen, release };
      };
      const alive = await leave();
      const reading = tools.read();
      await pause(700);
      alive.release();
      await reading;
      await until(async () => (await tools.read()).answer.ok, 5000);
      assert.deepEqual(site.dropped, [], "곧 열릴 이동을 끊지 않았다");
      assert.equal(reached("GET " + path), 1);
      await alive.screen.close();

      const stalled = await leave();
      const { answer } = await tools.read();
      assert.equal(answer.ok, true, JSON.stringify(answer));
      assert.match(answer.result!.page.text, /둘째 화면/);
      assert.deepEqual(site.dropped, ["GET " + path]);
      stalled.release();
      await stalled.screen.close();
    },
  );

for (const { input, path } of [
  { input: { type: "reload" }, path: "/second" },
  { input: { type: "back" }, path: "/first" },
] as const)
  for (const action of ["accept", "dismiss"] as const)
    test(
      `실제 Chromium 에서 응답 없는 주소를 기다리다 누른 이동(${input.type})이 떠나기 확인 창에 멈췄으면 비서가 읽으려 해도 끊지 않고, 사람의 답(${action})대로 이어진다`,
      live,
      async (t) => {
        const tools = await remote(t);
        const { site, start, reached } = tools;
        site.pages.set(
          "/second",
          `<p>둘째 화면</p><script>addEventListener('beforeunload',(e)=>{e.preventDefault();e.returnValue='x'})</script>`,
        );
        site.unstored.add("/second");
        const { tab, screen } = await start();
        await site.inject(tab, "0");
        site.hold("/dead");
        const requested = site.requested("/dead");
        screen.send({ type: "navigate", url: SHOP + "dead" });
        await screen.asks();
        screen.send({ type: "dialog", action: "accept" });
        await requested;
        await until(async () => !screen.seen.dialog);
        site.requests.length = 0;
        screen.send(input);
        await screen.asks();
        // 새 이동을 시작하면 창이 뜨기 전에 Chromium 이 앞 이동을 스스로 취소한다
        await until(async () => site.dropped.includes("GET /dead"));
        const { answer } = await tools.read();
        assert.equal(answer.code, "dialog_open", JSON.stringify(answer));
        assert.equal(reached("GET " + path), 0);
        screen.send({ type: "dialog", action });
        if (action === "accept")
          await until(async () => reached("GET " + path) === 1);
        await until(async () => (await tools.read()).answer.ok);
        assert.match(
          await tools.texts(),
          action === "accept" && input.type === "back"
            ? /첫 화면/
            : /둘째 화면/,
        );
        assert.equal(reached("GET " + path), action === "accept" ? 1 : 0);
        await screen.close();
      },
    );

/** 끊으면 함께 사라지는 앞 화면의 제출이다. 맨 위 이동이 아니라 어디까지 갔는지 비서는 모른다. */
const BESIDE = {
  "같은 사이트를 끼운 화면의 양식": `<iframe src="/form"></iframe>`,
  "다른 사이트를 끼운 화면의 양식": `<iframe src="http://pay.example.net/form"></iframe>`,
  "스크립트가 보낸 요청": `<button onclick="fetch('/saved',{method:'POST',body:'a'})">저장</button>`,
};

for (const [name, body] of Object.entries(BESIDE))
  test(
    `실제 Chromium 에서 앞 화면의 제출(${name})이 응답을 기다리면 사람이나 비서가 연 응답 없는 이동을 끊지 않고, 제출이 끝난 뒤에는 끊는다`,
    live,
    async (t) => {
      const tools = await remote(t);
      const { site, start, reached } = tools;
      site.hold("/dead");
      /** 앞 화면에서 제출한다. 돌려준 함수가 응답을 보낸다. */
      const submit = async (tab: string, name: string) => {
        const release = site.hold("/saved");
        site.requests.length = site.dropped.length = 0;
        // 렌더러가 다른 끼운 화면은 바깥 문서에서 다룰 수 없어 그 화면에 바로 붙는다
        const press = `(()=>{for(const at of [window,...Array.from({length:frames.length},(_,i)=>frames[i])])try{const b=at.document.querySelector('button');if(b){b.click();return true}}catch{}})()`;
        await until(
          async () =>
            (await site.evaluate(tab, press)) === true ||
            (await site
              .frame("/form")
              .then((frame) => frame && site.evaluate(frame, press))) === true,
          5000,
          name + " 단추",
        );
        await until(async () => reached("POST /saved") === 1, 5000, name);
        return release;
      };
      const { tab, screen } = await start();
      site.pages.set("/beside", `<p>앞 화면</p>${body}`);
      assert.equal((await tools.go("beside")).answer.ok, true);
      let release = await submit(tab, name);
      const requested = site.requested("/dead");
      screen.send({ type: "navigate", url: SHOP + "dead" });
      await requested;
      const { answer } = await tools.read();
      assert.equal(answer.code, "page_waiting", `${name}: ${answer.code}`);
      assert.deepEqual(site.dropped, [], name);
      release();
      await until(async () => (await tools.read()).answer.ok, 10_000, name);
      assert.match(await tools.texts(), /앞 화면/, name);
      assert.deepEqual(site.dropped, ["GET /dead"], name);

      // 비서가 연 이동(#2631)도 같은 것을 보고, 제출이 끝난 뒤의 차례가 끊는다
      const next = {
        읽기: async () => (await tools.read()).answer,
        "주소 열기": async () => (await tools.go("", undefined, 3000)).answer,
      };
      for (const [way, then] of Object.entries(next)) {
        const at = `${name}, ${way}`;
        assert.equal((await tools.go("beside")).answer.ok, true, at);
        release = await submit(tab, at);
        const { answer: late } = await tools.go("dead", undefined, 2000);
        // 남긴 이동은 뒤에 열릴 수 있어 접속하지 못한 주소라고 답하지 않는다
        assert.equal(late.code, "page_waiting", at);
        await pause(300);
        assert.deepEqual(site.dropped, [], at);
        release();
        // 제출의 응답이 브라우저에 닿을 때까지만 기다린다
        await pause(500);
        const answer = await then();
        assert.equal(answer.ok, true, `${at}: ${JSON.stringify(answer)}`);
        assert.deepEqual(site.dropped, ["GET /dead"], at);
      }
      await screen.close();
    },
  );

test(
  "실제 Chromium 에서 새 창으로 낸 제출은 비서가 읽거나 다음 주소를 열려 해도 끊기지 않고 이어진다",
  live,
  async (t) => {
    const tools = await remote(t);
    const { site, start, reached } = tools;
    const { tab } = await start();
    site.pages.set(
      "/form",
      `<form method="post" action="/saved" target="_blank"><button>저장</button></form>`,
    );
    assert.equal((await tools.go("form")).answer.ok, true);
    site.requests.length = site.dropped.length = 0;
    const release = site.hold("/saved");
    await site.inject(tab, "document.querySelector('button').click()");
    await until(async () => reached("POST /saved") === 1);
    const { answer } = await tools.read();
    assert.equal(answer.ok, false, JSON.stringify(answer));
    assert.deepEqual(site.dropped, []);
    release();
    await tools.loaded("저장됨");
    assert.equal(reached("POST /saved"), 1);
  },
);

test(
  "실제 Chromium 에서 응답 없는 이동을 끊었거나 떠나기를 취소한 뒤 누른 단추가 화면을 멈추면 하지 않았다고 답하지 않는다",
  live,
  async (t) => {
    const tools = await remote(t);
    const { site, start, reached } = tools;
    site.hold("/dead");
    // 주문의 응답이 올 때까지 렌더러가 답하지 않는다
    const stuck = `const x=new XMLHttpRequest();x.open('POST','/order',false);x.send()`;
    const leave = `<script>addEventListener('beforeunload',(e)=>{e.preventDefault();e.returnValue='x'})</script>`;
    const unsure = (answer: Answer, name: string) => {
      assert.notEqual(answer.code, "page_waiting", name);
      assert.ok(
        answer.code === "timeout" || answer.result?.stopped === "failed",
        `${name}: ${JSON.stringify(answer)}`,
      );
    };
    for (const name of ["끊은 뒤", "떠나기를 취소한 뒤"]) {
      const { tab, screen } = await start();
      site.pages.set(
        "/checkout",
        `<p>주문서</p><button onclick="${stuck}">담기</button>${name === "끊은 뒤" ? "" : leave}`,
      );
      assert.equal((await tools.go("checkout")).answer.ok, true);
      await site.inject(tab, "0");
      const requested = site.requested("/dead");
      requested.catch(() => {});
      screen.send({ type: "navigate", url: SHOP + "dead" });
      if (name === "끊은 뒤") await requested;
      else {
        await screen.asks();
        screen.send({ type: "dialog", action: "dismiss" });
        await until(async () => !screen.seen.dialog);
      }
      const { answer: seen } = await tools.read();
      assert.equal(seen.ok, true, `${name}: ${JSON.stringify(seen)}`);
      site.requests.length = 0;
      const release = site.hold("/order");
      const { answer } = await tools.act(seen, ["담기"], {}, "write", 3000);
      unsure(answer, name);
      assert.equal(reached("POST /order"), 1, name);
      release();
      await until(async () => (await tools.read()).answer.ok, 10_000, name);
      await screen.close();
    }
  },
);

test(
  "실제 Chromium 에서 주소를 여는 동안 앞 화면이 낸 양식의 화면이 먼저 열려도, 양식과 주소를 다시 보내지 않고 요청한 주소를 연다",
  live,
  async (t) => {
    const { page, session, site } = await attach(t);
    // 응답은 왔지만 떠나는 화면이 바빠 아직 바뀌지 못한 때에 다른 주소를 연다
    site.pages.set(
      "/form",
      `<form method="post" action="/sent"><button>보내기</button></form><script>setTimeout(()=>{document.forms[0].submit();setTimeout(()=>{const end=Date.now()+1500;while(Date.now()<end);},20)},300)</script>`,
    );
    site.pages.set("/sent", "<p>보냈습니다</p>");
    site.delays.set("/sent", 200);
    site.pages.set("/wanted", "<p>찾던 화면</p>");
    await page.goto(SHOP + "form");
    await until(async () => site.requests.includes("POST /sent"));
    await pause(500);
    const opened: string[] = [];
    page.on("framenavigated", (frame) => opened.push(frame.url()));
    const { signal } = new AbortController();
    const response = await gotoThrough(
      page,
      SHOP + "wanted",
      { waitUntil: "commit", timeout: 10_000, signal },
      () => false,
    );
    assert.equal(response?.url(), SHOP + "wanted");
    assert.deepEqual(opened, [SHOP + "sent", SHOP + "wanted"]);
    const sent = site.requests.filter((each) => /sent|wanted/.test(each));
    assert.deepEqual(sent, ["POST /sent", "GET /wanted"]);
    await session.detach();
  },
);

test(
  "실제 Chromium 에서 파일을 받는 주소는 다시 열지 않고, 접속하지 못했다가 아니라 이동이 취소됐다고 알린다",
  live,
  async (t) => {
    const { live: site, go, texts, fresh } = await desk(t);
    await fresh();
    assert.equal((await go("")).answer.ok, true);
    site.attachments.set("/statement", {
      name: "명세서.txt",
      body: Buffer.from("합성 파일"),
    });
    const { answer } = await go("statement");
    assert.equal(answer.code, "navigation_canceled", JSON.stringify(answer));
    assert.match(await texts(), /기본 화면/);
    const asked = site.requests.filter((each) => each.endsWith("/statement"));
    assert.deepEqual(asked, ["GET /statement"]);
  },
);

test(
  "실제 Chromium 에서 여는 주소가 몇 번을 넘어간 뒤에 막히든, 이동이 취소됐다고 답하지 않고 막힌 주소를 요청하지 않는다",
  live,
  async (t) => {
    const { site, timed, fresh, reached } = await shop(t);
    const location = "http://owned.example.net/pay";
    site.redirects.set("/once", { status: 302, location });
    site.redirects.set("/hop", { status: 302, location });
    const ownedSites = [{ host: "owned.example.net", connectorId: "tester" }];
    for (const path of ["once", "slow"]) {
      await fresh();
      const { answer } = await timed(
        "screen.navigate",
        { ...RULES, url: SHOP + path, ownedSites },
        { caller: "tool" },
      );
      assert.equal(answer.code, "page_unreachable", path);
    }
    assert.equal(reached("/hop"), 1);
    assert.equal(reached("/pay"), 0, site.requests.join(", "));
  },
);
