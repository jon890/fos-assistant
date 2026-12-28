// 조작하는 동안 규칙에 맞지 않는 문서 이동을 끊고 새 창을 닫는지 대역으로 확인한다.

import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import { mkdtempSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import type { CDPSession } from "playwright-core";
import type { BrowserConnection } from "../../service/server/connection.ts";
import {
  type DocumentRequest,
  fetchGuard,
} from "../../service/act/document-guard.ts";
import type { CdpHttp } from "../../service/server/operations.ts";
import type { ApartFrames } from "../../service/act/apart-frames.ts";
import {
  FollowedFrames,
  type Judge,
  KeptFrames,
} from "../../service/act/followed-frames.ts";
import { BrowserWindows } from "../../service/server/windows.ts";

const SITE = "gov.example.org";
const AUTHORIZE =
  "https://www.gov.example.org/oauth?client_id=probe&response_type=code";
/** CDP 세션의 대역이다. 보낸 명령을 적고 사건을 흘려 준다. */
function fakeSession(fail: string[] = []) {
  const sent: string[] = [];
  const emitter = new EventEmitter();
  const session = {
    send: async (method: string, params?: Record<string, unknown>) => {
      if (fail.includes(method)) throw new Error(method);
      if (method === "Page.getFrameTree")
        return { frameTree: { frame: { id: "TOP" } } };
      const [pattern] = (params?.patterns ?? []) as { urlPattern: string }[];
      const detail = params?.requestId ?? pattern?.urlPattern;
      sent.push(detail ? `${method} ${detail}` : method);
      return {};
    },
    on: (name: string, listener: (event: unknown) => void) =>
      void emitter.on(name, listener),
    off: (name: string, listener: (event: unknown) => void) =>
      void emitter.off(name, listener),
  };
  const paused = (event: object) =>
    emitter.emit("Fetch.requestPaused", { frameId: "TOP", ...event });
  return { session: session as unknown as CDPSession, sent, paused, emitter };
}
const sameSite = (request: DocumentRequest) =>
  !request.url.includes("client_id=") &&
  !request.body?.includes("client_id=") &&
  (!request.top || new URL(request.url).hostname.endsWith(SITE));
const TURN = [{ name: "Location", value: "/next" }];
const noWindows = async () => async () => 0;

test("문서 요청을 멈춰 세워 승인 주소와 다른 사이트로 가는 이동은 끊고 같은 사이트는 보낸다", async () => {
  const { session, sent, paused } = fakeSession();
  const guard = await fetchGuard(session, noWindows, sameSite);
  assert.deepEqual(sent, ["Fetch.enable *"]);
  paused({ requestId: "1", request: { url: AUTHORIZE } });
  paused({
    requestId: "2",
    request: { url: "https://accounts.other.example.com/login" },
  });
  paused({
    requestId: "3",
    request: { url: "https://www.gov.example.org/simple" },
  });
  // 끼워진 화면의 요청이다
  paused({
    requestId: "4",
    frameId: "CHILD",
    request: { url: "https://cdn.other.example.com/frame" },
  });
  paused({ requestId: "5", frameId: "CHILD", request: { url: AUTHORIZE } });
  // 승인 인자를 본문에 넣은 양식 제출이다
  paused({
    requestId: "6",
    request: {
      url: "https://www.gov.example.org/oauth/authorize",
      postData: "client_id=probe&response_type=code",
    },
  });
  assert.deepEqual(sent.slice(1), [
    "Fetch.failRequest 1",
    "Fetch.failRequest 2",
    "Fetch.continueRequest 3",
    "Fetch.continueRequest 4",
    "Fetch.failRequest 5",
    "Fetch.failRequest 6",
  ]);
  assert.deepEqual(await guard.stop(), { cut: 4, closed: 0 });
  assert.equal(sent.at(-1), "Fetch.enable fos-none:");
});

test("장치를 끄기 직전에 시작해 끈 뒤에 멈췄다고 알려 온 요청에도 한 번만 답해 끼운 화면이 멈춘 채 남지 않는다", async () => {
  const { session, sent, paused, emitter } = fakeSession();
  await (await fetchGuard(session, noWindows, sameSite)).stop();
  const frame = { url: "https://cdn.other.example.com/frame" };
  paused({ requestId: "1", frameId: "CHILD", request: frame });
  paused({ requestId: "2", frameId: "CHILD", request: { url: AUTHORIZE } });
  assert.deepEqual(sent.slice(-2), [
    "Fetch.continueRequest 1",
    "Fetch.failRequest 2",
  ]);
  // 같은 세션의 다음 장치가 이어받아 앞 장치와 함께 답하지 않는다
  const next = await fetchGuard(session, noWindows, () => true);
  paused({ requestId: "3", frameId: "CHILD", request: { url: AUTHORIZE } });
  assert.deepEqual(
    sent.filter((each) => each.endsWith(" 3")),
    ["Fetch.continueRequest 3"],
  );
  await next.stop();
  assert.equal(emitter.listenerCount("Fetch.requestPaused"), 1);
  assert.ok(!sent.includes("Fetch.disable"));
});

test("장치를 끈 뒤에 온 리다이렉트는 다음 요청이 멈출 때까지만 다시 멈춰 세워 켤 때의 규칙으로 보고, 그 사이 다른 요청은 그대로 보낸다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const { session, sent, paused } = fakeSession();
  const hop = { url: "https://www.gov.example.org/hop" };
  const guard = await fetchGuard(session, noWindows, sameSite);
  paused({ requestId: "1", request: hop });
  await guard.stop();
  t.mock.timers.tick(1000);
  sent.length = 0;
  paused({
    requestId: "1",
    request: hop,
    responseStatusCode: 302,
    responseHeaders: TURN,
  });
  // 사람이 연 화면이다
  paused({ requestId: "9", request: { url: AUTHORIZE } });
  paused({ requestId: "2", redirectedRequestId: "1", request: hop });
  assert.deepEqual(sent, [
    "Fetch.enable *",
    "Fetch.continueRequest 1",
    "Fetch.continueRequest 9",
    "Fetch.enable fos-none:",
    "Fetch.continueRequest 2",
  ]);
  // 다음 장치가 켜져 있어도 앞 이동은 앞 규칙으로 보고 다음 장치의 셈에 넣지 않는다
  const next = await fetchGuard(session, noWindows, () => true);
  paused({
    requestId: "2",
    request: hop,
    responseStatusCode: 302,
    responseHeaders: TURN,
  });
  paused({
    requestId: "3",
    redirectedRequestId: "2",
    request: { url: AUTHORIZE },
  });
  assert.equal(sent.at(-1), "Fetch.failRequest 3");
  assert.equal(next.idle(), true);
  assert.deepEqual(await next.stop(), { cut: 0, closed: 0 });
});

