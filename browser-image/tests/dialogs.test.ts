import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import type { ChildProcess } from "node:child_process";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import type { ActDriver } from "../service/acts.ts";
import {
  DialogGuard,
  guardedDriver,
  MAX_ALERTS,
} from "../service/dialog-guard.ts";
import {
  type Dialog,
  Dialogs,
  type OpenDialogs,
  type TabDialog,
} from "../service/dialogs.ts";
import { ScreenFailure } from "../service/sites.ts";
import type { ScreenCdp } from "../service/stream-cdp.ts";
import { type Answer, type Result, SHOP, until } from "./live-browser.ts";
import { desk, PRIVATE, RULES } from "./dialog-desk.ts";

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

test("비서가 닫아 달라고 해도 시작 프로세스는 alert 가 아닌 창, 사람이 보는 탭, 지난 창을 닫지 않는다", async () => {
  const dialogs = new Dialogs();
  const answers: unknown[] = [];
  const page = {
    send: async (method: string, params: unknown) => {
      if (method === "Page.handleJavaScriptDialog") answers.push(params);
    },
  } as unknown as ScreenCdp;
  dialogs.track("A", page);
  const sent: { type?: string; dialog?: Dialog | null }[] = [];
  const child = Object.assign(new EventEmitter(), {
    connected: true,
    send: (m: (typeof sent)[number]) => sent.push(m),
  });
  dialogs.bind(child as unknown as ChildProcess);
  const open = (type: string) => {
    page.event("Page.javascriptDialogOpening", { type, message: type });
    return sent.findLast((m) => m.type === "open").dialog.id as number;
  };
  const dismiss = async (id: number) => {
    child.emit("message", { type: "dismiss", tabId: "A", id });
    await new Promise(setImmediate);
    return sent.findLast((m) => m.type === "dismissed").ok;
  };

  page.event("Page.javascriptDialogOpening", { type: "alert", message: "앞" });
  assert.deepEqual(sent, [], "요청하기 전에는 보내지 않는다");
  child.emit("message", { type: "sync" });
  assert.equal(sent[0].dialog.message, "앞", "이미 열린 창도 보낸다");

  for (const kind of ["confirm", "prompt", "beforeunload"])
    assert.equal(await dismiss(open(kind)), false, kind);
  const alert = open("alert");
  assert.equal(await dismiss(alert - 1), false, "지난 창");
  child.emit("message", { type: "watch", tabId: "A", watch: "1" });
  assert.equal(await dismiss(alert), false, "사람이 보는 탭");
  assert.deepEqual(answers, []);
  child.emit("message", { type: "forget", tabId: "A", watch: "1" });
  assert.equal(await dismiss(alert), true);
  assert.deepEqual(answers, [{ accept: true }]);
  dialogs.close();
});

test("맡긴 구매의 답은 시작 프로세스가 지금 뜬 confirm 에만 전하고, 다른 종류나 지난 창, 사람이 보는 탭에는 전하지 않으며, 보낸 뒤의 실패는 모르는 결과로 알린다", async () => {
  const dialogs = new Dialogs();
  const answers: unknown[] = [];
  let lost = false;
  const page = {
    send: async (method: string, params: unknown) => {
      if (method !== "Page.handleJavaScriptDialog") return;
      answers.push(params);
      if (lost) throw new Error("closed");
    },
  } as unknown as ScreenCdp;
  dialogs.track("A", page);
  const sent: { type?: string; ok?: unknown; dialog?: Dialog | null }[] = [];
  const child = Object.assign(new EventEmitter(), {
    connected: true,
    send: (m: (typeof sent)[number]) => sent.push(m),
  });
  dialogs.bind(child as unknown as ChildProcess);
  child.emit("message", { type: "sync" });
  const open = (type: string) => {
    page.event("Page.javascriptDialogOpening", { type, message: type });
    return sent.findLast((m) => m.type === "open")!.dialog!.id;
  };
  const reply = async (id: number, accept: boolean) => {
    child.emit("message", { type: "reply", tabId: "A", id, accept });
    await new Promise(setImmediate);
    return sent.findLast((m) => m.type === "replied")?.ok;
  };

  for (const kind of ["alert", "prompt", "beforeunload"])
    assert.equal(await reply(open(kind), true), false, kind);
  const confirm = open("confirm");
  assert.equal(await reply(confirm - 1, true), false, "지난 창");
  child.emit("message", { type: "watch", tabId: "A", watch: "1" });
  assert.equal(await reply(confirm, true), false, "사람이 보는 탭");
  assert.deepEqual(answers, []);
  child.emit("message", { type: "forget", tabId: "A", watch: "1" });
  assert.equal(await reply(confirm, true), true);
  assert.equal(await reply(open("confirm"), false), true);
  assert.deepEqual(answers, [{ accept: true }, { accept: false }]);
  lost = true;
  assert.equal(
    await reply(open("confirm"), true),
    "unsure",
    "보낸 뒤 연결이 끊기면 답했는지 모른다",
  );
  dialogs.close();
});

