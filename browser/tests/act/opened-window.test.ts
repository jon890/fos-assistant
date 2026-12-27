// 비서의 누르기가 연 새 창을 남기고 닫는 규칙을 실제 Chromium 으로 확인한다.

import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { setTimeout as pause } from "node:timers/promises";
import type { BrowserConnection } from "../../service/server/connection.ts";
import {
  OpenedWindows,
  WindowLines,
  type Press,
} from "../../service/act/opened-window.ts";
import { cdpHttp } from "../../service/server/operations.ts";
import {
  connectBrowser,
  type ScreenCdp,
} from "../../service/stream/stream-cdp.ts";
import { BrowserWindows } from "../../service/server/windows.ts";
import { desk } from "./dialog-desk.ts";
import { SHOP, until } from "../support/live-browser.ts";

/** 플러그인이 맡는 것으로 줄 합성 사이트다. */
const OWNED = "http://plugin.example.net";

/** 보낸 명령을 `세션 명령` 으로 적는 가짜 연결과, 그 연결에 창이 붙는 사건을 만드는 함수다. */
async function faked(
  refuse?: string,
  answer: (
    method: string,
    params?: object,
    session?: string,
  ) => Promise<unknown> = async () => ({}),
  watch?: (cdp: ScreenCdp, press: () => Press) => Promise<OpenedWindows>,
  lines = new WindowLines(),
) {
  const sent: string[] = [];
  const cdp = {
    event: (() => {}) as ScreenCdp["event"],
    lost: () => {},
    close: () => void sent.push("연결 끊기"),
    send: async (method: string, params?: object, session = "") => {
      sent.push(`${session} ${method}`.trim());
      if (method === refuse) throw new Error("cdp");
      const result = await answer(method, params, session);
      // Chromium 은 붙었다는 답보다 사건을 먼저 보내고, 멈춘 창도 멈추지 않았다고 알린다
      if (method === "Target.attachToTarget")
        cdp.event("Target.attachedToTarget", {
          sessionId: (result as { sessionId: string }).sessionId,
          waitingForDebugger: false,
          targetInfo: {
            targetId: (params as { targetId: string }).targetId,
          },
        });
      return result;
    },
  };
  const press = { ok: true };
  const whole = cdp as unknown as ScreenCdp;
  const opened = await (watch?.(whole, () => press) ??
    OpenedWindows.watch(
      async () => whole,
      "A",
      () => press,
      lines,
    ));
  const attach = async (id: string, openerId: string, waiting = true) => {
    cdp.event("Target.attachedToTarget", {
      sessionId: "s" + id,
      waitingForDebugger: waiting,
      targetInfo: { targetId: id, openerId },
    });
    await pause(10);
  };
  const request = (id: string) =>
    cdp.event(
      "Fetch.requestPaused",
      {
        requestId: "r" + id,
        frameId: id,
        request: { url: SHOP + "viewer", method: "GET" },
      },
      "s" + id,
    );
  const open = async (id: string, openerId: string) => {
    await attach(id, openerId);
    request(id);
  };
  const settle = () =>
    opened.settle({
      allowed: () => true,
      stopped: () => false,
      taken: () => false,
      remaining: () => 5000,
    });
  const hidden = new Set<string>();
  const close = (remaining = 5000) =>
    opened.close({
      shut: async (id) => void sent.push("닫기 " + id),
      hide: (id) => {
        hidden.add(id);
        return () => void hidden.delete(id);
      },
      remaining: () => remaining,
    });
  const closed = () => sent.filter((each) => /^(닫기|연결)/.test(each));
  return {
    sent,
    attach,
    request,
    open,
    settle,
    close,
    closed,
    hidden,
    opened,
    lines,
  };
}

test("누르기가 끝났을 때 창이 둘이면 어느 창의 요청도 보내지 않고 둘 다 닫은 뒤에 연결을 끊는다", async () => {
  const { sent, open, settle, close, closed } = await faked();
  await open("B", "A");
  await open("C", "A");
  assert.equal(await settle(), false);
  await close();
  assert.ok(!sent.some((each) => each.endsWith("Fetch.continueRequest")));
  assert.deepEqual(closed(), ["닫기 B", "닫기 C", "연결 끊기"]);
});

