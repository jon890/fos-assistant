import assert from "node:assert/strict";
import { test } from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import { PaymentWatches } from "../../service/payment/payment-watch.ts";
import { BlockedTab } from "../../service/server/blocked-tab.ts";
import type { ScreenEvent } from "../../service/server/protocol.ts";
import { ScreenCdp } from "../../service/stream/stream-cdp.ts";
import { ScreenSession } from "../../service/stream/stream-session.ts";
import {
  type BrowserWindows,
  WindowOrder,
} from "../../service/server/windows.ts";

test("막힌 탭이 답할 때까지만 창이 뜬 탭을 고르고, 보여 주던 탭의 창이 남아 있으면 바꾸지 않는다", async () => {
  const blocked = new BlockedTab();
  const open = new Set(["B", "D"]);
  let changes = 0;
  const off = blocked.watch(() => changes++);
  const block = (tabId: string, tabs = ["B", "D"]) => {
    const { promise, resolve } = Promise.withResolvers<void>();
    let ended: AbortSignal | undefined;
    blocked.enter(
      { tabId, askingTabId: "D", tabs },
      (id) => open.has(id),
      (signal) => {
        ended = signal;
        return promise;
      },
    );
    return { answer: resolve, ended: () => ended };
  };
  const first = block("C");
  assert.equal(blocked.asking("C"), "D", "막은 창이 뜬 탭이 먼저다");
  assert.equal(blocked.asking("E"), undefined, "막힌 탭이 지금 탭이 아니다");
  assert.deepEqual(blocked.askingTabs("C"), ["D", "B"], "창이 뜬 탭 모두다");
  assert.deepEqual(blocked.askingTabs("E"), []);
  open.delete("D");
  assert.equal(blocked.asking("C"), "B", "아직 막혀 있으면 남은 창을 고른다");
  open.add("D");
  assert.equal(blocked.asking("C"), "B", "사람이 보던 창을 바꾸지 않는다");
  open.clear();
  assert.equal(blocked.asking("C"), undefined, "창이 없으면 지금 탭이다");
  open.add("B");
  assert.equal(blocked.asking("C"), "B", "번호가 다른 창이 이어서 떴다");

  const again = block("C");
  assert.equal(again.ended(), undefined, "이미 답을 기다리고 있다");
  assert.equal(blocked.asking("C"), "B");
  assert.equal(changes, 1);

  const other = block("F");
  assert.equal(first.ended()!.aborted, true);
  first.answer();
  await pause(0);
  assert.equal(
    blocked.asking("F"),
    "B",
    "앞 탭의 답은 새 기록을 지우지 않는다",
  );
  other.answer();
  await pause(0);
  assert.equal(blocked.asking("F"), undefined, "창이 남아 있어도 풀렸다");
  assert.equal(changes, 3);
  off();
  block("C");
  assert.equal(changes, 3);
});

test("원격 화면은 창이 뜬 탭에서 창의 답만 받고, 막힌 탭이 풀리면 다음 조회를 기다리지 않고 돌아와 크기를 적용한다", async (t) => {
  const sent: [string, string, object?][] = [];
  t.mock.method(globalThis, "fetch", async () =>
    Response.json({
      webSocketDebuggerUrl: "ws://127.0.0.1:123/devtools/browser/test",
    }),
  );
  t.mock.method(ScreenCdp, "connect", async (url: string) => ({
    send: async (method: string, params?: object) => {
      sent.push([url.at(-1)!, method, params]);
      return {
        targetInfos: ["B", "C"].map((targetId) => ({
          type: "page",
          title: "",
          url: "about:blank",
          targetId,
        })),
      };
    },
    close() {},
  }));
  const order = new WindowOrder();
  order.order = ["B", "C"];
  const blocked = new BlockedTab();
  const windows = {
    order,
    blocked,
    cdp: {
      pages: async () => ["B", "C"].map((id) => ({ id, url: "about:blank" })),
    },
    hiddenPages: () => new Set(),
    payments: new PaymentWatches(),
    kept: (id: string) => ({ release: () => released.push(id) }),
  } as unknown as BrowserWindows;
  const released: string[] = [];
  const events: ScreenEvent[] = [];
  const session = new ScreenSession(
    123,
    windows,
    (event) => events.push(event),
    () => assert.fail("화면이 끊겼다"),
  );
  t.after(() => session.close());
  const attached = async (tabId: string) => {
    // 조회 주기 2초보다 훨씬 짧다
    for (let i = 0; i < 50; i++) {
      const last = events.findLast((e) => e.type === "attached");
      if (last?.tabId === tabId) return last;
      await pause(10);
    }
    return assert.fail(tabId + " 로 바로 옮기지 않았다");
  };
  session.receive({ type: "open", deadlineMs: 10_000 });
  const start = await attached("C");
  // 앞서 받은 크기가 있으면 새 탭은 차지 판정을 받을 때까지 그림을 시작하지 않는다. 창이 뜬 탭에서는 그 판정도 늦을 수 있다
  const old = { type: "resize", width: 500, height: 400 } as const;
  session.receive({
    type: "input",
    generation: start.generation,
    seq: 0,
    input: old,
  });
  assert.deepEqual(released, [], "보기만 하는 입력이다");
  const { promise, resolve } = Promise.withResolvers<void>();
  blocked.enter(
    { tabId: "C", askingTabId: "B", tabs: ["B"] },
    () => true,
    () => promise,
  );
  const { generation, ...info } = await attached("B");
  assert.ok(!("asking" in info), "프로토콜에 없는 칸은 보내지 않는다");
  for (const [seq, input] of [
    { type: "text", text: "7" } as const,
    { type: "mouse", action: "down", x: 0.5, y: 0.5 } as const,
    { type: "navigate", url: "https://example.org/" } as const,
    { type: "resize", width: 800, height: 600 } as const,
  ].entries()) {
    session.receive({ type: "input", generation, seq: seq + 1, input });
    assert.deepEqual(events.at(-1), {
      type: "ack",
      seq: seq + 1,
      result: "discarded",
    });
  }
  session.receive({
    type: "input",
    generation,
    seq: 5,
    input: { type: "dialog", action: "accept" },
  });
  await pause(0);
  // 이 대역에는 창이 없어 답은 실패하지만 버리지는 않는다
  assert.deepEqual(events.at(-1), { type: "ack", seq: 5, result: "failed" });
  assert.deepEqual(
    sent.filter(([tab, method]) => tab === "B" && !/screencast/i.test(method)),
    [],
  );
  resolve();
  const back = await attached("C");
  session.receive({
    type: "claim",
    generation: back.generation,
    claimed: false,
  });
  await pause(0);
  const sizes = sent.filter(
    ([, method]) => method === "Emulation.setDeviceMetricsOverride",
  );
  assert.deepEqual(
    sizes.map(([tab, , size]) => [tab, size]),
    [["C", { width: 800, height: 600, deviceScaleFactor: 1, mobile: false }]],
    "창이 뜬 탭에서 받은 크기를 돌아온 탭에 쓴다",
  );
});