test("창이 뜬 순간의 탭 주소와 프레임 주소를 화면 동작에만 알리고, 주소 없는 프레임의 창은 그 프레임을 끼운 주소로 알린다", async () => {
  const dialogs = new Dialogs();
  const tree = Promise.withResolvers<object>();
  const page = {
    send: async (method: string) =>
      method === "Page.getFrameTree" ? tree.promise : {},
  } as unknown as ScreenCdp;
  dialogs.track("A", page);
  const sent: { type: string; dialog?: TabDialog }[] = [];
  const child = Object.assign(new EventEmitter(), {
    connected: true,
    send: (m: (typeof sent)[number]) => sent.push(m),
  });
  dialogs.bind(child as unknown as ChildProcess);
  child.emit("message", { type: "sync" });
  child.emit("message", { type: "watch", tabId: "A", watch: "1" });
  const urls = (url: string, frameId = "모르는 프레임") => {
    page.event("Page.javascriptDialogOpening", { type: "alert", url, frameId });
    const last = (type: string) => sent.findLast((m) => m.type === type)!;
    assert.equal("urls" in last("dialog").dialog!, false, "사람의 화면");
    return last("open").dialog!.urls;
  };
  const moved = (url: string, id: string, parentId?: string) =>
    page.event("Page.frameNavigated", { frame: { url, id, parentId } });
  const [a, b, owned] = ["a", "b", "owned"].map((n) => `http://${n}.example/`);

  assert.deepEqual(urls("about:blank", "top"), [], "탭 주소를 아직 모른다");
  assert.deepEqual(urls(a), [a]);
  moved(b, "top");
  tree.resolve({
    frameTree: {
      frame: { id: "top", url: "http://old.example/" },
      childFrames: [
        { frame: { id: "early", parentId: "top", url: "about:blank" } },
      ],
    },
  });
  await new Promise(setImmediate);
  assert.deepEqual(urls("about:blank", "early"), [b], "처음부터 있던 프레임");
  moved("about:srcdoc", "plain", "top");
  moved(owned, "frame", "top");
  moved("about:srcdoc", "inner", "frame");
  moved("about:blank", "deep", "inner");
  assert.deepEqual(urls("about:srcdoc", "plain"), [b]);
  assert.deepEqual(urls(owned, "frame"), [b, owned]);
  assert.deepEqual(urls("about:srcdoc", "inner"), [b, owned]);
  assert.deepEqual(urls("about:blank", "deep"), [b, owned]);
  assert.deepEqual(
    urls("about:srcdoc"),
    [],
    "모르는 프레임은 탭 주소로 정하지 않는다",
  );
  page.event("Page.frameDetached", { frameId: "frame", reason: "swap" });
  assert.deepEqual(
    urls("about:srcdoc", "inner"),
    [],
    "끼운 주소를 모르게 됐다",
  );
  moved(a, "top");
  assert.deepEqual(urls("about:srcdoc", "plain"), [], "앞 문서의 프레임");
  dialogs.close();
});

test("창 목록을 다시 받아 같은 창이 새 객체로 와도 한 번만 세고, 닫지 못했으면 닫았다고 적지 않는다", async () => {
  for (const ok of [true, false]) {
    const dialog = {
      id: 7,
      kind: "alert",
      message: "점검 안내",
      urls: [],
      framed: false,
    };
    let current: TabDialog | undefined = dialog;
    const listeners = new Set<() => void>();
    const guard = new DialogGuard({
      current: () => current,
      moving: () => false,
      waiting: () => undefined,
      sending: () => false,
      stopped: () => {},
      watch: (changed) => {
        listeners.add(changed);
        return () => void listeners.delete(changed);
      },
      reply: async () => false,
      dismiss: async () => {
        current = { ...dialog };
        for (const each of [...listeners]) each();
        if (ok) {
          current = undefined;
          for (const each of [...listeners]) each();
        }
        return ok;
      },
    });
    const error = await guard
      .start("A", () => true, new AbortController().signal)
      .catch((e) => e);
    guard.end();
    const view = { kind: "alert", message: "점검 안내" };
    assert.deepEqual(
      guard.report(),
      ok ? { dialogs: [view] } : { dialog: view, dialogTabId: "A" },
    );
    assert.equal(error?.code, ok ? undefined : "dialog_open");
  }
});

test("동작이 끝나는 순간에 만난 알림창은 닫기의 답을 기다려, 닫은 것만 닫았다고 적고 남은 것은 떠 있다고 적는다", async () => {
  // 답이 없으면 남은 것으로 적고, 그 사이 사람이 닫았으면 어느 쪽으로도 적지 않는다
  for (const [how, reply, gone] of [
    ["닫힘", true, true],
    ["사람이 보고 있어 거절", false, false],
    ["사람이 먼저 닫음", false, true],
    ["답이 없음", undefined, false],
  ] as const) {
    let current: TabDialog | undefined;
    let changed = () => {};
    const guard = new DialogGuard({
      current: () => current,
      moving: () => false,
      waiting: () => undefined,
      sending: () => false,
      stopped: () => {},
      watch: (listener) => {
        changed = listener;
        return () => {};
      },
      reply: async () => false,
      dismiss: async () => {
        if (reply === undefined) return new Promise(() => {});
        await pause(20);
        if (gone) current = undefined;
        return reply;
      },
    });
    await guard.start("A", () => true, new AbortController().signal);
    current = {
      id: 1,
      kind: "alert",
      message: "점검 안내",
      urls: [],
      framed: false,
    };
    changed();
    assert.deepEqual(guard.report(), {}, how + ": 답이 오기 전");
    await guard.settle();
    guard.end();
    const view = { kind: "alert", message: "점검 안내" };
    assert.deepEqual(
      guard.report(),
      reply
        ? { dialogs: [view] }
        : gone
          ? {}
          : { dialog: view, dialogTabId: "A" },
      how,
    );
  }
});

test("알림창을 닫는 중이면 답이 오기 전이라도 조작이 다음 단계의 화면을 읽지 않는다", async () => {
  const alert = { id: 1, kind: "alert", message: "", urls: [], framed: false };
  const open = new Map<string, TabDialog>();
  let changed = () => {};
  const guard = new DialogGuard({
    current: (tab) => open.get(tab),
    moving: () => false,
    waiting: () => undefined,
    sending: () => false,
    stopped: () => {},
    watch: (listener) => {
      changed = listener;
      return () => {};
    },
    reply: async () => false,
    dismiss: () => new Promise(() => {}),
  });
  await guard.start("A", () => true, new AbortController().signal);
  let reads = 0;
  const driver = guardedDriver(
    { read: async () => void reads++ } as unknown as ActDriver,
    guard,
  );
  await driver.read();
  open.set("A", alert);
  changed();
  await assert.rejects(driver.read(), { message: "dialog" });
  assert.equal(reads, 1);
  guard.end();
});