test("버릴 창이 아직 첫 요청을 보내지 않았으면 그 요청을 붙잡은 뒤에 닫는다", async () => {
  const { sent, open, attach, request, settle, close } = await faked();
  await open("B", "A");
  await attach("C", "A");
  assert.equal(await settle(), false);
  const closing = close();
  await pause(300);
  assert.ok(!sent.includes("닫기 C"), "요청을 붙잡기 전에 닫았다");
  request("C");
  await closing;
  assert.ok(sent.includes("닫기 C"));
  assert.ok(!sent.some((each) => each.endsWith("Fetch.continueRequest")));
});

test("판정을 시작한 창도 첫 요청을 보내지 않았으면 그 요청을 붙잡은 뒤에 닫는다", async () => {
  const { sent, open, attach, request, settle, close } = await faked();
  await attach("B", "A");
  const settling = settle();
  await pause(100);
  await open("C", "A");
  assert.equal(await settling, false);
  const closing = close();
  await pause(300);
  assert.ok(!sent.includes("닫기 B"), "요청을 붙잡기 전에 닫았다");
  request("B");
  await closing;
  assert.ok(sent.includes("닫기 B"));
  assert.ok(!sent.some((each) => each.endsWith("Fetch.continueRequest")));
});

test("요청을 보내지 않는 빈 창은 상한까지만 기다리고 닫는다", async () => {
  const { attach, close, closed } = await faked();
  await attach("B", "A");
  const began = performance.now();
  await close();
  assert.ok(performance.now() - began < 4000);
  assert.deepEqual(closed(), ["닫기 B", "연결 끊기"]);
});

test("닫기를 시작한 뒤에 열린 창은 붙잡지도 닫지도 않는다", async () => {
  const { sent, attach, close, closed } = await faked();
  await attach("B", "A");
  const closing = close();
  await pause(50);
  await attach("C", "A");
  await closing;
  assert.ok(sent.includes("sC Runtime.runIfWaitingForDebugger"));
  assert.ok(!sent.includes("sC Fetch.enable"));
  assert.deepEqual(closed(), ["닫기 B", "연결 끊기"]);
});

test("남은 시간이 모자라면 먼저 답하고, 닫힐 창은 숨긴 채 요청을 붙잡은 뒤에 닫는다", async () => {
  const { attach, request, close, closed, hidden } = await faked();
  await attach("B", "A");
  await close(100);
  assert.deepEqual(closed(), []);
  assert.deepEqual([...hidden], ["B"]);
  request("B");
  await until(async () => closed().length === 2);
  assert.deepEqual(closed(), ["닫기 B", "연결 끊기"]);
  assert.equal(hidden.size, 0);
});