test("리다이렉트를 기다리는 채로 장치를 꺼도 끄기 직전에 시작한 비서의 요청은 규칙으로 보고, 그 뒤에 사람이 연 화면은 그대로 보낸다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const { session, sent, paused } = fakeSession();
  const hop = { url: "https://www.gov.example.org/hop" };
  const guard = await fetchGuard(session, noWindows, sameSite);
  paused({ requestId: "1", request: hop });
  // 막혀서 다음 요청이 오지 않는 리다이렉트다
  paused({
    requestId: "1",
    request: hop,
    responseStatusCode: 302,
    responseHeaders: TURN,
  });
  await guard.stop();
  t.mock.timers.tick(999);
  paused({ requestId: "2", request: { url: AUTHORIZE } });
  assert.equal(sent.at(-1), "Fetch.failRequest 2");
  t.mock.timers.tick(1);
  paused({ requestId: "3", request: { url: AUTHORIZE } });
  assert.equal(sent.at(-1), "Fetch.continueRequest 3");
  // 다음 장치를 켜면 다시 규칙으로 본다. 앞 장치가 끌 때 센 시간은 새 장치에 영향을 주지 않는다
  const next = await fetchGuard(session, noWindows, sameSite);
  await next.stop();
  t.mock.timers.tick(500);
  const last = await fetchGuard(session, noWindows, sameSite);
  t.mock.timers.tick(5000);
  paused({ requestId: "4", request: { url: AUTHORIZE } });
  assert.equal(sent.at(-1), "Fetch.failRequest 4");
  await last.stop();
});