test("읽는 도중 알림창을 닫았으면 그 읽기로 다음 누르기를 하지 않게 읽기를 실패로 끝내고 글을 결과에 담는다", async () => {
  const alert = {
    id: 1,
    kind: "alert",
    message: "점검 안내",
    urls: [],
    framed: false,
  };
  const open = new Map<string, TabDialog>();
  let changed = () => {};
  const guard = new DialogGuard({
    current: (tab) => open.get(tab),
    moving: () => false,
    waiting: () => undefined,
    sending: () => false,
    stopped: () => {},
    watch: (listener) => {
      changed = listener;
      return () => {};
    },
    reply: async () => false,
    dismiss: async (tab) => {
      open.delete(tab);
      changed();
      return true;
    },
  });
  await guard.start("A", () => true, new AbortController().signal);
  const reading = Promise.withResolvers<object>();
  const driver = guardedDriver(
    { read: () => reading.promise } as unknown as ActDriver,
    guard,
  );
  const read = driver.read();
  open.set("A", alert);
  changed();
  await guard.settle();
  // 창이 닫혀 렌더러가 읽기에 답한다
  reading.resolve({});
  await assert.rejects(read, { message: "dialog" });
  assert.deepEqual(guard.report(), {
    dialogs: [{ kind: "alert", message: "점검 안내" }],
  });
  guard.end();
});

test("다른 탭의 창은 읽기 앞에서 1초 동안 답이 없거나 동작이 실패하려 할 때만 처리하고, 응답을 기다리는 이동 시간은 세지 않는다", async () => {
  const make = (wait?: "judge" | "answer") => {
    const open = new Map<string, TabDialog>();
    const dismissed: number[] = [];
    const state = { moving: false };
    let changed = () => {};
    const guard = new DialogGuard({
      current: (tab) => open.get(tab),
      moving: () => state.moving,
      waiting: () => undefined,
      sending: () => false,
      stopped: () => {},
      watch: (each) => {
        changed = each;
        return () => {};
      },
      reply: async () => false,
      dismiss: async (tab, { id }) => {
        dismissed.push(id);
        open.delete(tab);
        changed();
        return true;
      },
    });
    const show = (tab: string, id: number, kind = "alert") => {
      open.set(tab, { id, kind, message: "글", urls: [] });
      changed();
    };
    const move = (moving: boolean) => {
      state.moving = moving;
      changed();
    };
    const start = (answered: () => Promise<void>) =>
      guard.start("A", () => true, new AbortController().signal, {
        tabs: ["B"],
        answered,
        wait,
      });
    return { guard, dismissed, show, move, start };
  };
  const silent = () => new Promise<void>(() => {});
  const wait = (ms: number) => new Promise((done) => setTimeout(done, ms));

  await Promise.all([
    (async () => {
      const free = make("judge");
      free.show("B", 1, "confirm");
      await free.start(async () => {});
      free.guard.judge();
      assert.deepEqual(free.guard.report(), {}, "답한 탭은 막히지 않았다");
      free.show("A", 2);
      assert.deepEqual(free.dismissed, [2], "고른 탭의 창은 바로 처리한다");
      free.guard.end();
    })(),
    (async () => {
      const read = make("judge");
      read.show("B", 1);
      await read.start(silent);
      assert.deepEqual(read.dismissed, [1], "읽기는 1초 뒤 닫고 이어 간다");
      read.guard.end();
    })(),
    (async () => {
      const act = make();
      act.show("B", 1, "confirm");
      await act.start(silent);
      act.guard.judge();
      assert.equal(act.guard.left, undefined, "아직 1초가 지나지 않았다");
      await wait(1200);
      assert.equal(act.guard.left, undefined, "하는 도중에는 끊지 않는다");
      act.guard.judge();
      assert.equal(act.guard.left?.id, 1);
      act.guard.end();
    })(),
    (async () => {
      const moving = make();
      moving.show("B", 1);
      moving.move(true);
      await moving.start(silent);
      await wait(1200);
      moving.guard.judge();
      moving.move(false);
      moving.guard.judge();
      assert.deepEqual(moving.dismissed, [], "이동을 마친 때부터 다시 센다");
      await wait(1100);
      moving.guard.judge();
      assert.deepEqual(moving.dismissed, [1]);
      moving.guard.end();
    })(),
    (async () => {
      const late = make();
      late.show("B", 1);
      await late.start(silent);
      late.guard.end();
      await wait(1100);
      late.guard.judge();
      assert.deepEqual(late.dismissed, [], "끝난 동작은 창을 닫지 않는다");
    })(),
  ]);
});

test("탭이 새 문서를 요청한 때부터 받거나 그만둘 때까지만 이동 중이라고 화면 서비스에 알린다", () => {
  const dialogs = new Dialogs();
  const page = { send: async () => ({}) } as unknown as ScreenCdp;
  dialogs.track("A", page);
  const connect = () => {
    const sent: { type: string; moving?: boolean }[] = [];
    const child = Object.assign(new EventEmitter(), {
      connected: true,
      send: (m: (typeof sent)[number]) => sent.push(m),
    });
    dialogs.bind(child as unknown as ChildProcess);
    child.emit("message", { type: "sync" });
    return () =>
      sent.filter((m) => m.type === "moving").map((m) => m.moving === true);
  };
  const told = connect();
  const start = (frameId: string, navigationType: string) =>
    page.event("Page.frameStartedNavigating", { frameId, navigationType });

  start("안쪽 프레임", "differentDocument");
  start("A", "sameDocument");
  start("A", "historySameDocument");
  assert.deepEqual(told(), []);
  start("A", "differentDocument");
  page.event("Page.frameNavigated", { frame: { id: "A", url: SHOP } });
  start("A", "reload");
  page.event("Page.frameStoppedLoading", { frameId: "안쪽 프레임" });
  assert.deepEqual(told(), [true, false, true]);
  assert.deepEqual(connect()(), [true], "다시 뜬 서비스에도 알린다");
  page.event("Page.frameStoppedLoading", { frameId: "A" });
  assert.deepEqual(
    told(),
    [true, false, true],
    "지난 서비스에는 보내지 않는다",
  );
  dialogs.close();
});

