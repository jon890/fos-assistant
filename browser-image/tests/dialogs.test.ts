import assert from "node:assert/strict";
import { EventEmitter } from "node:events";
import type { ChildProcess } from "node:child_process";
import { readFileSync } from "node:fs";
import { test } from "node:test";
import { DialogGuard, MAX_ALERTS } from "../service/dialog-guard.ts";
import {
  type Dialog,
  Dialogs,
  type OpenDialogs,
  type TabDialog,
} from "../service/dialogs.ts";
import { ScreenFailure } from "../service/sites.ts";
import type { ScreenCdp } from "../service/stream-cdp.ts";
import {
  type Answer,
  LiveBrowser,
  type Result,
  SHOP,
  until,
} from "./live-browser.ts";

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
    const dialog = { id: 7, kind: "alert", message: "점검 안내", urls: [] };
    let current: TabDialog | undefined = dialog;
    const listeners = new Set<() => void>();
    const guard = new DialogGuard({
      current: () => current,
      watch: (changed) => {
        listeners.add(changed);
        return () => void listeners.delete(changed);
      },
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
      .start("A", ["A"], () => true, new AbortController().signal)
      .catch((e) => e);
    guard.end();
    const view = { kind: "alert", message: "점검 안내" };
    assert.deepEqual(
      guard.report(),
      ok ? { dialogs: [view] } : { dialog: view },
    );
    assert.equal(error?.code, ok ? undefined : "dialog_open");
  }
});

