// 간편인증 여는 항목 누르기가 확인한 요소만 누르고, 누르는 동안 승인 주소와 다른 사이트로 가는 이동을 끊고 새 창을 닫는지 대역으로 확인한다.
// 실제 브라우저에서의 누르기와 이동 끊기는 이미지 검사(tests/image/entry-image.mjs)가 본다.

import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import { mkdtempSync, readFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import type { CDPSession } from "playwright-core";
import type { BrowserConnection } from "../../service/server/connection.ts";
import {
  type DocumentRequest,
  type EntryGuard,
  entryNavigation,
  fetchGuard,
  oauthAuthorize,
  parseEntry,
  runEntry,
} from "../../service/login/entry.ts";
import type { CdpHttp } from "../../service/server/operations.ts";
import { OPERATIONS, RETRYABLE } from "../../service/server/protocol.ts";
import { BrowserWindows } from "../../service/server/windows.ts";

const SITE = "gov.example.org";
const URL_NOW = "https://www.gov.example.org/login";
const DOCUMENT = "1765238400000.5";
const AUTHORIZE =
  "https://www.gov.example.org/oauth?client_id=probe&response_type=code";
const rules = { ownedSites: [] };

type Element = Record<string, unknown>;
const entryLink: Element = {
  ref: "e1",
  kind: "link",
  label: "간편인증",
  href: "javascript:void(0)",
};
const target = (row: Element, extra: object = {}) => ({
  ref: row.ref,
  kind: row.kind,
  label: row.label,
  human: typeof row.href === "string" && !/^https:/.test(row.href),
  state: "",
  ...extra,
});

/** 대역 화면과 장치다. 한 일을 차례로 적는다. */
function fake(
  elements: Element[],
  options: {
    click?: () => Promise<"ok" | "changed" | "failed">;
    guard?: () => Promise<void>;
    idle?: () => boolean;
    counts?: { cut: number; closed: number };
  } = {},
) {
  const page = { elements, url: URL_NOW, document: DOCUMENT };
  const calls: string[] = [];
  const judged: { allowed?: (request: DocumentRequest) => boolean } = {};
  const driver = {
    read: async () => structuredClone(page),
    click: async (command: { ref: string; seen: unknown }) => {
      calls.push(`click ${command.ref} ${JSON.stringify(command.seen)}`);
      return (await options.click?.()) ?? ("ok" as const);
    },
  };
  const guard = async (
    allowed: (request: DocumentRequest) => boolean,
  ): Promise<EntryGuard> => {
    await options.guard?.();
    judged.allowed = allowed;
    calls.push("guard on");
    return {
      idle: options.idle ?? (() => true),
      stop: async () => {
        calls.push("guard off");
        return options.counts ?? { cut: 0, closed: 0 };
      },
    };
  };
  const waits: number[] = [];
  const run = (
    row: Element,
    extra: {
      target?: object;
      ownedSites?: { host: string; connectorId: string }[];
      taken?: () => boolean;
      remaining?: () => number;
    } = {},
  ) => {
    const request = parseEntry({
      documentUrl: URL_NOW,
      document: DOCUMENT,
      site: SITE,
      target: extra.target ?? target(row),
    });
    assert.ok(request, "여는 항목 요청의 모양이 틀렸다");
    return runEntry(
      driver,
      guard,
      request,
      { ownedSites: extra.ownedSites ?? [] },
      extra.taken ?? (() => false),
      extra.remaining ?? (() => 60_000),
      async (ms) => void waits.push(ms),
    );
  };
  return { page, calls, judged, waits, run };
}

test("정상 간편인증 항목(javascript: 목적지 링크)은 장치를 켠 뒤 한 번 눌리고, 누른 뒤 정한 시간을 지킨 다음 장치를 끈다", async () => {
  const screen = fake([
    entryLink,
    { ref: "e2", kind: "button", label: "닫기" },
  ]);
  const result = await screen.run(entryLink);
  assert.deepEqual(result, {
    clicked: true,
    cut: 0,
    closed: 0,
    beforeUrl: URL_NOW,
    document: DOCUMENT,
    target: {
      ref: "e1",
      kind: "link",
      label: "간편인증",
      human: true,
      state: "",
    },
  });
  // 누르기 직전에 선택자 엔진이 다시 대조할 문서와 같은 이름 수를 함께 보낸다
  assert.deepEqual(screen.calls, [
    "guard on",
    `click e1 {"document":"${DOCUMENT}","state":"","same":1}`,
    "guard off",
  ]);
  assert.deepEqual(screen.waits, [1000]);
});

test("로그인 방식을 고르는 단추와 라디오 단추, 같은 사이트로 가는 링크도 여는 항목으로 눌린다", async () => {
  for (const row of [
    { ref: "e1", kind: "button", label: "간편인증" },
    {
      ref: "e1",
      kind: "input",
      label: "간편인증",
      toggle: true,
      checked: false,
    },
    {
      ref: "e1",
      kind: "link",
      label: "간편인증",
      href: "https://id.gov.example.org/simple",
    },
  ]) {
    const screen = fake([row]);
    const result = await screen.run(row, {
      target: target(row, {
        human: false,
        state: row.toggle ? false : "",
      }),
    });
    assert.equal(result.clicked, true, JSON.stringify(row));
  }
});

test("확인 때와 문서나 요소의 신원이 다르면 장치도 켜지 않고 page_changed 로 끝난다", async () => {
  const same = [entryLink, { ...entryLink, ref: "e2" }];
  const rows = same.map((row) => [row.ref, row.kind, row.label, true]);
  const cases: [string, (screen: ReturnType<typeof fake>) => void, object?][] =
    [
      ["문서가 새로 열렸다", (screen) => (screen.page.document = "1")],
      [
        "주소가 바뀌었다",
        (screen) => (screen.page.url = "https://www.gov.example.org/other"),
      ],
      [
        "요소 이름이 바뀌었다",
        (screen) => (screen.page.elements[0].label = "x"),
      ],
      ["요소가 사라졌다", (screen) => screen.page.elements.splice(0, 1)],
      [
        "목적지가 공개 웹 주소로 바뀌어 사람 몫 여부가 달라졌다",
        (screen) => (screen.page.elements[0].href = URL_NOW + "/next"),
      ],
      [
        "이름이 같은 요소의 줄이 달라졌다",
        (screen) => (screen.page.elements[1].kind = "button"),
        { rows },
      ],
    ];
  for (const [name, change, extra] of cases) {
    const screen = fake(structuredClone(same.slice(0, extra ? 2 : 1)));
    change(screen);
    await assert.rejects(
      screen.run(entryLink, { target: target(entryLink, extra) }),
      { code: "page_changed" },
      name,
    );
    assert.deepEqual(screen.calls, [], name);
  }
});

test("다시 읽은 요소가 결제, 비밀 칸으로 분류됐거나 글자 칸, 고를 칸이면 누르지 않고 refused 로 답한다", async () => {
  for (const row of [
    {
      ref: "e1",
      kind: "link",
      label: "결제하기",
      href: "javascript:void(0)",
      human_only: true,
      reason: "payment",
    },
    {
      ref: "e1",
      kind: "button",
      label: "결제하기",
      human_only: true,
      reason: "payment",
    },
    {
      ref: "e1",
      kind: "input",
      label: "비밀번호",
      human_only: true,
      reason: "secret",
    },
    { ref: "e1", kind: "input", label: "이름" },
    { ref: "e1", kind: "select", label: "통신사" },
    { ref: "e1", kind: "textarea", label: "메모" },
    { ref: "e1", kind: "editor", label: "본문" },
  ]) {
    const screen = fake([row]);
    const result = await screen.run(row, {
      target: target(row, {
        human: row.human_only === true || row.href !== undefined,
      }),
    });
    assert.deepEqual(
      [result.clicked, result.stopped, screen.calls],
      [false, "refused", []],
      JSON.stringify(row),
    );
  }
});

test("목적지가 다른 사이트, 승인 주소, 내부 주소, 플러그인이 맡는 사이트인 링크는 누르지 않는다", async () => {
  const link = (href: string) => ({ ...entryLink, href });
  const cases: [Element, object?][] = [
    [link("https://login.other.example.com/simple")],
    [link("https://gov.example.org.evil.example.com/simple")],
    [link(AUTHORIZE)],
    // 승인 주소를 돌아갈 주소 인자에 넣은 링크다
    [link(URL_NOW + "?next=" + encodeURIComponent(AUTHORIZE))],
    [link("http://192.168.0.10/simple")],
    [
      link("https://pay.gov.example.org/simple"),
      { ownedSites: [{ host: "pay.gov.example.org", connectorId: "probe" }] },
    ],
  ];
  for (const [row, extra] of cases) {
    const screen = fake([row]);
    const result = await screen.run(row, extra);
    assert.deepEqual(
      [result.clicked, result.stopped, screen.calls],
      [false, "refused", []],
      String(row.href),
    );
  }
});

test("지금 화면이 요청의 사이트가 아니면 누르지 않고, 플러그인이 맡는 화면이면 owned_site 로 끝난다", async () => {
  const screen = fake([entryLink]);
  screen.page.url = "https://www.other.example.com/login";
  const request = parseEntry({
    documentUrl: screen.page.url,
    document: DOCUMENT,
    site: SITE,
    target: target(entryLink),
  })!;
  const guard = async () => assert.fail("장치를 켰다");
  const result = await runEntry(
    { read: async () => screen.page, click: async () => "ok" },
    guard,
    request,
    rules,
    () => false,
    () => 60_000,
  );
  assert.deepEqual([result.clicked, result.stopped], [false, "refused"]);
  const owned = fake([entryLink]);
  await assert.rejects(
    owned.run(entryLink, {
      ownedSites: [{ host: "gov.example.org", connectorId: "probe" }],
    }),
    { code: "owned_site" },
  );
  assert.deepEqual(owned.calls, []);
});

test("이동과 새 창을 끊는 장치를 켜지 못하면 누르지 않고 unguarded 로 답한다", async () => {
  const screen = fake([entryLink], {
    guard: async () => {
      throw new Error("Fetch.enable failed");
    },
  });
  const result = await screen.run(entryLink);
  assert.deepEqual(
    [result.clicked, result.stopped, screen.calls],
    [false, "unguarded", []],
  );
});

test("멈춤을 받았거나 마감이 모자라면 누르지 않고, 누르다 실패해도 같은 시간을 지킨 뒤 장치를 끈다", async () => {
  const taken = fake([entryLink]);
  assert.deepEqual(
    [(await taken.run(entryLink, { taken: () => true })).stopped, taken.calls],
    ["taken", []],
  );
  const late = fake([entryLink]);
  assert.deepEqual(
    [(await late.run(entryLink, { remaining: () => 200 })).stopped, late.calls],
    ["failed", []],
  );
  const failed = fake([entryLink], { click: async () => "failed" });
  const result = await failed.run(entryLink);
  assert.deepEqual(
    [result.clicked, result.stopped, failed.calls.at(-1), failed.waits],
    [false, "failed", "guard off", [1000]],
  );
  // 요소가 사라져 누르지 못했다고 답해도 같은 시간을 지킨 뒤 끈다
  const gone = fake([entryLink], { click: async () => "changed" });
  const missed = await gone.run(entryLink);
  assert.deepEqual(
    [missed.clicked, missed.stopped, gone.calls.at(-1), gone.waits],
    [false, "changed", "guard off", [1000]],
  );
  // 장치를 켜는 데 시간을 다 썼으면 누르지 않고 장치를 끈다
  let left = 60_000;
  const slow = fake([entryLink], {
    guard: async () => {
      left = 200;
    },
  });
  const tardy = await slow.run(entryLink, { remaining: () => left });
  assert.deepEqual(
    [tardy.clicked, tardy.stopped, slow.calls],
    [false, "failed", ["guard on", "guard off"]],
  );
  const thrown = fake([entryLink], {
    click: async () => {
      throw new Error("browser closed");
    },
  });
  assert.deepEqual(
    [(await thrown.run(entryLink)).stopped, thrown.calls.at(-1)],
    ["failed", "guard off"],
  );
});

test("시작한 최상위 이동이 리다이렉트를 끝낼 때까지 상한 안에서 더 지키고, 끊은 이동과 닫은 새 창의 수를 답한다", async () => {
  let checks = 0;
  const screen = fake([entryLink], {
    idle: () => ++checks > 3,
    counts: { cut: 1, closed: 2 },
  });
  const result = await screen.run(entryLink);
  assert.deepEqual(
    [result.clicked, result.cut, result.closed, screen.waits],
    [true, 1, 2, [1000, 50, 50, 50]],
  );
  const stuck = fake([entryLink], { idle: () => false });
  await stuck.run(entryLink);
  assert.equal(
    stuck.waits.slice(1).reduce((sum, ms) => sum + ms, 0),
    5000,
    "끝나지 않는 이동을 상한보다 오래 기다렸다",
  );
});

test("누른 뒤의 최상위 이동은 같은 사이트의 공개 웹 주소만 보내고 승인 주소, 다른 사이트, 내부 주소, 맡는 사이트는 끊는다", async () => {
  const screen = fake([entryLink]);
  await screen.run(entryLink, {
    ownedSites: [{ host: "pay.gov.example.org", connectorId: "probe" }],
  });
  const allowed = (url: string, top = true) =>
    screen.judged.allowed!({ url, top });
  assert.equal(allowed("https://www.gov.example.org/simple-auth"), true);
  assert.equal(allowed("https://id.gov.example.org/start?step=1"), true);
  assert.equal(allowed(AUTHORIZE), false, "승인 주소");
  assert.equal(
    allowed("https://accounts.other.example.com/login"),
    false,
    "다른 사이트",
  );
  assert.equal(allowed("http://10.0.0.5/admin"), false, "내부 주소");
  assert.equal(allowed("file:///etc/hosts"), false, "공개 웹이 아닌 주소");
  assert.equal(allowed("https://pay.gov.example.org/"), false, "맡는 사이트");
  // 끼워진 화면은 승인 주소만 끊는다. 다른 사이트의 광고나 인증 모듈은 지금처럼 뜬다
  assert.equal(allowed("https://cdn.other.example.com/frame", false), true);
  assert.equal(allowed(AUTHORIZE, false), false, "끼워진 화면의 승인 주소");
  // 승인 인자를 양식 본문에 넣은 같은 사이트 제출도 끊는다. 다른 양식 제출은 보낸다
  const post = (body: string) =>
    screen.judged.allowed!({
      url: "https://www.gov.example.org/oauth/authorize",
      top: true,
      body,
    });
  assert.equal(post("client_id=probe&response_type=code"), false);
  assert.equal(post("method=simple&step=1"), true);
  assert.equal(
    entryNavigation({ url: "not a url", top: true }, SITE, rules),
    false,
  );
});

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
  entryNavigation(request, SITE, rules);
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
      infos.map((info) => ({ id: info.targetId, url: URL_NOW })),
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

test("Control Plane 과 공유하는 견본에서 승인 주소 판정이 같다", () => {
  const fixture = JSON.parse(
    readFileSync(
      new URL("../fixtures/service/oauth.json", import.meta.url),
      "utf8",
    ),
  );
  for (const each of fixture.cases)
    assert.equal(oauthAuthorize(each.url), each.authorize, each.url);
});

test("여는 항목 요청은 정한 모양만 받고, 닿지 못해도 다시 보내지 않는 동작이다", () => {
  const body = {
    documentUrl: URL_NOW,
    document: DOCUMENT,
    site: SITE,
    target: target(entryLink),
  };
  assert.ok(parseEntry(body));
  for (const change of [
    { site: undefined },
    { site: "com" },
    { site: "Gov.Example.org" },
    { site: "gov.example.org/" },
    { target: undefined },
    { target: { ...body.target, ref: "x" } },
    { document: 1 },
    { documentUrl: undefined },
  ])
    assert.equal(
      parseEntry({ ...body, ...change }),
      null,
      JSON.stringify(change),
    );
  assert.equal(OPERATIONS["screen.entry"], "POST");
  assert.equal(RETRYABLE["screen.entry"], false);
});
