import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import type { ChildProcess } from "node:child_process";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { Dialogs } from "../service/dialogs.ts";
import type { ScreenCdp } from "../service/stream-cdp.ts";

test("컨테이너 열쇠가 없거나 올바르지 않으면 시작 프로세스가 확인 창을 구독하지 않는다", () => {
  assert.equal(Dialogs.start(null, 0), undefined);
  assert.equal(Dialogs.start("invalid", 0), undefined);
});

test("서비스를 바꿔도 선택한 탭의 확인 창만 알리고 지난 서비스와 구독, 닫힌 창의 답은 버린다", async () => {
  const dialogs = new Dialogs();
  const answers: string[] = [];
  function page(tabId: string) {
    const cdp = {
      send: async (method: string) => {
        if (method === "Page.handleJavaScriptDialog") answers.push(tabId);
      },
    } as unknown as ScreenCdp;
    dialogs.track(tabId, cdp);
    return cdp;
  }
  function service() {
    const sent: { dialog?: { message: string; id: number } }[] = [];
    const child = Object.assign(new EventEmitter(), {
      connected: true,
      send: (m: (typeof sent)[number]) => sent.push(m),
    });
    dialogs.bind(child as unknown as ChildProcess);
    return {
      sent,
      send: (type: string, watch: string, id?: number) =>
        child.emit("message", { tabId: "A", type, watch, id, accept: true }),
    };
  }
  const a = page("A"),
    b = page("B");
  const old = service();
  old.send("watch", "1");
  b.event("Page.javascriptDialogOpening", {
    type: "alert",
    message: "다른 탭",
  });
  a.event("Page.javascriptDialogOpening", {
    type: "confirm",
    message: "선택한 탭",
  });
  assert.deepEqual(
    old.sent.map((e) => e.dialog?.message),
    [undefined, "선택한 탭"],
  );
  const next = service();
  assert.deepEqual(next.sent, []);
  next.send("watch", "2");
  const dialog = next.sent[0].dialog!;
  assert.equal(dialog.message, "선택한 탭");
  old.send("answer", "1", dialog.id);
  next.send("answer", "1", dialog.id);
  assert.deepEqual(answers, []);
  next.send("answer", "2", dialog.id);
  await Promise.resolve();
  assert.deepEqual(answers, ["A"]);
  a.event("Page.javascriptDialogClosed", {});
  next.send("answer", "2", dialog.id);
  next.send("forget", "2");
  const count = next.sent.length;
  a.event("Page.javascriptDialogOpening", {
    type: "prompt",
    message: "나중에 연 창",
  });
  assert.equal(next.sent.length, count);
  assert.deepEqual(answers, ["A"]);
  dialogs.close();
});

test("이미 열린 prompt의 기본값은 화면에 전달하지 않고 사람이 확인할 때만 그대로 돌려준다", async () => {
  const dialogs = new Dialogs();
  const answers: unknown[] = [];
  const page = {
    send: async (method: string, params: unknown) => {
      if (method === "Page.handleJavaScriptDialog") answers.push(params);
    },
  } as unknown as ScreenCdp;
  dialogs.track("A", page);
  const sent: { dialog?: { id: number } }[] = [];
  const child = Object.assign(new EventEmitter(), {
    connected: true,
    send: (m: (typeof sent)[number]) => sent.push(m),
  });
  dialogs.bind(child as unknown as ChildProcess);

  for (const [accept, defaultPrompt] of [
    [true, "사이트의 기본값"],
    [false, "취소할 기본값"],
    [true, ""],
  ] as const) {
    page.event("Page.javascriptDialogOpening", {
      type: "prompt",
      message: "입력할까요?",
      defaultPrompt,
    });
    child.emit("message", { tabId: "A", type: "watch", watch: "1" });
    const dialog = sent.at(-1)!.dialog!;
    assert.deepEqual(dialog, {
      id: dialog.id,
      kind: "prompt",
      message: "입력할까요?",
    });
    child.emit("message", {
      tabId: "A",
      type: "answer",
      watch: "1",
      id: dialog.id,
      accept,
    });
    await Promise.resolve();
    page.event("Page.javascriptDialogClosed", {});
    child.emit("message", { tabId: "A", type: "forget", watch: "1" });
  }
  assert.deepEqual(answers, [
    { accept: true, promptText: "사이트의 기본값" },
    { accept: false },
    { accept: true, promptText: "" },
  ]);
  dialogs.close();
});

test("확인 창을 보관하고 전달하는 모듈에는 파일 쓰기와 로그 출력 경로가 없다", () => {
  const source = readFileSync(
    new URL("../service/dialogs.ts", import.meta.url),
    "utf8",
  );
  assert.doesNotMatch(
    source,
    /\b(?:node:)?fs\b|console\.|process\.std(?:out|err)|action-log|writeFile/,
  );
});

test("CDP 메시지 파싱이나 탭 탐색과 확인 창 처리에 실패해도 해당 연결만 끊는다", async (t) => {
  const { once } = await import("node:events");
  const { WebSocketServer } = await import("ws");
  const { ScreenCdp: Connection } = await import("../service/stream-cdp.ts");
  const server = new WebSocketServer({ host: "127.0.0.1", port: 0 });
  await once(server, "listening");
  const life = new AbortController();
  t.after(() => {
    life.abort();
    for (const client of server.clients) client.terminate();
    server.close();
  });
  async function connect() {
    const connected = once(server, "connection");
    const { port } = server.address() as { port: number };
    const cdp = await Connection.connect("ws://127.0.0.1:" + port, life.signal);
    const [peer] = await connected;
    return { cdp, peer };
  }
  const healthy = await connect();
  const dialogs = new Dialogs();
  t.after(() => dialogs.close());
  for (const message of [
    "{",
    JSON.stringify({ method: "Target.targetCreated" }),
    JSON.stringify({ method: "Page.javascriptDialogOpening" }),
  ]) {
    const { cdp, peer } = await connect();
    if (message.includes("Page.")) dialogs.track("A", cdp);
    else
      cdp.event = () => {
        throw new Error("탐색 실패");
      };
    const lost = Promise.withResolvers<void>();
    const cleanup = cdp.lost;
    cdp.lost = () => {
      cleanup();
      lost.resolve();
    };
    peer.send(message);
    await lost.promise;
  }
  const received = Promise.withResolvers<string>();
  healthy.cdp.event = (method) => received.resolve(method);
  healthy.peer.send(
    JSON.stringify({ method: "Page.javascriptDialogClosed", params: {} }),
  );
  assert.equal(await received.promise, "Page.javascriptDialogClosed");
});