test("리다이렉트를 기다리느라 다시 멈춰 세운 적이 없으면 장치를 끄고 한참 뒤에 알려 온 요청도 비서의 규칙으로 끊는다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const { session, sent, paused } = fakeSession();
  const hop = { url: "https://www.gov.example.org/hop" };
  // 앞 장치가 다시 멈춰 세웠던 것은 다음 장치에 남지 않는다
  const first = await fetchGuard(session, noWindows, sameSite);
  paused({ requestId: "1", request: hop });
  await first.stop();
  paused({
    requestId: "1",
    request: hop,
    responseStatusCode: 302,
    responseHeaders: TURN,
  });
  paused({ requestId: "2", redirectedRequestId: "1", request: hop });
  await (await fetchGuard(session, noWindows, sameSite)).stop();
  // Chromium 이 멈췄다가 끄기 직전에 시작한 요청을 늦게 알린다
  t.mock.timers.tick(60_000);
  paused({ requestId: "3", request: { url: AUTHORIZE } });
  assert.equal(sent.at(-1), "Fetch.failRequest 3");
});

test("리다이렉트의 다음 요청을 받고 그만 멈춰 세우라고 보낸 직후에 멈춘 사람의 요청을 비서의 규칙으로 끊지 않는다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  for (const arrives of [true, false]) {
    const { session, sent, paused } = fakeSession();
    const hop = { url: "https://www.gov.example.org/hop" };
    const guard = await fetchGuard(session, noWindows, sameSite);
    paused({ requestId: "1", request: hop });
    await guard.stop();
    t.mock.timers.tick(1000);
    paused({
      requestId: "1",
      request: hop,
      responseStatusCode: 302,
      responseHeaders: TURN,
    });
    await new Promise((done) => setImmediate(done));
    if (arrives)
      paused({ requestId: "2", redirectedRequestId: "1", request: hop });
    else t.mock.timers.tick(5000);
    assert.ok(sent.includes("Fetch.enable fos-none:"));
    paused({ requestId: "9", request: { url: AUTHORIZE } });
    assert.equal(sent.at(-1), "Fetch.continueRequest 9");
  }
});

test("늦은 리다이렉트의 다음 요청은 Chromium 이 답한 뒤부터 5초를 기다리고, 명령이 실패해도 기다림을 끝낸다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const flush = () => new Promise((done) => setImmediate(done));
  for (const fails of [false, true]) {
    const { session, sent, paused } = fakeSession();
    const request = { url: "https://www.gov.example.org/hop" };
    const guard = await fetchGuard(session, noWindows, sameSite);
    paused({ requestId: "1", request });
    await guard.stop();
    sent.length = 0;
    // Chromium 이 멈춰 리다이렉트를 보내라는 명령에 답하지 않는다
    const reply = Promise.withResolvers<void>();
    const send = session.send.bind(session);
    session.send = ((method: "Fetch.enable", params: undefined) => {
      void send(method, params);
      return String(method) === "Fetch.continueRequest"
        ? reply.promise
        : Promise.resolve();
    }) as unknown as typeof session.send;
    paused({
      requestId: "1",
      request,
      responseStatusCode: 302,
      responseHeaders: TURN,
    });
    const waiting = ["Fetch.enable *", "Fetch.continueRequest 1"];
    t.mock.timers.tick(60_000);
    await flush();
    assert.deepEqual(sent, waiting, "답이 오기 전에는 그만두지 않는다");
    // 탭이 닫히면 Playwright 가 기다리던 명령을 실패로 끝낸다
    if (fails) reply.reject(new Error("Target closed"));
    else reply.resolve();
    await flush();
    t.mock.timers.tick(4999);
    assert.deepEqual(sent, waiting);
    t.mock.timers.tick(1);
    assert.deepEqual(sent, [...waiting, "Fetch.enable fos-none:"]);
  }
});

