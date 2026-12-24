// 비서가 시작한 이동의 응답이 늦게 와서 다른 주소로 넘어갈 때에도 시작한 동작의 규칙으로 보는지 실제 Chromium 으로 확인한다.

import assert from "node:assert/strict";
import { test, type TestContext } from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import type { CDPSession } from "playwright-core";
import { type ElementCommand, playwrightDriver } from "../service/acts.ts";
import { BrowserConnection } from "../service/connection.ts";
import { fetchGuard, type NavigationRequest } from "../service/entry.ts";
import { submittableAddress } from "../service/page-read.ts";
import { paymentNavigation } from "../service/payment-navigation.ts";
import { screenRows } from "../service/targets.ts";
import { desk, RULES } from "./dialog-desk.ts";
import { SHOP, until } from "./live-browser.ts";

/** 이동의 응답이 오기까지 걸리는 시간이다. 누르기의 마감보다 길다. */
const SLOW_MS = 3500;
const DEADLINE_MS = 2000;
const live = { skip: !process.env.TEST_CHROMIUM, timeout: 60_000 };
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
  for (const path of ["/slow", "/slow-save"]) site.delays.set(path, SLOW_MS);
  site.redirects.set("/slow", { status: 302, location: "/hop" });
  site.redirects.set("/hop", { status: 302, location: "/pay" });
  site.redirects.set("/slow-save", { status: 307, location: "/hop-save" });
  site.redirects.set("/hop-save", { status: 307, location: "/pay" });
  const reached = (path: string) =>
    site.requests.filter((each) => each.endsWith(" " + path)).length;
  /** 비서가 저장을 누른다. 응답이 오기 전에 누르기가 마감으로 끝난다. */
  const save = async () => {
    await tools.fresh();
    assert.equal((await tools.go("offer")).answer.ok, true);
    site.requests.length = 0;
    const seen = (await tools.read()).answer;
    const { answer, ms } = await tools.act(
      seen,
      ["저장"],
      {},
      "write",
      DEADLINE_MS,
    );
    assert.equal(reached("/slow-save"), 1, JSON.stringify(answer));
    assert.equal(reached("/hop-save"), 0, "누르기가 응답보다 먼저 끝난다");
    assert.ok(ms < SLOW_MS);
    return seen;
  };
  /** 늦은 응답이 지난 뒤에 결제 주소로 가지 않았고 화면이 멈추지 않고 그대로 답하는지 본다. */
  const kept = async () => {
    await until(async () => reached("/hop-save") === 1, 10_000, "넘어간 이동");
    await pause(500);
    assert.equal(reached("/pay"), 0, site.requests.join(", "));
    const { answer } = await tools.read();
    assert.equal(answer.result!.page.url, SHOP + "offer");
    // 끊은 뒤에도 같은 탭에서 이어서 쓸 수 있어야 한다
    assert.equal((await tools.go("")).answer.ok, true);
    assert.match(await tools.texts(), /기본 화면/);
  };
  return { ...tools, site, reached, save, kept };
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
    const { save, act, read, reached, kept } = await shop(t);
    const seen = await save();
    const next = await act(seen, ["다음"], {}, "write", 12_000);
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
    await site.inject(tab, "location.href='/slow'");
    await until(async () => reached("/slow") === 1);
    assert.equal(first.idle(), false);
    await first.stop();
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
    const payment = paymentNavigation(slow, { ownedSites: [] });
    const guard = await fetchGuard(slow, noWindows, payment.allowed);
    const raw = await playwrightDriver(page, session, "unused").read();
    const [row] = screenRows(raw, () => true);
    const command: ElementCommand = {
      ref: row.ref,
      kind: row.kind,
      label: row.label,
      effect: "payment-confirm",
      payment: { url: String(raw.url), human: row.human },
      seen: { document: String(raw.document), state: row.state, same: 1 },
    };
    await payment.click(command, async () => {
      const box = (await page.getByRole("button").boundingBox())!;
      await page.mouse.click(box.x + 5, box.y + 5);
      await until(async () => sent.length === 1, 5000, "결제 제출");
    });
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
