import assert from "node:assert/strict";
import { once } from "node:events";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { WebSocket } from "ws";
import {
  KEYS,
  STREAM,
  STREAM_PATH,
  authKey,
  signRequest,
  HEADERS,
  type ScreenEvent,
} from "../../service/server/protocol.ts";
import {
  request,
  StreamCodec,
  validInput,
} from "../../service/stream/stream-codec.ts";
import type { LoginService } from "../../service/login/login-service.ts";
import { TabInputs } from "../../service/stream/stream-input.ts";
import { typedCodes } from "../../service/page/typed-codes.ts";
import { ScreenOutput } from "../../service/stream/stream.ts";
import { createService } from "../../service/server/server.ts";
import { BlockedTab } from "../../service/server/blocked-tab.ts";
import type { BrowserWindows } from "../../service/server/windows.ts";
import type { CdpHttp } from "../../service/server/operations.ts";
import type { Command } from "../../service/stream/stream-cdp.ts";

const fixture = (name: string) =>
  JSON.parse(
    readFileSync(
      new URL("../fixtures/service/" + name + ".json", import.meta.url),
      "utf8",
    ),
  );
const sample = fixture("stream");
const key = Buffer.from(fixture("signing").key, "base64");
const codec = () => new StreamCodec(key, sample.request.nonce, "request");

test("공용 견본의 허용 키와 입력별 경곗값을 검사하고 임의 명령과 초과 입력은 거절한다", () => {
  assert.deepEqual(KEYS, sample.keys);
  for (const name of Object.keys(sample.keys))
    assert.ok(validInput({ type: "key", key: name }));
  for (const input of sample.valid) assert.ok(validInput(input));
  for (const input of sample.invalid) assert.ok(!validInput(input));
  assert.ok(
    !validInput({ type: "reload", extra: "x".repeat(STREAM.inputBytes) }),
  );
  for (const m of [
    { type: "input", generation: 0, seq: 0, input: { type: "reload" } },
    { type: "claim", generation: 1, claimed: "false" },
    { type: "close", reason: "other" },
    { type: "open", pluginTabs: [], deadlineMs: -1 },
    { type: "open", pluginTabs: [], deadlineMs: 1000, framePull: "1" },
  ])
    assert.throws(() => request(m));
});
test("기존 서버가 빈 중계 탭 목록을 보내도 화면 열기와 탭 갱신을 받는다", () => {
  assert.equal(
    request({ type: "open", deadlineMs: 60000, pluginTabs: [] }).type,
    "open",
  );
  assert.equal(request({ type: "tabs", pluginTabs: [] }).type, "tabs");
});
test("공용 서명과 양방향 봉인 견본을 바이트 단위로 대조한다", () => {
  assert.equal(
    signRequest(authKey(key), sample.request),
    sample.request.signature,
  );
  for (const [direction, vector] of [
    ["request", sample.open],
    ["response", sample.accepted],
  ] as const) {
    const fresh = () => new StreamCodec(key, sample.request.nonce, direction);
    const message = JSON.parse(vector.json);
    assert.equal(fresh().seal(message).toString("hex"), vector.hex);
    assert.deepEqual(fresh().open(Buffer.from(vector.hex, "hex")), message);
  }
});
test("다른 열쇠와 방향, 위변조, 건너뛴 순번과 되풀이를 거절한다", () => {
  const sender = codec(),
    receiver = codec();
  const first = sender.seal({}),
    second = sender.seal({});
  assert.throws(() => receiver.open(second));
  receiver.open(first);
  assert.throws(() => receiver.open(first));
  receiver.open(second);
  for (const wrong of [
    new StreamCodec(Buffer.alloc(32), sample.request.nonce, "request"),
    new StreamCodec(key, sample.request.nonce, "response"),
    new StreamCodec(key, "different", "request"),
  ])
    assert.throws(() => wrong.open(first));
  first[8] ^= 1;
  assert.throws(() => codec().open(first));
});
test("느린 수신자에게는 최신 그림만 보내고 탭 교체 때 묵은 그림을 버리며 제어 대기열은 제한한다", () => {
  const sent: ScreenEvent[] = [];
  let resume: () => void;
  let overflow = false;
  const queue = new ScreenOutput(
    (e, next) => {
      sent.push(e);
      resume = next;
    },
    () => {
      overflow = true;
    },
  );
  const frame = (data: string) =>
    queue.push({ type: "frame", data, generation: 1, width: 10, height: 10 });
  frame("1");
  frame("2");
  frame("3");
  resume!();
  assert.equal(sent.length, 2);
  assert.ok(sent[1].type === "frame" && sent[1].data === "3");
  frame("4");
  queue.push({
    type: "attached",
    tabId: "B",
    title: "",
    url: "",
    popup: false,
    openerTabIds: [],
    generation: 2,
  });
  resume!();
  resume!();
  assert.equal(sent.length, 3);
  queue.push({ type: "accepted" });
  for (let i = 0; i < STREAM.queue; i++) queue.push({ type: "accepted" });
  assert.ok(!overflow);
  queue.push({ type: "accepted" });
  assert.ok(overflow);
});
test("웹 쓰기를 기다리는 동안 입력 확인을 보내고 다음 요청에 최신 그림 한 장만 보낸다", () => {
  const sent: ScreenEvent[] = [];
  const queue = new ScreenOutput(
    (event, next) => {
      sent.push(event);
      next();
    },
    () => assert.fail(),
  );
  const frame = (data: string, generation = 1) =>
    queue.push({ type: "frame", data, generation, width: 10, height: 10 });
  queue.accept(1);
  assert.deepEqual(sent.shift(), { type: "accepted", framePull: 1 });
  assert.throws(() => queue.nextFrame());
  frame("first");
  frame("old");
  frame("latest");
  queue.push({ type: "ack", seq: 1, result: "done" });
  assert.deepEqual(
    sent.map((e) => e.type),
    ["frame", "ack"],
  );
  queue.nextFrame();
  assert.ok(sent[2].type === "frame" && sent[2].data === "latest");
  frame("discard");
  queue.push({
    type: "attached",
    tabId: "B",
    title: "",
    url: "",
    popup: false,
    openerTabIds: [],
    generation: 2,
  });
  queue.nextFrame();
  assert.throws(() => queue.nextFrame());
  assert.equal(sent.length, 4);
  frame("new", 2);
  frame("pending", 2);
  queue.push({ type: "closed", reason: "stopped" });
  assert.deepEqual(
    sent.slice(3).map((e) => e.type),
    ["attached", "frame", "closed"],
  );
  assert.ok(sent[4].type === "frame" && sent[4].data === "new");
});