test("앞 누르기의 창을 닫는 동안 시작한 다음 누르기는 기다리거나 새로 연결하지 않고, 그때 열린 창을 처음부터 검사한다", async (t) => {
  const directory = mkdtempSync(join(tmpdir(), "fos-opened-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  let connected = 0;
  let next!: () => Promise<OpenedWindows>;
  const { sent, attach, request, close, closed } = await faked(
    undefined,
    undefined,
    (cdp, press) => {
      const connection = { whole: async () => (connected++, cdp) };
      const windows = new BrowserWindows(
        cdpHttp(0),
        connection as unknown as BrowserConnection,
        directory,
      );
      const { signal } = new AbortController();
      next = () => windows.watchOpened("A", press, signal);
      return next();
    },
  );
  await attach("B", "A");
  await close(0);
  const second = await next();
  assert.equal(connected, 1);
  assert.deepEqual(closed(), []);

  await attach("C", "A");
  assert.ok(second.any, "다음 누르기가 연 창을 앞 감시가 가져갔다");
  assert.ok(
    sent.indexOf("sC Fetch.enable") >= 0 &&
      sent.indexOf("sC Fetch.enable") <
        sent.indexOf("sC Runtime.runIfWaitingForDebugger"),
    "검사를 걸기 전에 풀었다",
  );
  // 앞 누르기의 창은 다음 누르기가 연결을 이어 써도 끝까지 붙잡고 닫는다
  request("B");
  await until(async () => closed().includes("닫기 B"));
  assert.deepEqual(closed(), ["닫기 B"]);

  request("C");
  await second.close({
    shut: async (id) => void sent.push("닫기 " + id),
    hide: () => () => {},
    remaining: () => 5000,
  });
  assert.deepEqual(closed(), ["닫기 B", "닫기 C", "연결 끊기"]);
  await next();
  assert.equal(connected, 2);
});

test("감시를 켜는 동안 열려 감시가 받지 못한 창이 있으면 골라 주고, 누르기를 멈추며 받은 창도 남기지 않는다", async () => {
  const { sent, open, opened, settle } = await faked();
  await open("B", "A");
  assert.deepEqual(await opened.strays(["B"]), []);
  assert.deepEqual(await opened.strays(["B", "E"]), ["E"]);
  assert.deepEqual(await opened.strays(["B", "E"]), [], "닫은 창을 또 닫는다");
  assert.equal(opened.any, true);
  assert.equal(await settle(), false);
  assert.ok(!sent.some((each) => each.endsWith("Fetch.continueRequest")));
});

test("감시를 끝내면 더 멈추지 않게 끄고 열린 창을 모두 푼 뒤에 끊으며, 다음 누르기는 그 뒤에 새로 연결한다", async () => {
  const held = Promise.withResolvers<void>();
  const { sent, lines, attach, open, close } = await faked(
    undefined,
    async (method) => {
      if (method === "Target.getTargets")
        return {
          targetInfos: [
            { type: "page", targetId: "A" },
            { type: "page", targetId: "Z" },
            { type: "page", targetId: "B" },
            { type: "page", targetId: "Y" },
            { type: "worker", targetId: "W" },
          ],
        };
      if (method !== "Target.attachToTarget") return {};
      await held.promise;
      return { sessionId: "s" };
    },
  );
  // 켜기 전부터 있던 창은 멈춰 있지 않다. 누르기가 연 창은 목록에 남아 있어도 풀지 않는다
  await attach("Y", "", false);
  await open("B", "A");
  sent.length = 0;
  const closing = close();
  await pause(20);
  let connected = false;
  const next = OpenedWindows.watch(
    async () => {
      connected = true;
      throw new Error("cdp");
    },
    "A",
    () => undefined,
    lines,
  );
  await pause(20);
  assert.equal(connected, false, "앞 연결이 창을 푸는 동안 새로 연결했다");
  assert.ok(!sent.includes("연결 끊기"));
  held.resolve();
  await closing;
  await assert.rejects(next);
  assert.equal(connected, true);
  assert.deepEqual(sent, [
    "Target.getTargets",
    "닫기 B",
    "Target.setAutoAttach",
    "Target.getTargets",
    "Target.attachToTarget",
    "Target.attachToTarget",
    "s Runtime.runIfWaitingForDebugger",
    "s Runtime.runIfWaitingForDebugger",
    "연결 끊기",
  ]);
});

test("멈춘 창을 푸는 명령에 답이 없어도 상한까지만 기다리고 끊으며, 다음 누르기는 새로 연결해 이어 간다", async () => {
  let ending = false;
  const { lines, close, closed } = await faked(undefined, (method) =>
    ending && method === "Target.setAutoAttach"
      ? new Promise(() => {})
      : Promise.resolve({}),
  );
  ending = true;
  const began = performance.now();
  const closing = close();
  await pause(20);
  const next = await faked(undefined, undefined, undefined, lines);
  assert.ok(performance.now() - began < 1500);
  assert.deepEqual(closed(), ["연결 끊기"]);
  await closing;
  await next.attach("C", "A");
  assert.ok(next.sent.includes("sC Fetch.enable"));
});

test("앞 감시가 상한까지 풀지 못한 창은 다음 감시가 켜자마자 다시 풀고, 멈춰 있지 않던 창과 누르기가 연 창은 건드리지 않는다", async () => {
  let ending = false;
  const { lines, attach, open, close } = await faked(undefined, (method) =>
    ending && method === "Target.setAutoAttach"
      ? new Promise(() => {})
      : Promise.resolve({}),
  );
  await attach("Y", "", false);
  await open("B", "A");
  ending = true;
  await close();
  const follow = () =>
    faked(undefined, async () => ({ targetInfos: [] }), undefined, lines);
  const next = await follow();
  for (const id of ["Y", "B", "Z"]) await next.attach(id, "", false);
  const freed = (sent: string[]) =>
    sent.filter((each) => each.endsWith("runIfWaitingForDebugger"));
  assert.deepEqual(freed(next.sent), ["sZ Runtime.runIfWaitingForDebugger"]);

  // 다 풀고 끝났으면 그다음 감시는 있던 창을 건드리지 않는다
  await next.close();
  const third = await follow();
  await third.attach("Z", "", false);
  assert.deepEqual(freed(third.sent), []);
});

test("앞 연결을 끊기 시작하는 순간과 겹쳐 감시를 켜도, 켜지 못한 누르기의 다음에도, 앞 연결이 다 끊긴 뒤에 새로 연결한다", async () => {
  for (const failing of [false, true])
    for (let gap = 0; gap < 40; gap++) {
      let freeing = 0;
      const answer = async (method: string, params?: object) => {
        if (method !== "Target.setAutoAttach") return { targetInfos: [] };
        if ((params as { autoAttach: boolean }).autoAttach) {
          if (failing) throw new Error("cdp");
          return {};
        }
        freeing++;
        await pause(5);
        freeing--;
        return {};
      };
      const lines = new WindowLines();
      const first = await faked(undefined, answer, undefined, lines).catch(
        () => undefined,
      );
      assert.equal(first === undefined, failing);
      const closing = first?.close();
      for (let i = 0; i < gap; i++) await Promise.resolve();
      const next = await faked(
        undefined,
        undefined,
        (cdp, press) =>
          OpenedWindows.watch(
            async () => {
              assert.equal(freeing, 0, `푸는 도중에 새로 연결했다: ${gap}`);
              return cdp;
            },
            "A",
            press,
            lines,
          ),
        lines,
      );
      await closing;
      assert.equal(lines.last?.ending, undefined);
      await next.opened.sync();
    }
});

test("검사를 걸지 못하고 닫지도 못한 누르기의 창은, 사이에 켜지 못한 연결이 있어도 어느 연결도 풀지 않는다", async () => {
  const pages = async (method: string) =>
    method === "Target.getTargets"
      ? {
          targetInfos: ["B", "Z"].map((targetId) => ({
            type: "page",
            targetId,
          })),
        }
      : method === "Target.attachToTarget"
        ? { sessionId: "free" }
        : {};
  const first = await faked("Fetch.enable", pages);
  const { lines } = first;
  await first.attach("B", "A");
  await first.close();
  await assert.rejects(faked("Target.setAutoAttach", pages, undefined, lines));
  const next = await faked(undefined, pages, undefined, lines);
  for (const id of ["B", "Z"]) await next.attach(id, "", false);
  await next.close();
  for (const { sent } of [first, next])
    assert.ok(!sent.includes("sB Runtime.runIfWaitingForDebugger"));
  assert.deepEqual([...lines.pressed], ["B"]);
  assert.ok(lines.running.has("Z"));
});

test("켜는 중인 연결은 이어 쓰지 않는다. 켜기가 실패하면 다음 누르기는 새로 연결한다", async () => {
  const enabling = Promise.withResolvers<never>();
  const lines = new WindowLines();
  const first = faked(
    undefined,
    async (method, params) => {
      if (method !== "Target.setAutoAttach") return { targetInfos: [] };
      if ((params as { autoAttach: boolean }).autoAttach)
        return enabling.promise;
      return {};
    },
    undefined,
    lines,
  );
  const failed = assert.rejects(first);
  let begun = false;
  const second = faked(undefined, undefined, undefined, lines).then((made) => {
    begun = true;
    return made;
  });
  await pause(30);
  assert.equal(begun, false, "덜 켜진 연결을 이어 썼다");
  enabling.reject(new Error("cdp"));
  await failed;
  assert.ok((await second).sent.includes("Target.setAutoAttach"));
});

test("끊기 전에 푸는 명령을 보냈어도 답이 상한까지 오지 않은 창은 다음 감시가 다시 푼다", async () => {
  const answer = (method: string, params?: object, session?: string) =>
    session === "free"
      ? new Promise(() => {})
      : Promise.resolve(
          method === "Target.getTargets"
            ? { targetInfos: [{ type: "page", targetId: "Z" }] }
            : method === "Target.attachToTarget"
              ? { sessionId: "free" }
              : {},
        );
  const { lines, sent, close } = await faked(undefined, answer);
  await close();
  assert.ok(sent.includes("free Runtime.runIfWaitingForDebugger"));
  assert.ok(!lines.running.has("Z"), "답을 받기 전에 풀렸다고 적었다");
  const next = await faked(undefined, answer, undefined, lines);
  await next.attach("Z", "", false);
  assert.ok(next.sent.includes("sZ Runtime.runIfWaitingForDebugger"));
  assert.ok(lines.running.has("Z"));
});

test("이어 쓰려던 연결이 죽었으면 누르기를 시작하지 않는다", async () => {
  let dead = false;
  const { attach, close, lines, closed } = await faked(
    undefined,
    async (method) => {
      if (dead && method === "Target.getTargets") throw new Error("cdp");
      return {};
    },
  );
  await attach("B", "A");
  await close(0);
  dead = true;
  await assert.rejects(
    OpenedWindows.watch(
      () => assert.fail("새로 연결했다"),
      "A",
      () => undefined,
      lines,
    ),
  );
  assert.deepEqual(closed(), [], "앞 누르기의 창을 닫기 전에 끊었다");
});

test("검사를 걸지 못한 창이 닫기에 답하지 않아도 상한까지만 기다리고 연결을 끊는다", async () => {
  const { attach, close, closed } = await faked("Fetch.enable", (method) =>
    method === "Page.close" ? new Promise(() => {}) : Promise.resolve({}),
  );
  await attach("B", "A");
  const began = performance.now();
  await close(4000);
  assert.ok(performance.now() - began < 3500);
  assert.deepEqual(closed(), ["닫기 B", "연결 끊기"]);
});

test("검사를 걸지 못한 새 창은 풀지 않고 닫는다", async () => {
  const { sent, open } = await faked("Fetch.enable");
  await open("B", "A");
  assert.ok(sent.includes("sB Page.close"));
  assert.ok(!sent.includes("sB Runtime.runIfWaitingForDebugger"));
});

test("사람이나 다른 탭이 연 창은 붙잡지 않고 바로 푼다", async () => {
  const { sent, open, close } = await faked();
  await open("B", "Z");
  assert.ok(sent.includes("sB Runtime.runIfWaitingForDebugger"));
  assert.ok(!sent.includes("sB Fetch.enable"));
  await close();
  assert.ok(!sent.includes("닫기 B"));
});

test(
  "실제 Chromium 에서 비서의 누르기가 연 새 창",
  { skip: !process.env.TEST_CHROMIUM, timeout: 120_000 },
  async (t) => {
    const { live, timed, read, act, go, trim, fresh, loaded } = await desk(t);
    const viewer = "window.open('/viewer','_blank','width=800,height=600')";
    live.pages.set("/viewer", "<p>발급한 문서</p><button>인쇄</button>");
    live.pages.set(
      "/send",
      `<h1>이체</h1><label>이체 금액<input value="1000"></label><button onclick="document.title='보냄'">이체하기</button>`,
    );
    live.pages.set("/checkout", "<p>주문서</p><button>결제하기</button>");

    /** 단추 하나가 있는 화면을 열고 누른 답과 남은 창의 주소를 준다. */
    const press = async (script: string, effect = "write") => {
      live.pages.set("/start", `<button onclick="${script}">열기</button>`);
      const tab = await fresh();
      assert.equal((await go("start")).answer.ok, true);
      const { answer } = await act((await read()).answer, ["열기"], {}, effect);
      const tabs = (await live.tabs()).filter(({ id }) => id !== tab);
      return { answer, tab, opened: tabs.map(({ url }) => url) };
    };

    await t.test(
      "쓰기 누르기가 연 창은 남고 다음 읽기가 그 창을 읽는다",
      async () => {
        const { answer, opened } = await press(viewer);
        assert.equal(answer.result?.done, 1);
        assert.deepEqual(opened, [SHOP + "viewer"]);
        await loaded("발급한 문서");
      },
    );

    await t.test(
      "새 창을 기다리는 동안 둘째 창이 열리면 고르지 않고 모두 닫고 멈췄다고 답한다",
      async () => {
        live.pages.set(
          "/start",
          `<button onclick="window.open('/later')">열기</button>`,
        );
        live.delays.set("/later", 1500);
        const tab = await fresh();
        await go("start");
        const seen = (await read()).answer;
        live.requests.length = 0;
        const pressing = act(seen, ["열기"]);
        await until(async () => live.requests.includes("GET /later"));
        await live.evaluate(tab, "window.open('/ad');0");
        const { answer } = await pressing;
        assert.equal(answer.result?.done, 1);
        assert.equal(answer.result?.stopped, "changed");
        assert.ok(!live.requests.includes("GET /ad"));
        assert.deepEqual(
          (await live.tabs()).map(({ id }) => id),
          [tab],
        );
      },
    );

    /** 응답을 기다리는 창과 요청 없는 빈 창이 함께 열린 누르기다. 빈 창은 첫 요청을 기다리는 상한까지 닫히지 않는다. */
    const withBlank = async (deadline: number) => {
      live.pages.set(
        "/start",
        `<button onclick="window.open('/later')">열기</button>`,
      );
      live.delays.set("/later", 1500);
      const tab = await fresh();
      await go("start");
      const seen = (await read()).answer;
      live.requests.length = 0;
      const actId = crypto.randomUUID();
      const pressing = act(seen, ["열기"], { actId }, "write", deadline);
      await until(async () => live.requests.includes("GET /later"));
      await live.evaluate(tab, "window.open('');0");
      return { tab, actId, pressing };
    };
    const ids = async () => (await live.tabs()).map(({ id }) => id);

    await t.test(
      "마감이 가까우면 창이 닫히기를 기다리지 않고 답하며, 다음 읽기는 닫힐 창을 고르지 않는다",
      async () => {
        const { tab, pressing } = await withBlank(2000);
        const { answer } = await pressing;
        assert.equal(answer.ok, true, JSON.stringify(answer));
        assert.equal(answer.result?.done, 1);
        assert.equal(answer.result?.stopped, "changed");
        assert.equal((await read()).answer.result?.tabId, tab);
        await until(async () => (await ids()).join() === tab);
      },
    );

    await t.test(
      "사람이 넘겨받은 뒤에 연 창은 비서가 연 창을 닫는 동안에도 남는다",
      async () => {
        const { tab, actId, pressing } = await withBlank(15_000);
        assert.equal((await timed("screen.stop", { actId })).answer.ok, true);
        await pause(300);
        await live.evaluate(tab, "window.open('/viewer');0");
        assert.equal((await pressing).answer.result?.done, 1);
        await until(async () => (await ids()).length === 2);
        await pause(300);
        const left = (await live.tabs()).filter(({ id }) => id !== tab);
        assert.deepEqual(
          left.map(({ url }) => url),
          [SHOP + "viewer"],
        );
      },
    );

    // 창이 닫혔는지가 아니라 서버에 도착한 요청을 센다
    for (const [name, start, more] of [
      [
        "양식으로 연 창",
        `<form method="post" action="/hop" target="_blank"><button>열기</button></form>`,
        {},
      ],
      [
        "열린 문서가 스스로 옮겨 가는 창",
        `<button onclick="window.open('/wrap')">열기</button>`,
        {},
      ],
      [
        "플러그인이 맡는 사이트를 여는 창",
        `<button onclick="window.open('${OWNED}/refused')">열기</button>`,
        {
          ownedSites: [
            { host: new URL(OWNED).hostname, connectorId: "sample" },
          ],
        },
      ],
    ] as const)
      await t.test(
        `새 창에도 누른 탭과 같은 검사를 첫 요청부터 건다: ${name}`,
        async () => {
          live.redirects.set("/hop", { status: 307, location: "/checkout" });
          live.pages.set(
            "/wrap",
            `<form method="post" action="/checkout"></form><script>document.forms[0].submit()</script>`,
          );
          live.pages.set("/start", start);
          const tab = await fresh();
          await go("start");
          const seen = (await read()).answer;
          live.requests.length = 0;
          const { answer } = await act(seen, ["열기"], more);
          assert.equal(answer.result?.done, 1);
          await pause(300);
          assert.deepEqual(
            live.requests.filter((each) => /checkout|refused/.test(each)),
            [],
          );
          assert.deepEqual(
            (await live.tabs()).map(({ id }) => id),
            [tab],
          );
        },
      );

    await t.test(
      "새 창을 기다리는 동안 사람이 화면을 넘겨받으면 기다리지 않고 닫는다",
      async () => {
        live.delays.set("/slow", 6000);
        live.pages.set(
          "/start",
          `<button onclick="window.open('/slow')">열기</button>`,
        );
        const tab = await fresh();
        await go("start");
        const seen = (await read()).answer;
        const actId = crypto.randomUUID();
        const began = performance.now();
        const pressing = act(seen, ["열기"], { actId });
        await until(async () => live.requests.includes("GET /slow"));
        assert.equal((await timed("screen.stop", { actId })).answer.ok, true);
        const { answer } = await pressing;
        assert.ok(performance.now() - began < 5000, "응답을 끝까지 기다렸다");
        assert.equal(answer.result?.done, 1);
        assert.equal(answer.result?.stopped, "taken");
        assert.deepEqual(
          (await live.tabs()).map(({ id }) => id),
          [tab],
        );
      },
    );

    await t.test("결제 주소로 연 창은 지금처럼 닫는다", async () => {
      const { answer, opened } = await press("window.open('/checkout')");
      assert.equal(answer.ok, true);
      assert.deepEqual(opened, []);
    });

    await t.test("다른 주소를 거쳐 결제 주소로 간 창도 닫는다", async () => {
      live.redirects.set("/go", { status: 302, location: "/checkout" });
      const { opened } = await press("window.open('/go')");
      assert.deepEqual(opened, []);
    });

    await t.test(
      "응답이 늦은 주소가 결제 주소로 넘어가면 기다렸다가 닫는다",
      async () => {
        live.redirects.set("/late", { status: 302, location: "/checkout" });
        live.delays.set("/late", 4000);
        const { opened } = await press("window.open('/late')");
        assert.deepEqual(opened, []);
      },
    );

    await t.test(
      "첫 누르기가 새 창을 열면 남은 누르기를 하지 않고 멈춘다",
      async () => {
        live.pages.set(
          "/start",
          `<button onclick="${viewer}">열기</button><button onclick="document.title='눌림'">다음</button>`,
        );
        const tab = await fresh();
        await go("start");
        const { answer } = await act((await read()).answer, ["열기", "다음"]);
        assert.equal(answer.result?.done, 1);
        assert.equal(answer.result?.stopped, "changed");
        assert.equal(await live.evaluate(tab, "document.title"), "");
        assert.equal((await live.tabs()).length, 2);
      },
    );

    await t.test(
      "창을 남긴 바로 다음 누르기가 준비하는 동안 창이 열려도 누르던 탭이 멈추지 않고, 그 창은 요청을 보내지 못한 채 닫힌다",
      async () => {
        for (const wait of [150, 400, 650, 900]) {
          await press(viewer);
          const tab = await fresh();
          live.pages.set(
            "/start",
            `<button>열기</button><div style="position:fixed;inset:0;background:#fff">광고</div>`,
          );
          await go("start");
          const seen = (await read()).answer;
          live.requests.length = 0;
          const pressing = act(seen, ["열기"], {}, "write", 4000);
          await pause(wait);
          const began = performance.now();
          await live.evaluate(tab, viewer + ";0");
          assert.ok(performance.now() - began < 2000, `탭이 멈췄다: ${wait}ms`);
          assert.equal((await pressing).answer.ok, true);
          await until(async () => (await live.tabs()).length === 1);
          assert.ok(!live.requests.includes("GET /viewer"), `${wait}ms`);
        }
      },
    );

    await t.test(
      "다른 요소에 덮여 누르지 못한 동안 열린 창은 남기지 않는다",
      async () => {
        live.pages.set(
          "/start",
          `<button>열기</button><div style="position:fixed;inset:0;background:#fff">광고</div>`,
        );
        const tab = await fresh();
        await go("start");
        const seen = (await read()).answer;
        const pressing = act(seen, ["열기"]);
        await pause(700);
        await live.evaluate(tab, viewer + ";0");
        const { answer } = await pressing;
        assert.equal(answer.result?.done, 0);
        assert.deepEqual(
          (await live.tabs()).map(({ id }) => id),
          [tab],
        );
      },
    );

    await t.test(
      "감시를 끝내는 순간에 사람이 연 창은 그대로 열리고 원래 탭도 멈추지 않는다",
      async () => {
        // 창을 연 직후에 끊어야 멈춘다. 고치기 전에는 이 구간에서 다섯 번에 한 번쯤 멈췄다
        for (let i = 0; i < 24; i++) {
          const tab = await fresh();
          await go("start");
          const opened = await OpenedWindows.watch(
            () => connectBrowser(live.cdpPort, new AbortController().signal),
            "다른 탭",
            () => undefined,
            new WindowLines(),
          );
          await live.evaluate(
            tab,
            "setTimeout(()=>{window.open('/viewer');document.title='열림'},60);0",
          );
          await pause(58 + (i % 4));
          await opened.close({
            shut: (id) => live.close(id),
            hide: () => () => {},
            remaining: () => 5000,
          });
          await until(
            async () => (await live.evaluate(tab, "document.title")) === "열림",
            3000,
          );
          assert.equal((await live.tabs()).length, 2);
        }
      },
    );

    await t.test("주소 없이 연 빈 창은 남기지 않는다", async () => {
      const { opened } = await press("window.open('')");
      assert.deepEqual(opened, []);
    });

    await t.test("읽기만 하는 누르기가 연 창은 지금처럼 닫는다", async () => {
      live.pages.set(
        "/start",
        `<button aria-expanded="false" onclick="${viewer}">더보기</button>`,
      );
      await fresh();
      await go("start");
      const seen = (await read()).answer;
      const { effect } = seen.result!.page.elements.find(
        ({ label }) => label === "더보기",
      )!;
      assert.match(String(effect), /^expand:/);
      const step = (await act(seen, ["더보기"], {}, effect!)).answer;
      assert.equal(step.ok, true);
      assert.equal((await live.tabs()).length, 1);
    });

    await t.test(
      "허락이 남은 창으로 옮겨 가지 않는다. 답에 창 번호가 없고, 그 창의 이체 확정 단추는 보통 누르기로도 맡긴 구매의 누르기로도 눌리지 않는다",
      async () => {
        const { answer, opened } = await press("window.open('/send')");
        assert.deepEqual(opened, [SHOP + "send"]);
        assert.ok(!("openedTabId" in answer.result!));
        await loaded("이체");
        const seen = (await read()).answer;
        const row = seen.result!.page.elements.find(
          ({ label }) => label === "이체하기",
        )!;
        assert.equal(row.human_only, true);
        for (const effect of ["write", "delegated"]) {
          const { answer: pressed } = await act(seen, ["이체하기"], {}, effect);
          assert.notEqual(pressed.result?.done, 1, effect);
        }
        const child = (await live.tabs()).find(({ url }) =>
          url.endsWith("/send"),
        )!;
        assert.equal(await live.evaluate(child.id, "document.title"), "");
      },
    );

    await t.test(
      "일이 끝나면 마지막으로 보던 창 하나만 남기고 닫는다",
      async () => {
        await press(viewer);
        await loaded("발급한 문서");
        assert.equal((await trim()).answer.ok, true);
        // Chromium 은 창이 사라지기 전에 닫기에 답한다
        await until(async () => (await live.tabs()).length === 1);
        assert.deepEqual(
          (await live.tabs()).map(({ url }) => url),
          [SHOP + "viewer"],
        );
      },
    );
  },
);