test("다음 문서 요청이 오지 않는 리다이렉트는 이동이 끝난 것으로 보고 다시 멈춰 세우지 않는다", async () => {
  const { session, sent, paused } = fakeSession();
  const guard = await fetchGuard(session, noWindows, sameSite);
  const request = { url: "https://www.gov.example.org/hop" };
  const values = ["ispmobile://pay?id=1", "intent://pay#Intent;end", "", null];
  for (const [index] of values.entries())
    paused({ requestId: String(index), request });
  await guard.stop();
  sent.length = 0;
  for (const [index, value] of values.entries())
    paused({
      requestId: String(index),
      request,
      responseStatusCode: 302,
      responseHeaders: value === null ? [] : [{ name: "location", value }],
    });
  assert.deepEqual(
    sent,
    values.map((_, index) => `Fetch.continueRequest ${index}`),
  );
  assert.equal(guard.idle(), true);
});

test("같은 사이트로 시작한 이동이 리다이렉트로 승인 주소에 가면 그 단계에서 끊고, 리다이렉트 사이에는 이동 중으로 본다", async () => {
  const { session, sent, paused } = fakeSession();
  const guard = await fetchGuard(session, noWindows, sameSite);
  assert.equal(guard.idle(), true);
  paused({
    requestId: "1",
    request: { url: "https://www.gov.example.org/hop" },
  });
  assert.equal(guard.idle(), false);
  // 응답 단계다. 리다이렉트면 다음 단계의 요청이 올 때까지 이동 중이다
  paused({
    requestId: "1",
    request: { url: "https://www.gov.example.org/hop" },
    responseStatusCode: 302,
    responseHeaders: TURN,
  });
  assert.equal(guard.idle(), false);
  paused({
    requestId: "2",
    redirectedRequestId: "1",
    request: { url: AUTHORIZE },
  });
  assert.deepEqual(sent.slice(1), [
    "Fetch.continueRequest 1",
    "Fetch.continueRequest 1",
    "Fetch.failRequest 2",
  ]);
  assert.equal(guard.idle(), true);
  // 리다이렉트가 아닌 응답이나 실패로 끝나면 이동이 끝난 것이다
  paused({
    requestId: "3",
    request: { url: "https://www.gov.example.org/done" },
  });
  paused({
    requestId: "3",
    request: { url: "https://www.gov.example.org/done" },
    responseStatusCode: 200,
  });
  assert.equal(guard.idle(), true);
  paused({
    requestId: "4",
    request: { url: "https://www.gov.example.org/down" },
  });
  paused({
    requestId: "4",
    request: { url: "https://www.gov.example.org/down" },
    responseErrorReason: "ConnectionRefused",
  });
  assert.equal(guard.idle(), true);
  assert.deepEqual(await guard.stop(), { cut: 1, closed: 0 });
});

test("판정이 던지면 그 이동을 끊는다", async () => {
  const { session, sent, paused } = fakeSession();
  const guard = await fetchGuard(session, noWindows, () => {
    throw new Error("judge failed");
  });
  paused({
    requestId: "1",
    request: { url: "https://www.gov.example.org/simple" },
  });
  assert.equal(sent.at(-1), "Fetch.failRequest 1");
  assert.deepEqual(await guard.stop(), { cut: 1, closed: 0 });
});