test("다른 탭의 창은 고른 탭이 답하지 않을 때만 처리하고, 끝난 동작은 늦게 온 답으로 창을 닫지 않는다", async () => {
  const never = new AbortController().signal;
  const make = () => {
    const open = new Map<string, TabDialog>();
    const dismissed: number[] = [];
    let changed = () => {};
    const guard = new DialogGuard({
      current: (tab) => open.get(tab),
      watch: (each) => {
        changed = each;
        return () => {};
      },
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
    return { guard, dismissed, show };
  };
  const start = (guard: DialogGuard, answers: () => Promise<boolean>) =>
    guard.start("A", ["A", "B"], () => true, never, answers);

  const free = make();
  let asked = 0;
  free.show("B", 1, "confirm");
  await start(free.guard, async () => ++asked > 0);
  free.show("B", 1, "confirm");
  free.show("B", 2);
  await new Promise(setImmediate);
  assert.equal(asked, 2, "창마다 한 번만 묻는다");
  assert.deepEqual(free.guard.report(), {});
  free.show("A", 3);
  assert.deepEqual(free.dismissed, [3], "고른 탭의 창은 묻지 않고 처리한다");

  const blocked = make();
  blocked.show("B", 1);
  await start(blocked.guard, async () => false);
  assert.deepEqual(blocked.dismissed, [1]);
  blocked.show("B", 2, "confirm");
  await new Promise(setImmediate);
  assert.equal(blocked.guard.left?.id, 2);

  const late = make();
  const answer = Promise.withResolvers<boolean>();
  await start(late.guard, () => answer.promise);
  late.show("B", 1);
  late.guard.end();
  answer.resolve(false);
  await new Promise(setImmediate);
  assert.deepEqual(late.dismissed, []);
  assert.deepEqual(late.guard.report(), {});
});

test("맡지 않은 탭의 창은 글 없이 떠 있다고만 알리고, 되풀이해서 뜨는 alert 는 상한까지만 닫는다", async () => {
  let current: TabDialog | undefined;
  let serial = 0;
  let again = true;
  const listeners = new Set<() => void>();
  const show = () => {
    const message = `알림 ${++serial}`;
    current = { id: serial, kind: "alert", message, urls: [] };
    for (const each of [...listeners]) each();
  };
  const dismissed: number[] = [];
  const source: OpenDialogs = {
    current: () => current,
    watch: (changed) => {
      listeners.add(changed);
      return () => void listeners.delete(changed);
    },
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
      .start("A", ["A"], () => mine, new AbortController().signal)
      .then(
        () => undefined,
        (e) => e,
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

const RULES = {
  ownedSites: [],
  excludedTabIds: [] as string[],
  busyRootTabIds: { relay: [], login: [] },
  closeAlerts: true,
};
const PRIVATE = "사이트가 쓴 비공개 글";

test(
  "실제 Chromium 에서 확인 창이 떠도 비서의 화면 동작이 마감까지 멈추지 않는다",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const live = await LiveBrowser.start();
    t.after(() => live.stop());
    const ways = {
      alert: `alert('${PRIVATE}')`,
      confirm: `window.answer=confirm('${PRIVATE}')`,
      prompt: `window.answer=prompt('${PRIVATE}','기본값')`,
    };
    const button = (name: string, script: string) =>
      `<button onclick="${script}">${name}</button>`;
    const say = "document.querySelector('p').textContent=";
    live.pages.set("/", `<p>기본 화면</p>${button("다음", say + "'눌림'")}`);
    for (const [kind, script] of Object.entries(ways)) {
      live.pages.set(
        "/" + kind,
        `<p>주문서</p>${button("확인하기", `${script};${say}'지난 뒤'`)}${button("다음", say + "'둘째'")}`,
      );
      live.pages.set(
        "/load-" + kind,
        `<p>주문서</p><script>${script}</script><p>본문 끝</p>`,
      );
    }
    live.pages.set(
      "/leave",
      `<p>작성 중</p>${button("나가기", "location.href='/'")}<script>addEventListener('beforeunload',(e)=>{e.preventDefault();e.returnValue='x'})</script>`,
    );
    const pay = `<p>주문서</p><button onclick="${say}'결제됨'">결제하기</button><input aria-label="카드번호" value="hidden-secret-1">`;
    live.pages.set("/pay", pay);
    live.pages.set(
      "/frame-alert",
      `<p>주문서</p><iframe></iframe><script>frames[0].${ways.alert}</script>`,
    );
    live.pages.set("/pay-alert", `${pay}<script>${ways.alert}</script>`);
    const timed = async (
      operation: string,
      data: object,
      options?: { deadline?: number; caller?: string },
    ) => {
      const start = performance.now();
      const answer = await live.call(operation, data, options);
      return { answer, ms: performance.now() - start };
    };
    const go = async (
      path: string,
      more: object = { excludedTabIds: [], closeAlerts: true },
    ) =>
      timed(
        "screen.navigate",
        { url: SHOP + path, ownedSites: [], ...more },
        { deadline: 8000 },
      );
    const read = (rules: object = RULES) => timed("screen.read", rules);
    const act = (
      seen: Answer,
      names: string[],
      more: object = {},
      effect = "write",
    ) => {
      const page = seen.result!.page;
      return timed(
        "screen.act",
        {
          ...RULES,
          actId: crypto.randomUUID(),
          tabId: seen.result!.tabId,
          documentUrl: page.url,
          document: page.document,
          steps: names.map((name) => {
            const row = page.elements.find((e) => e.label === name);
            return {
              action: "click",
              effect,
              target: {
                ref: row.ref,
                kind: row.kind,
                label: row.label,
                human: row.human_only === true,
                state: "",
              },
            };
          }),
          ...more,
        },
        { deadline: 15_000 },
      );
    };
    const quick = ({ ms }: { ms: number }) =>
      assert.ok(ms < 3000, `마감보다 먼저 끝나야 한다: ${Math.round(ms)}ms`);
    const trim = () =>
      timed(
        "screen.trim",
        { maxAttached: 0, guardedTabIds: [], finishing: true },
        { caller: "system" },
      );
    // 앞 시나리오가 남긴 창과 함께 탭을 모두 닫고 새 탭에서 시작한다
    const fresh = async () => {
      const before = await live.tabs();
      const next = await live.create("about:blank");
      for (const { id } of before) await live.close(id);
      await until(async () => {
        const { answer } = await timed("screen.tabs", {});
        const tabs = answer.result?.tabs;
        return tabs?.length === 1 && tabs[0].id === next;
      });
      return next;
    };
    const texts = async () => (await read()).answer.result!.page.text;

    // 새로 연 탭은 주소가 정해지기 전에 읽지 못한다
    const loaded = (text: string) =>
      until(async () => (await read()).answer.result?.page.text.includes(text));

    // 문서를 여는 도중에 뜨는 창이라 이동과 읽기 가운데 먼저 만난 쪽이 글을 알린다
    const told = (...answers: Answer[]) =>
      answers.flatMap(({ result }) => result?.dialogs ?? []);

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
        const refused = await act(seen, ["다음"]);
        quick(refused);
        assert.equal(refused.answer.code, "page_changed");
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
        live.person(tab, "watch");
        await live.inject(tab, `setTimeout(()=>${ways.alert},0)`);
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
        await until(async () => (await live.tabs()).length === 2);
        // 부모 탭의 창이 같은 렌더러를 쓰는 앞 탭의 답을 막는다
        await live.inject(tab, `setTimeout(()=>${ways.alert},0)`);
        const hidden = { kind: "alert", message: "" };
        for (const seen of [
          await read({ ...RULES, excludedTabIds: [tab] }),
          await go("", {}),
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
          assert.equal(told(opened, (await read()).answer).length, 1, path);
        }
      },
    );

    await t.test(
      "같은 창이 연 같은 사이트의 형제 창에 alert 가 떠도 마감까지 멈추지 않는다",
      async () => {
        const tab = await fresh();
        await go("");
        for (const [count, opening] of [
          [2, "window.a=open('/pay')"],
          [3, "window.b=open('/')"],
        ] as const) {
          await live.inject(tab, opening);
          await until(async () => (await live.tabs()).length === count);
        }
        await live.inject(
          tab,
          `setTimeout(()=>window.a.eval(\`${ways.alert}\`),0)`,
        );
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
      "창이 떠 있는 부모와 다른 사이트라 읽히던 탭이 부모의 사이트로 이동해 멈추면 그 창을 바로 알린다",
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
        const moved = await act(seen, ["가기"]);
        quick(moved);
        assert.deepEqual(
          moved.answer.result?.dialog,
          dialog,
          JSON.stringify(moved.answer),
        );
        const after = await read();
        quick(after);
        assert.equal(after.answer.code, "dialog_open");
        assert.deepEqual(after.answer.dialog, dialog);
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