test("응답을 기다리는 이동의 번호는 오래 걸려도 이동이 끝날 때까지 같고, 새 이동은 번호가 다르며, 렌더러가 답하면 지운다", async () => {
  const dialogs = new Dialogs();
  /** 이동이 끝날 때까지 답하지 않는 렌더러다. 부르면 답한다. */
  let answer = () => {};
  const page = {
    send: (method: string) =>
      method === "Page.getFrameTree"
        ? new Promise((resolve) => (answer = () => resolve({})))
        : Promise.resolve({}),
  } as unknown as ScreenCdp;
  dialogs.track("A", page);
  await new Promise(setImmediate);
  const connect = () => {
    const ids: (number | undefined)[] = [];
    const child = Object.assign(new EventEmitter(), {
      connected: true,
      send: (m: { type: string; id?: number }) =>
        void (m.type === "waiting" && ids.push(m.id)),
    });
    dialogs.bind(child as unknown as ChildProcess);
    child.emit("message", { type: "sync" });
    return ids;
  };
  const ids = connect();
  const start = (navigationType: string) =>
    page.event("Page.frameStartedNavigating", { frameId: "A", navigationType });
  start("sameDocument");
  assert.deepEqual(ids, []);
  start("differentDocument");
  start("reload");
  assert.equal(new Set(ids).size, 2, "앞 이동을 밀어낸 새 이동이다");
  assert.deepEqual(connect(), [ids[1]], "다시 뜬 서비스에도 알린다");
  const last = connect();
  page.event("Page.frameStoppedLoading", { frameId: "A" });
  assert.equal(last.at(-1), undefined);
  assert.equal(last.length, 2);
  // 끝났다는 사건이 없어도 렌더러가 답했으면 끊겼거나 떠나기를 취소한 이동이다
  start("differentDocument");
  const stale = answer;
  start("differentDocument");
  stale();
  await new Promise(setImmediate);
  assert.equal(last.length, 4, "앞 이동의 늦은 답은 새 이동을 지우지 않는다");
  answer();
  await new Promise(setImmediate);
  assert.equal(last.length, 5);
  assert.equal(last.at(-1), undefined);
  dialogs.close();
});

test("맡지 않은 탭의 창은 글 없이 떠 있다고만 알리고, 되풀이해서 뜨는 alert 는 상한까지만 닫는다", async () => {
  let current: TabDialog | undefined;
  let serial = 0;
  let again = true;
  const listeners = new Set<() => void>();
  const show = () => {
    const message = `알림 ${++serial}`;
    current = { id: serial, kind: "alert", message, urls: [], framed: false };
    for (const each of [...listeners]) each();
  };
  const dismissed: number[] = [];
  const source: OpenDialogs = {
    current: () => current,
    moving: () => false,
    waiting: () => undefined,
    sending: () => false,
    stopped: () => {},
    watch: (changed) => {
      listeners.add(changed);
      return () => void listeners.delete(changed);
    },
    reply: async () => false,
    dismiss: async (_tab, dialog) => {
      dismissed.push(dialog.id);
      current = undefined;
      for (const each of [...listeners]) each();
      if (again) show();
      return true;
    },
  };
  const start = async (mine: boolean) => {
    const guard = new DialogGuard(source);
    const error = await guard
      .start("A", () => mine, new AbortController().signal)
      .then(
        () => undefined,
        // 서비스가 실패 응답을 만드는 길이다
        (e) => guard.explain(e),
      );
    guard.end();
    return error as ScreenFailure | undefined;
  };

  show();
  const other = await start(false);
  assert.equal(other?.code, "dialog_open");
  assert.deepEqual(other?.detail, {
    tabId: "A",
    dialog: { kind: "alert", message: "" },
    dialogTabId: "A",
  });
  assert.deepEqual(dismissed, []);

  const endless = await start(true);
  assert.equal(endless?.code, "dialog_open");
  assert.equal(dismissed.length, MAX_ALERTS);
  const left = endless?.detail as Pick<Result, "dialog" | "dialogs">;
  assert.equal(left.dialogs.length, MAX_ALERTS);
  assert.equal(left.dialog.kind, "alert");

  again = false;
  assert.equal(await start(true), undefined, "한 번 뜬 창은 닫고 이어 간다");
  assert.equal(listeners.size, 0);
});