test("문서 요청을 멈춰 세우지 못하거나 새 창 감시를 켜지 못하면 장치를 켜지 않고 더는 멈춰 세우지 않는다", async () => {
  const broken = fakeSession(["Fetch.enable"]);
  await assert.rejects(fetchGuard(broken.session, noWindows, sameSite));
  const blind = fakeSession();
  await assert.rejects(
    fetchGuard(
      blind.session,
      async () => {
        throw new Error("no targets");
      },
      sameSite,
    ),
  );
  assert.deepEqual(blind.sent, ["Fetch.enable *", "Fetch.enable fos-none:"]);
  await assert.rejects(
    fetchGuard(fakeSession(["Page.getFrameTree"]).session, noWindows, sameSite),
  );
});

/** 창 목록의 대역 위에 실제 창 추적을 만든다. */
async function windowsWith(ids: string[]) {
  const targets = new EventEmitter() as EventEmitter & {
    send: (method: string) => Promise<unknown>;
  };
  const infos = ids.map((targetId) => ({
    type: "page",
    targetId,
    openerId: undefined as string | undefined,
  }));
  targets.send = async (method) =>
    method === "Target.getTargets" ? { targetInfos: infos } : {};
  const closed: string[] = [];
  const cdp = {
    pages: async () =>
      infos.map((info) => ({
        id: info.targetId,
        url: "https://www.gov.example.org/login",
      })),
    close: async (id: string) => {
      if (id === "stuck") throw new Error("close failed");
      // 프레임의 창이 떠 있어 남긴 창이다
      if (id === "framed") return false;
      closed.push(id);
    },
  } as unknown as CdpHttp;
  const connection = {
    get: async () => ({ newBrowserCDPSession: async () => targets }),
  } as unknown as BrowserConnection;
  const windows = new BrowserWindows(
    cdp,
    connection,
    mkdtempSync(join(tmpdir(), "fos-entry-windows-")),
  );
  await windows.snapshot(new AbortController().signal, true);
  const open = (targetId: string, openerId?: string, type = "page") => {
    infos.push({ type, targetId, openerId });
    targets.emit("Target.targetCreated", {
      targetInfo: { type, targetId, openerId },
    });
  };
  return { windows, closed, open, infos, targets };
}

test("그 창이 누른 뒤 연 새 창과 그 새 창이 연 창은 닫고, 감시를 켜기 전부터 있던 창과 다른 창이 연 창은 건드리지 않는다", async () => {
  const { windows, closed, open, infos } = await windowsWith(["A", "B"]);
  // 켜기 전에 A 가 열어 둔 창이다
  infos.push({ type: "page", targetId: "OLD", openerId: "A" });
  const off = await windows.closeOpened("A");
  open("P1", "A");
  open("P2", "P1");
  open("OTHER", "B");
  open("LONE");
  open("WORKER", "A", "service_worker");
  open("stuck", "A");
  open("framed", "A");
  assert.equal(await off(), 2);
  assert.deepEqual(closed, ["P1", "P2"]);
  // 끈 뒤에 열린 창은 닫지 않는다
  open("P3", "A");
  assert.deepEqual(closed, ["P1", "P2"]);
});

test("사건을 놓친 새 창은 감시를 끌 때 목록에서 찾아 닫고, 창 목록을 읽지 못하면 감시를 켜지 않는다", async () => {
  const { windows, closed, infos, targets } = await windowsWith(["A"]);
  const off = await windows.closeOpened("A");
  infos.push({ type: "page", targetId: "QUIET", openerId: "A" });
  assert.equal(await off(), 1);
  assert.deepEqual(closed, ["QUIET"]);
  targets.send = async () => {
    throw new Error("target session closed");
  };
  await assert.rejects(windows.closeOpened("A"));
  assert.equal(targets.listenerCount("Target.targetCreated"), 1);
});