test("옛 서버나 지원하지 않는 버전은 기존 수락과 연속 전송을 쓰고 그림 요청은 거절한다", () => {
  for (const version of [undefined, 2]) {
    const sent: ScreenEvent[] = [];
    const queue = new ScreenOutput(
      (event, next) => {
        sent.push(event);
        next();
      },
      () => assert.fail(),
    );
    queue.accept(version);
    for (const data of ["1", "2"])
      queue.push({ type: "frame", data, generation: 1, width: 10, height: 10 });
    assert.deepEqual(sent.shift(), { type: "accepted" });
    assert.deepEqual(
      sent.map((e) => e.type),
      ["frame", "frame"],
    );
    assert.throws(() => queue.nextFrame());
  }
});

test("크기 변경을 합치고 차지와 탭 종료 때 예약을 취소한다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  const calls: (Record<string, unknown> | undefined)[] = [];
  const inputs = new TabInputs(
    (async (_, params) => {
      calls.push(params);
      return {};
    }) as Command,
    {},
    async () => assert.fail("확인 창 응답이 없어야 한다"),
    async () => assert.fail("이동이 없어야 한다"),
  );
  const resize = (width: number) =>
    inputs.run({ type: "resize", width, height: 500 });
  const first = resize(500),
    last = resize(600);
  assert.equal(await first, "discarded");
  t.mock.timers.tick(STREAM.resizeMs);
  assert.equal(await last, "done");
  const waiting = resize(700);
  await inputs.claim(true);
  assert.equal(await waiting, "discarded");
  assert.equal(await resize(800), "discarded");
  await inputs.claim(false);
  const closed = resize(900);
  inputs.close();
  t.mock.timers.tick(STREAM.resizeMs);
  assert.equal(await closed, "discarded");
  assert.deepEqual(
    calls.map((p) => p?.width),
    [600, 1920, 700],
  );
});
test("끼워진 화면이 많은 페이지가 멈춰도 입력 감시는 한 번에 하나만 보내고 글자는 모두 보낸다", async () => {
  let waiting = 0;
  let most = 0;
  const typed: unknown[] = [];
  const stopped = Promise.withResolvers<void>();
  const input = new TabInputs(
    async (method, params) => {
      const reply = {
        targetInfos: [],
        entries: [],
        currentIndex: 0,
        executionContextId: 1,
        frameTree: {
          frame: { id: "top" },
          childFrames: Array.from({ length: 40 }, (_, index) => ({
            frame: { id: `f${index}` },
          })),
        },
      };
      if (method === "Input.insertText") typed.push(params?.text);
      if (
        method === "Page.getFrameTree" ||
        params?.contextId ||
        params?.frameId
      ) {
        most = Math.max(most, ++waiting);
        await stopped.promise;
        waiting--;
      }
      return reply;
    },
    {},
    async () => {},
    async () => true,
  );
  const words = Array.from({ length: 60 }, (_, index) => `글자${index}`);
  for (const text of words) await input.run({ type: "text", text });
  stopped.resolve();
  await new Promise((resolve) => setTimeout(resolve, 20));
  assert.deepEqual(typed, words);
  assert.equal(most, 1);
  assert.equal(waiting, 0);
});
test("뒤로 가기 도중 탭이 바뀌면 이동을 버리고 앞 입력을 기다리지 않고 확인 창에 답한다", async () => {
  const history = Promise.withResolvers<Awaited<ReturnType<Command>>>();
  const methods: string[] = [];
  const input = new TabInputs(
    async (method) => {
      methods.push(method);
      return method === "Page.getNavigationHistory"
        ? history.promise
        : { targetInfos: [], entries: [], currentIndex: 0 };
    },
    {},
    async () => {
      methods.push("Page.handleJavaScriptDialog");
    },
    async () => assert.fail("이동을 보내지 않아야 한다"),
  );
  const back = input.run({ type: "back" });
  assert.equal(await input.run({ type: "dialog", action: "accept" }), "done");
  input.close();
  history.resolve({
    targetInfos: [],
    currentIndex: 1,
    entries: [{ id: 1, url: "" }],
  });
  assert.equal(await back, "discarded");
  assert.deepEqual(methods, [
    "Page.getNavigationHistory",
    "Page.handleJavaScriptDialog",
  ]);
});
test("서명과 호출자를 확인하고 재사용과 잘못된 봉인을 거절하며 중단 때 한 번만 정리한다", async (t) => {
  let touched = 0;
  let acted = 0;
  const server = createService({
    key,
    allowed: "127.0.0.1",
    files: {
      run: async () => ({}),
      acted: () => () => {},
      touched: () => void touched++,
    },
    login: { acted: () => void acted++ } as unknown as LoginService,
    clock: () => Number(sample.request.time),
    stream: {
      windows: { blocked: new BlockedTab() } as BrowserWindows,
      port: 0,
    },
    cdp: {} as CdpHttp,
    rejects: { rejected: () => {} },
  });
  server.listen(0, "127.0.0.1");
  await once(server, "listening");
  t.after(() => {
    if (server.listening) server.close();
  });
  const connect = (
    caller = "screen",
    secret = key,
    nonce = sample.request.nonce,
  ) => {
    const parts = { ...sample.request, nonce, caller };
    const headers = Object.fromEntries(
      ["caller", "time", "nonce", "deadline"].map((n) => [
        HEADERS[n],
        parts[n],
      ]),
    );
    headers[HEADERS.signature] = signRequest(authKey(secret), parts);
    const address = server.address() as { port: number };
    return new WebSocket("ws://127.0.0.1:" + address.port + STREAM_PATH, {
      headers,
    });
  };
  await assert.rejects(
    once(connect("tool", key, "wrongCallerNonce01"), "open"),
  );
  await assert.rejects(once(connect("screen", Buffer.alloc(32)), "open"));
  const ws = connect();
  await once(ws, "open");
  await assert.rejects(once(connect(), "open"));
  ws.send(Buffer.alloc(32));
  await once(ws, "close");
  const nonce = "anotherFixtureNonce";
  const live = connect("screen", key, nonce);
  await once(live, "open");
  const outbound = new StreamCodec(key, nonce, "request");
  live.send(outbound.seal(JSON.parse(sample.open.json)));
  await once(live, "message");
  // 받은 파일의 주인을 가리는 기록에는 사람이 페이지를 움직인 입력만 적는다. 보낸 순서대로 처리한다
  const input = (seq: number, input: object) => ({
    type: "input",
    generation: 1,
    seq,
    input,
  });
  for (const message of [
    { type: "tabs" },
    { type: "claim", generation: 1, claimed: false },
    input(1, { type: "resize", width: 500, height: 500 }),
    input(2, { type: "scroll", action: "top" }),
    input(3, { type: "mouse", action: "move", x: 1, y: 1 }),
    input(4, { type: "mouse", action: "down", x: 1, y: 1 }),
    input(5, { type: "text", text: "a" }),
  ])
    live.send(outbound.seal(message));
  while (touched < 4) await new Promise((done) => setTimeout(done, 5));
  assert.equal(touched, 4);
  // 보기만 한 입력은 비서가 낸 아이디의 기억을 지우지 않는다. 누르기와 글은 도착했을 때와 다 들어갔을 때 지운다
  assert.equal(acted, 4);
  const closed = once(live, "close");
  server.close();
  await closed;
});