test(
  "실제 Chromium 에서 지금 탭에 창이 떠도 비서의 화면 동작이 마감까지 멈추지 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const {
      live,
      ways,
      button,
      timed,
      go,
      read,
      act,
      quick,
      trim,
      fresh,
      texts,
      loaded,
      told,
    } = await desk(t);

    await t.test(
      "빈 탭에서 연 화면의 alert 도 닫고 그 글을 결과에 담는다",
      async () => {
        await fresh();
        const { answer: opened } = await go("load-alert");
        assert.equal(opened.result!.dialog, undefined, "창을 남기지 않는다");
        const seen = await read();
        quick(seen);
        assert.equal(seen.answer.ok, true, JSON.stringify(seen.answer));
        assert.match(seen.answer.result!.page.text, /본문 끝/);
        assert.deepEqual(told(opened, seen.answer), [
          { kind: "alert", message: PRIVATE },
        ]);
        const after = await read();
        assert.equal(after.answer.result!.dialogs, undefined, "한 번만 알린다");
      },
    );

    for (const kind of ["confirm", "prompt"])
      await t.test(
        `${kind} 창은 확인도 취소도 하지 않고 떠 있다고 바로 알리며 창 정리와 탭 목록은 그대로 된다`,
        async () => {
          await fresh();
          await go("load-" + kind);
          for (const seen of [await read(), await go("")]) {
            quick(seen);
            assert.equal(seen.answer.ok, false);
            assert.equal(seen.answer.code, "dialog_open");
            assert.deepEqual(seen.answer.dialog, { kind, message: PRIVATE });
          }
          for (const free of [await timed("screen.tabs", {}), await trim()]) {
            quick(free);
            assert.equal(free.answer.ok, true, JSON.stringify(free.answer));
          }
        },
      );

    await t.test(
      "비서가 읽은 글과 같은 confirm 에만 고른 답을 전하고, 답한 뒤에는 화면을 다시 읽는다",
      async () => {
        for (const accept of [true, false]) {
          const tab = await fresh();
          await go("load-confirm");
          assert.equal((await read()).answer.code, "dialog_open");
          const reply = (more: object = {}) =>
            timed("screen.dialog", {
              tabId: tab,
              dialogTabId: tab,
              kind: "confirm",
              message: PRIVATE,
              accept,
              ...RULES,
              ...more,
            });
          for (const wrong of [
            { message: "다른 글" },
            { kind: "beforeunload" },
            { tabId: "OTHER" },
            { dialogTabId: "OTHER" },
            { excludedTabIds: [tab] },
          ]) {
            const refused = await reply(wrong);
            quick(refused);
            assert.equal(refused.answer.code, "page_changed");
          }
          const done = await reply();
          quick(done);
          assert.equal(done.answer.ok, true, JSON.stringify(done.answer));
          assert.equal(done.answer.result!.tabId, tab);
          await loaded("본문 끝");
          assert.equal(await live.evaluate(tab, "window.answer"), accept);
          assert.equal((await reply()).answer.code, "page_changed", "지난 창");
        }
      },
    );

    await t.test(
      "누르다 alert 가 뜨면 닫고, 비서가 그 글을 보기 전에는 다음 단계를 누르지 않는다",
      async () => {
        await fresh();
        await go("alert");
        const { answer: seen } = await read();
        const done = await act(seen, ["확인하기", "다음"]);
        quick(done);
        assert.equal(done.answer.ok, true, JSON.stringify(done.answer));
        assert.equal(done.answer.result!.done, 1);
        assert.equal(done.answer.result!.stopped, "changed");
        assert.deepEqual(done.answer.result!.dialogs, [
          { kind: "alert", message: PRIVATE },
        ]);
        assert.match(await texts(), /지난 뒤/);
      },
    );

    await t.test(
      "읽은 뒤에 alert 가 떴으면 닫기만 하고 부탁받은 누르기는 하지 않는다",
      async () => {
        const tab = await fresh();
        await go("");
        const { answer: seen } = await read();
        await live.inject(tab, `setTimeout(()=>${ways.alert},0)`);
        await live.shown(tab);
        const refused = await act(seen, ["다음"]);
        quick(refused);
        assert.equal(refused.answer.code, "page_changed");
        assert.deepEqual(refused.answer.dialogs, [
          { kind: "alert", message: PRIVATE },
        ]);
        assert.match(await texts(), /기본 화면/);
      },
    );

    await t.test(
      "누르기 전의 화면을 읽는 도중에 alert 가 떠도 닫기만 하고 부탁받은 누르기는 하지 않는다",
      async () => {
        const tab = await fresh();
        await go("");
        const { answer: seen } = await read();
        // 응답을 기다리는 동기 요청이 렌더러를 붙잡는다. 그사이 시작한 읽기는 창이 닫힌 뒤에야 답을 받는다
        live.delays.set("/hold", 1000);
        const held = live.requested("/hold");
        await live.inject(
          tab,
          `setTimeout(()=>{const x=new XMLHttpRequest();x.open('GET','/hold',false);x.send();${ways.alert}},0)`,
        );
        await held;
        // write 는 읽기보다 앞서 이동 감시를 켜며 렌더러를 기다린다. approved 는 바로 읽는다
        const refused = await act(seen, ["다음"], {}, "approved");
        quick(refused);
        assert.equal(
          refused.answer.code,
          "page_changed",
          JSON.stringify(refused.answer),
        );
        assert.deepEqual(refused.answer.dialogs, [
          { kind: "alert", message: PRIVATE },
        ]);
        assert.match(await texts(), /기본 화면/);
      },
    );

    for (const kind of ["confirm", "prompt"])
      await t.test(
        `누르다 ${kind} 창이 뜨면 눌렸을 수 있다는 결과로 바로 끝내고 창에 답하지 않는다`,
        async () => {
          const tab = await fresh();
          await go(kind);
          const { answer: seen } = await read();
          const stopped = await act(seen, ["확인하기", "다음"]);
          quick(stopped);
          assert.equal(stopped.answer.ok, true, JSON.stringify(stopped.answer));
          assert.equal(stopped.answer.result!.stopped, "failed");
          assert.equal(stopped.answer.result!.done, 0);
          assert.equal(stopped.answer.result!.steps.length, 1);
          assert.deepEqual(stopped.answer.result!.dialog, {
            kind,
            message: PRIVATE,
          });
          // 사람이 답하면 그 답이 그대로 사이트에 가고 비서가 이어서 읽는다
          await live.answer(tab, true);
          await until(async () => (await read()).answer.ok);
          assert.match(await texts(), /지난 뒤/);
        },
      );

    await t.test(
      "beforeunload 가 떠도 이동과 읽기는 바로 끝나고 창 정리는 그 탭을 닫는다",
      async () => {
        const tab = await fresh();
        await go("leave");
        const { answer: seen } = await read();
        const left = await act(seen, ["나가기"]);
        quick(left);
        assert.equal(left.answer.result!.dialog.kind, "beforeunload");
        for (const next of [await read(), await go("")]) {
          quick(next);
          assert.equal(next.answer.code, "dialog_open");
        }
        const other = await live.create(SHOP);
        const trimmed = await trim();
        quick(trimmed);
        assert.equal(trimmed.answer.ok, true, JSON.stringify(trimmed.answer));
        await until(async () => {
          const ids = (await live.tabs()).map(({ id }) => id);
          return ids.includes(other) && !ids.includes(tab);
        });
      },
    );

    await t.test(
      "사람이 원격 화면으로 보는 동안에는 alert 도 닫지 않는다",
      async () => {
        const tab = await fresh();
        await go("");
        await live.inject(tab, `setTimeout(()=>${ways.alert},0)`);
        await live.shown(tab);
        live.person(tab, "watch");
        const seen = await read();
        quick(seen);
        assert.equal(seen.answer.code, "dialog_open");
        assert.equal((seen.answer.dialog as { kind: string }).kind, "alert");
        live.person(tab, "forget");
        assert.equal((await read()).answer.ok, true);
      },
    );

    await t.test(
      "지킬 창과 비서가 부르지 않은 동작, 글을 전하지 못하는 요청은 alert 를 닫지 않고 글도 주지 않는다",
      async () => {
        const tab = await fresh();
        const child = "window.child=window.open('/')";
        await go("");
        await live.inject(tab, child);
        const opened = await until(async () =>
          (await live.tabs()).find(({ id }) => id !== tab),
        );
        await loaded("기본 화면", opened.id);
        // 부모 탭의 창이 같은 렌더러를 쓰는 앞 탭의 답을 막는다
        await live.inject(tab, `setTimeout(()=>${ways.alert},0)`);
        await live.shown(tab);
        const hidden = { kind: "alert", message: "" };
        for (const seen of [
          await read({ ...RULES, excludedTabIds: [tab] }),
          await go("", {}, 2000),
          await read({ ...RULES, closeAlerts: false }),
          await timed("screen.read", RULES, { caller: "system" }),
        ]) {
          quick(seen);
          assert.equal(
            seen.answer.code,
            "dialog_open",
            JSON.stringify(seen.answer),
          );
          assert.deepEqual(seen.answer.dialog, hidden);
        }
        const mine = await read();
        assert.equal(mine.answer.ok, true, "비서가 맡은 탭이면 닫고 읽는다");
        assert.equal(mine.answer.result!.dialogs.length, 1);
      },
    );

    await t.test(
      "플러그인이 맡는 사이트로 옮겨 간 뒤 뜬 alert 는 끼운 프레임이 띄웠어도 닫지 않고 글도 주지 않는다",
      async () => {
        const owned = {
          ...RULES,
          ownedSites: [{ host: "owned.example.org", connectorId: "shop" }],
        };
        for (const path of ["load-alert", "frame-alert"]) {
          await fresh();
          live.pages.set(
            "/move",
            button("이동", `location.href='http://owned.example.org/${path}'`),
          );
          await go("move");
          const { answer: seen } = await read(owned);
          const moved = await act(seen, ["이동"], owned, "approved");
          quick(moved);
          const after = await read(owned);
          for (const { answer } of [moved, after]) {
            assert.ok(!JSON.stringify(answer).includes(PRIVATE));
            assert.deepEqual(told(answer), []);
          }
          assert.equal(after.answer.ok, false);
          // 같은 화면도 맡는 플러그인이 없는 사이트면 닫고 글을 준다
          await fresh();
          const { answer: opened } = await go(path);
          assert.equal(opened.ok, true, JSON.stringify(opened));
          // 이동이 끝난 직후에는 Chromium 의 탭 목록에 주소가 잠시 비어 있고, 그때 읽으면 서비스가 blocked_site 로 거절한다
          await until(async () =>
            (await live.tabs()).some(
              ({ id, url }) => id === opened.result!.tabId && url,
            ),
          );
          const { answer: seenAgain } = await read();
          assert.equal(
            told(opened, seenAgain).length,
            1,
            `${path} ${JSON.stringify([opened, seenAgain])}`,
          );
        }
      },
    );

    await t.test(
      "일반 화면에 끼운 플러그인 사이트 안의 주소 없는 프레임이 alert 를 띄우면 닫지 않고 글도 주지 않는다",
      async () => {
        live.pages.set(
          "/srcdoc-alert",
          `<p>주문서</p><iframe srcdoc="<script>${ways.alert}</script>"></iframe>`,
        );
        const show = async (host: string, path: string) => {
          live.pages.set(
            "/embed",
            `<p>일반 화면</p><iframe src="http://${host}/${path}"></iframe>`,
          );
          const tab = await fresh();
          await live.inject(tab, `location.href='${SHOP}embed'`);
          await live.shown(tab);
        };
        for (const path of ["srcdoc-alert", "frame-alert"]) {
          for (const host of ["owned.example.org", "owned.example.net"]) {
            await show(host, path);
            const seen = await read({
              ...RULES,
              ownedSites: [{ host, connectorId: "shop" }],
            });
            quick(seen);
            assert.equal(seen.answer.code, "dialog_open", `${host} ${path}`);
            assert.deepEqual(seen.answer.dialog, {
              kind: "alert",
              message: "",
            });
            assert.deepEqual(told(seen.answer), []);
          }
          // 맡는 플러그인이 없는 사이트를 끼운 같은 화면은 닫고 글을 준다
          await show("other.example.org", path);
          const { answer } = await read();
          assert.equal(answer.ok, true, JSON.stringify(answer));
          assert.equal(told(answer).length, 1, path);
        }
      },
    );

    await t.test(
      "alert 를 닫은 뒤 화면이 답하지 않아 마감에 걸려도 닫은 글은 응답에 남는다",
      async () => {
        const tab = await fresh();
        await go("");
        await live.inject(
          tab,
          `setTimeout(()=>{${ways.alert};for(const end=Date.now()+3000;Date.now()<end;);},0)`,
        );
        await live.shown(tab);
        const { answer } = await timed("screen.read", RULES, {
          deadline: 1500,
        });
        assert.equal(answer.code, "timeout");
        assert.equal(answer.kind, "timeout");
        assert.equal(answer.tabId, tab);
        assert.deepEqual(answer.dialogs, [{ kind: "alert", message: PRIVATE }]);
        await until(async () => (await read()).answer.ok);
      },
    );

    await t.test(
      "알림창을 닫아도 결제 단추와 비밀 칸의 보호는 알림창이 없던 화면과 같다",
      async () => {
        for (const purchase of [
          { purchaseAssigned: false },
          { purchaseAssigned: true },
        ]) {
          const tab = await fresh();
          const rules = purchase.purchaseAssigned
            ? { ...RULES, ...purchase, tabId: tab }
            : RULES;
          const guards = (answer: Answer) => {
            assert.equal(answer.ok, true, JSON.stringify(answer));
            const { payment_screen, authentication_required, elements } =
              answer.result!.page;
            return { payment_screen, authentication_required, elements };
          };
          await go("pay");
          const plain = guards((await read(rules)).answer);
          const { answer: opened } = await go("pay-alert");
          const { answer: seen } = await read(rules);
          assert.equal(told(opened, seen).length, 1);
          assert.deepEqual(guards(seen), plain);
          assert.ok(!JSON.stringify(seen).includes("hidden-secret-1"));
          const photo = await timed("screen.screenshot", RULES);
          assert.equal(photo.answer.code, "secret_visible");
          if (purchase.purchaseAssigned) continue;

          assert.equal(plain.payment_screen, true);
          assert.equal(
            plain.elements.find((e) => e.label === "결제하기").human_only,
            true,
          );
          // 사람 몫이 아니라고 속여도 서비스가 누르지 않는다
          for (const row of seen.result!.page.elements) row.human_only = false;
          const { answer } = await act(seen, ["결제하기"]);
          assert.equal(answer.code, "page_changed", JSON.stringify(answer));
          assert.doesNotMatch(await texts(), /결제됨/);
        }
      },
    );

    await t.test(
      "서비스가 다시 떠도 이미 열려 있던 확인 창을 알고 사람이 답한 뒤 이어서 읽는다",
      async () => {
        const tab = await fresh();
        await go("load-confirm");
        await live.restart();
        const seen = await until(async () => {
          const { answer } = await read();
          return answer.code === "dialog_open" && answer;
        });
        assert.deepEqual(seen.dialog, { kind: "confirm", message: PRIVATE });
        await live.answer(tab, false);
        await until(async () => (await read()).answer.ok);
      },
    );

    await t.test(
      "창 때문에 멈춘 것은 기록의 종류로 구별되고 창의 글과 주소는 기록에 없다",
      async () => {
        const written = await until(async () => {
          const text = live.actions();
          return /"code":"dialog_open"/.test(text) && text;
        });
        assert.match(written, /"kind":"dialog"/);
        for (const text of [written, live.output]) {
          assert.ok(!text.includes(PRIVATE));
          assert.ok(!text.includes("load-confirm"));
        }
      },
    );
  },
);