/** 화면 KEPT 가 아직 뜨는 중인 채로 누르기의 장치를 끈다. */
async function stoppedWhileLoading(judge: Judge) {
  const fake = fakeSession();
  const guard = await fetchGuard(fake.session, noWindows, (request) =>
    judge(request, false),
  );
  const kept = new KeptFrames();
  const followed = new FollowedFrames("TOP", judge, false, false);
  let cover!: (own: CDPSession) => Promise<void>;
  await guard.cover({
    kept,
    sessions: [],
    watch: async (each: typeof cover) => void (cover = each),
    rest: () => {},
    keep: () => kept.take(followed),
  } as unknown as ApartFrames);
  followed.event("Page.frameStartedLoading", { frameId: "KEPT" });
  await guard.stop();
  assert.equal(kept.active, true);
  let id = 0;
  /** 그 화면이 보내는 전송이 나가는가. */
  const goes = (frameId: string, path: string, more: object = {}) => {
    const requestId = `r${++id}`;
    fake.paused({
      requestId,
      frameId,
      request: { url: `https://shop.example.com${path}`, method: "POST" },
      ...more,
    });
    return fake.sent.at(-1) === `Fetch.continueRequest ${requestId}`;
  };
  return { kept, goes, last: () => `r${id}`, cover };
}

test("장치를 끈 뒤에도 끝나지 않은 화면이 있으면 결제 주소로 보내는 전송은 어느 화면으로 가든 막고 일반 전송은 보낸다", async () => {
  const judge: Judge = ({ url, method }, sending) =>
    !url.includes("/owned") &&
    (method !== "POST" || (sending && !url.includes("/payment")));
  const { kept, goes, last } = await stoppedWhileLoading(judge);
  // 끈 직후다. 끄기 전에 시작했을 수 있어 사이트의 판정도 그대로 받는다
  for (const frame of ["TOP", "SIDE"]) {
    assert.equal(goes(frame, "/save"), true, frame);
    assert.equal(goes(frame, "/payment/approve"), false, frame);
    assert.equal(goes(frame, "/owned"), false, frame);
  }
  assert.equal(goes("KEPT", "/save"), false);
  // 다음 조작이 시작했다
  kept.renew();
  for (const frame of ["TOP", "SIDE"]) {
    assert.equal(goes(frame, "/save"), true, frame);
    const redirectedRequestId = last();
    assert.equal(goes(frame, "/payment/approve"), false, frame);
    assert.equal(goes(frame, "/owned"), true, frame);
    // 일반 주소로 보낸 것이 결제 주소로 넘어가도 막는다
    assert.equal(
      goes(frame, "/payment/approve", { redirectedRequestId }),
      false,
    );
    const request = {
      url: "https://shop.example.com/payment",
      method: "GET",
    };
    assert.equal(goes(frame, "", { request }), true, "여는 것은 막지 않는다");
  }
  // 승인받은 단추가 보내는 것은 어느 화면으로 가든 나가고, 지켜보던 화면은 그대로다
  kept.approve();
  assert.equal(goes("TOP", "/payment/approve"), true);
  assert.equal(goes("SIDE", "/payment/approve"), true);
  assert.equal(goes("KEPT", "/payment/approve"), false);
  // 사람이 다루면 모두 놓아준다
  kept.release();
  assert.equal(kept.active, false);
  assert.equal(goes("TOP", "/payment/approve"), true);
});

test("장치를 끈 뒤에 뜬 화면은 처음부터 끈 뒤의 규칙으로 본다", async () => {
  const judge: Judge = ({ url }) => !url.includes("/owned");
  const { cover } = await stoppedWhileLoading(judge);
  const { session, sent, paused } = fakeSession();
  await cover(session);
  const request = { url: "https://shop.example.com/owned", method: "POST" };
  paused({ requestId: "1", frameId: "NEW", request });
  assert.equal(sent.at(-1), "Fetch.continueRequest 1");
  const paying = { ...request, url: "https://shop.example.com/payment" };
  paused({ requestId: "2", frameId: "NEW", request: paying });
  assert.equal(sent.at(-1), "Fetch.failRequest 2");
});