test("새 팝업의 부모를 가까운 순서로 보내고 다른 세대 입력과 밀린 입력을 정리한다", async (t) => {
  const { ScreenSession } =
    await import("../../service/stream/stream-session.ts");
  const { ScreenCdp } = await import("../../service/stream/stream-cdp.ts");
  const { WindowOrder } = await import("../../service/server/windows.ts");
  const stopped: string[] = [];
  const events: ScreenEvent[] = [];
  const ready = Promise.withResolvers<void>();
  const slow = Promise.withResolvers<Awaited<ReturnType<Command>>>();
  const methods: string[] = [];
  const listeners = process.listenerCount("message");
  t.mock.method(globalThis, "fetch", async () =>
    Response.json({
      webSocketDebuggerUrl: "ws://127.0.0.1:123/devtools/browser/test",
    }),
  );
  const connected: { event?: InstanceType<typeof ScreenCdp>["event"] }[] = [];
  t.mock.method(ScreenCdp, "connect", async (url: string) => {
    const cdp = {
      send: async (method: string) => {
        methods.push(method);
        if (method === "Input.insertText") return slow.promise;
        return {
          targetInfos: [
            {
              type: "page",
              title: "",
              url: "about:blank",
              targetId: "A",
              openerId: "B",
            },
            { type: "page", targetId: "B", openerId: "C" },
          ],
        };
      },
      close() {
        stopped.push(new URL(url).pathname);
      },
    };
    connected.push(cdp);
    return cdp as unknown as InstanceType<typeof ScreenCdp>;
  });
  /** 사람이 화면을 다뤄 비서가 남긴 감시를 끝낸 탭이다. */
  const released: string[] = [];
  const windows = {
    order: new WindowOrder(),
    cdp: { pages: async () => [{ id: "A", url: "about:blank" }] },
    hiddenPages: () => new Set(),
    blocked: new BlockedTab(),
    payments: { leave: () => {} },
    kept: (id: string) => ({ release: () => released.push(id) }),
  } as unknown as BrowserWindows;
  let failures = 0;
  const session = new ScreenSession(
    123,
    windows,
    (event) => {
      events.push(event);
      if (event.type === "attached") ready.resolve();
    },
    () => {
      failures++;
      session.close();
    },
  );
  t.after(() => session.close());
  session.receive({ type: "open", deadlineMs: 10000 });
  await ready.promise;
  const attached = events.find((e) => e.type === "attached");
  assert.ok(attached?.popup);
  assert.deepEqual(attached.openerTabIds, ["B", "C"]);
  // 지켜보는 화면이 알린 넣은 값을 기억한다
  connected.at(-1)!.event!("Runtime.bindingCalled", {
    name: "fosTypedValue",
    payload: "604817",
  });
  assert.ok(typedCodes.has("604817"));
  const input = {
    type: "input",
    generation: 1,
    input: { type: "text", text: "합성 입력" },
  } as const;
  session.receive({ ...input, seq: 0, generation: 2 });
  assert.deepEqual(events.at(-1), { type: "ack", seq: 0, result: "discarded" });
  for (let seq = 1; seq <= STREAM.queue; seq++)
    session.receive({ ...input, seq });
  assert.equal(failures, 0);
  session.receive({ ...input, seq: STREAM.queue + 1 });
  assert.equal(failures, 1);
  session.close();
  assert.equal(
    methods.filter((m) => m === "Input.insertText").length,
    STREAM.queue,
  );
  assert.equal(methods.filter((m) => m === "Page.stopScreencast").length, 1);
  assert.deepEqual(stopped, ["/devtools/browser/test", "/devtools/page/A"]);
  assert.equal(process.listenerCount("message"), listeners);
  slow.resolve({ targetInfos: [], entries: [], currentIndex: 0 });
  assert.ok(released.length && released.every((id) => id === "A"));
});