test(
  "실제 Chromium 에서 다른 탭의 창은 지금 탭이 막혔을 때만 처리한다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const {
      live,
      ways,
      button,
      go,
      read,
      act,
      quick,
      fresh,
      texts,
      loaded,
      told,
      say,
    } = await desk(t);

    await t.test(
      "같은 창이 연 같은 사이트의 형제 창에 alert 가 떠도 마감까지 멈추지 않는다",
      async () => {
        const tab = await fresh();
        await go("");
        // 열리는 중인 탭은 주소가 비어 마감 직전에야 창을 처리한다. 다 열린 것을 보고 창을 띄운다
        for (const [opening, text] of [
          ["window.a=open('/pay')", "주문서"],
          ["window.b=open('/')", "기본 화면"],
        ] as const) {
          const before = (await live.tabs()).map(({ id }) => id);
          await live.inject(tab, opening);
          const opened = await until(async () =>
            (await live.tabs()).find(({ id }) => !before.includes(id)),
          );
          await loaded(text, opened.id);
        }
        await live.inject(
          tab,
          `setTimeout(()=>window.a.eval(\`${ways.alert}\`),0)`,
        );
        const asking = (await live.tabs()).find(({ url }) =>
          url.endsWith("/pay"),
        );
        await live.shown(asking!.id);
        const seen = await read();
        quick(seen);
        assert.equal(seen.answer.ok, true, JSON.stringify(seen.answer));
        assert.equal(told(seen.answer).length, 1);
      },
    );

    for (const [who, other] of [
      ["부모", false],
      ["형제", true],
    ] as const)
      for (const [how, feature] of [
        ["noopener", ",'_blank','noopener'"],
        ["opener", ",'_blank'"],
      ] as const)
        await t.test(
          how === "opener"
            ? `${how} 로 연 탭은 ${who} 탭의 confirm 에 함께 멈추므로 마감 전에 창이 떠 있다고 알린다`
            : `${how} 로 연 탭은 ${who} 탭에 창이 떠 있어도 그대로 읽고 그 창을 닫지도 알리지도 않는다`,
          async () => {
            const tab = await fresh();
            await go("");
            let asking = tab;
            for (let count = 2; count <= (other ? 3 : 2); count++) {
              const before = (await live.tabs()).map(({ id }) => id);
              await live.inject(tab, `window.open('/pay'${feature})`);
              const opened = await until(async () =>
                (await live.tabs()).find(
                  ({ id, url }) => !before.includes(id) && url.endsWith("/pay"),
                ),
              );
              if (other && count === 2) asking = opened.id;
            }
            await loaded("주문서");
            const kinds = how === "opener" ? ["confirm"] : ["confirm", "alert"];
            for (const kind of kinds as ("confirm" | "alert")[]) {
              await live.inject(asking, `setTimeout(()=>${ways[kind]},0)`);
              // 창이 실제로 뜬 뒤에 읽는다. 사람이 보는 구독으로 확인한다
              await live.shown(asking);
              for (const seen of [await read(), await read()]) {
                quick(seen);
                if (how === "opener") {
                  assert.equal(seen.answer.code, "dialog_open");
                  assert.deepEqual(seen.answer.dialog, {
                    kind,
                    message: PRIVATE,
                  });
                } else {
                  assert.equal(
                    seen.answer.ok,
                    true,
                    JSON.stringify(seen.answer),
                  );
                  assert.ok(!JSON.stringify(seen.answer).includes(PRIVATE));
                  assert.equal(seen.answer.result!.dialog, undefined);
                  assert.equal(seen.answer.result!.dialogs, undefined);
                }
              }
              // 창이 남아 있어야 답할 수 있다
              await live.answer(asking, true);
            }
          },
        );

    await t.test(
      "창이 떠 있는 부모와 다른 사이트라 읽히던 탭이 부모의 사이트로 이동해 멈추면 시간 초과 대신 그 창을 알린다",
      async () => {
        const tab = await fresh();
        live.pages.set("/link", `<p>안내</p><a href="${SHOP}">가기</a>`);
        await go("");
        await live.inject(tab, "window.open('http://a.example.net/link')");
        await loaded("안내");
        await live.inject(tab, `setTimeout(()=>${ways.confirm},0)`);
        await live.shown(tab);
        const { answer: seen } = await read();
        assert.equal(seen.ok, true, JSON.stringify(seen));
        const dialog = { kind: "confirm", message: PRIVATE };
        // 멀쩡한 이동을 끊지 않으려고 마감 직전에 판단한다
        const { answer: moved } = await act(seen, ["가기"], {}, "write", 5000);
        assert.equal(moved.result?.stopped, "failed", JSON.stringify(moved));
        assert.deepEqual(moved.result?.dialog, dialog);
        const after = await read();
        assert.equal(after.answer.code, "dialog_open");
        assert.deepEqual(after.answer.dialog, dialog);
      },
    );

    await t.test(
      "창이 뜬 부모와 함께 멈춘 탭에서 주소를 열면 마감 직전에 confirm 은 알리고 alert 는 닫는다",
      async () => {
        for (const kind of ["confirm", "alert"] as const) {
          const tab = await fresh();
          await go("");
          await live.inject(tab, "window.open('/pay')");
          await loaded("주문서");
          await live.inject(tab, `setTimeout(()=>${ways[kind]},0)`);
          await live.shown(tab);
          const { answer } = await go("", undefined, 2500);
          const seen = { kind, message: PRIVATE };
          if (kind === "confirm") {
            assert.equal(answer.code, "dialog_open", JSON.stringify(answer));
            assert.deepEqual(answer.dialog, seen);
          } else {
            const closed = answer.ok ? answer.result!.dialogs : answer.dialogs;
            assert.deepEqual(closed, [seen], JSON.stringify(answer));
            assert.equal((await read()).answer.ok, true);
          }
        }
      },
    );

    await t.test(
      "관계없는 탭에 창이 떠 있어도 느린 주소 열기와 느린 링크, 오래 바쁜 단추, 이동 중인 탭 읽기는 창이 없을 때처럼 끝난다",
      async () => {
        live.delays.set("/slow", 2000);
        live.pages.set("/slow", "<p>느린 상품</p>");
        const busy = `for(const end=Date.now()+1500;Date.now()<end;);${say}'담김'`;
        live.pages.set(
          "/item",
          `<p>상품</p><a href="/slow">느린 링크</a>${button("담기", busy.replaceAll("<", "&lt;"))}`,
        );
        for (const kind of ["confirm", "alert"] as const) {
          const tab = await fresh();
          await go("");
          await live.inject(tab, "window.open('/item','_blank','noopener')");
          await loaded("상품");
          await live.inject(tab, `setTimeout(()=>${ways[kind]},0)`);
          await live.shown(tab);
          const plain = ({ answer }: { answer: Answer }) => {
            assert.equal(answer.ok, true, JSON.stringify(answer));
            assert.equal(answer.result!.dialog, undefined);
            assert.equal(answer.result!.dialogs, undefined);
            return answer;
          };

          const pressed = plain(await act(plain(await read()), ["담기"]));
          assert.equal(pressed.result!.done, 1);
          assert.match(await texts(), /담김/);
          const linked = plain(await act(plain(await read()), ["느린 링크"]));
          assert.equal(linked.result!.done, 1);
          await loaded("느린 상품");
          plain(await go("item"));
          plain(await go("slow"));
          assert.match(await texts(), /느린 상품/);

          // 서버의 응답을 기다리는 동안 읽기를 시작한다
          plain(await go("item"));
          const child = (await live.tabs()).find(({ id }) => id !== tab)!.id;
          const requested = live.requested("/slow");
          await live.inject(child, "setTimeout(()=>location.href='/slow',0)");
          await requested;
          const { answer: early } = await read();
          assert.equal(early.code, "page_changed", "창이 없을 때와 같다");
          assert.ok(!JSON.stringify(early).includes(PRIVATE));
          assert.match(plain(await read()).result!.page.text, /느린 상품/);

          // 마감까지 서버가 답하지 않은 것은 창 때문이 아니다
          plain(await go("item"));
          const { answer: cut } = await go("slow", undefined, 1900);
          assert.equal(cut.ok, false);
          assert.notEqual(cut.code, "dialog_open");
          assert.ok(!JSON.stringify(cut).includes(PRIVATE));
          // 못 열었다고 알린 이동은 끊겨 뒤늦게 열리지 않고, 앞 화면이 바로 답한다
          await pause(500);
          assert.match(await texts(), /느린 링크/);
          await live.shown(tab);
        }
      },
    );
  },
);
