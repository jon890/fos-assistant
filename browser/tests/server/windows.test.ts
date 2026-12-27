import { createHash } from "node:crypto";
import { filledValues } from "../../service/act/filled-values.ts";
import { ScreenService } from "../../service/server/screen-service.ts";
import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { BrowserConnection } from "../../service/server/connection.ts";
import type { OpenDialogs, TabDialog } from "../../service/act/dialogs.ts";
import { safeClose } from "../../service/act/dialogs.ts";
import {
  type CdpPage,
  cdpHttp,
  DeadlineExceeded,
  trimStartup,
} from "../../service/server/operations.ts";
import type { Operation } from "../../service/server/protocol.ts";
import { ScreenFailure } from "../../service/server/sites.ts";
import { BrowserWindows, WindowOrder } from "../../service/server/windows.ts";
import { idleOpenings } from "../support/idle-openings.ts";

test("원격 화면의 탭 목록은 브라우저에 붙지 못한 동안 재연결을 기다리지 않고 시간 초과를 돌려준다", async (t) => {
  const directory = mkdtempSync(join(tmpdir(), "fos-disconnected-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const windows = new BrowserWindows(
    cdpHttp(0),
    new BrowserConnection(0),
    directory,
  );
  const service = new ScreenService(windows);
  await assert.rejects(
    service.run(
      "screen.tabs",
      { pluginTabs: [] },
      "screen",
      new AbortController().signal,
    ),
    DeadlineExceeded,
  );
});

test("목록 순서가 뒤집혀도 자식 창을 현재 창으로 둔다", () => {
  const order = new WindowOrder();
  const pages = ["parent", "child"].map((id) => ({ id, url: id }));
  const parents = new Map([["child", "parent"]]);
  assert.equal(order.snapshot(pages, parents, new Set()).currentTabId, "child");
  assert.equal(
    order.snapshot(pages.toReversed(), parents, new Set()).currentTabId,
    "child",
  );
});

test("임시 탭만 남으면 현재 창이 비고 목록을 읽어도 다른 창이 생기지 않는다", () => {
  const order = new WindowOrder();
  assert.deepEqual(
    order.snapshot(
      [{ id: "one", url: "about:blank" }],
      new Map(),
      new Set(["one"]),
    ),
    { currentTabId: null, tabs: [] },
  );
});

test("맞추기는 보호 창과 현재 창을 두고 일 끝 정리는 첫 창도 닫는다. 앞 Control Plane 이 보낸 onlyOverflow 는 읽지 않고 받는다", async () => {
  const closed: string[] = [];
  const pages = ["first", "guarded", "old", "current"].map((id) => ({
    id,
    url: "https://example.org/",
  }));
  const state = {
    order: { order: pages.map((p) => p.id) },
    openings: idleOpenings,
    exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
    snapshot: async () => ({ currentTabId: "current", tabs: pages }),
    cdp: {
      close: async (id: string) => {
        closed.push(id);
      },
    },
  };
  const service = new ScreenService(state as unknown as BrowserWindows);
  const request = {
    pluginTabs: [],
    guardedTabIds: ["guarded"],
    maxAttached: 1,
    finishing: false,
    onlyOverflow: true,
  };
  await service.run(
    "screen.trim",
    request,
    "tool",
    new AbortController().signal,
  );
  assert.deepEqual(closed, ["old"]);
  closed.length = 0;
  await service.run(
    "screen.trim",
    { ...request, finishing: true },
    "tool",
    new AbortController().signal,
  );
  assert.deepEqual(closed, ["first", "old"]);
  closed.length = 0;
  const { onlyOverflow: _, ...without } = request;
  await service.run(
    "screen.trim",
    without,
    "tool",
    new AbortController().signal,
  );
  assert.deepEqual(closed, ["old"]);
});

test("recover는 죽은 창 번호만 정리하고, 맨 앞 창을 닫을 때만 빈 창을 먼저 만든다", async () => {
  const calls: string[] = [];
  const state = {
    order: { order: ["first", "current"] },
    connection: { isCrashed: async (id: string) => id === "first" },
    openings: idleOpenings,
    exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
    snapshot: async () => ({ currentTabId: null, tabs: [] }),
    cdp: {
      create: async (url: string) => {
        calls.push(url);
        return { id: "blank", url };
      },
      close: async (id: string) => {
        calls.push(id);
      },
    },
  };
  const service = new ScreenService(state as unknown as BrowserWindows);
  const signal = new AbortController().signal;
  await service.run("screen.tabs", { pluginTabs: [] }, "screen", signal);
  await service.run("screen.recover", { tabId: "current" }, "tool", signal);
  assert.deepEqual(calls, []);
  await service.run("screen.recover", { tabId: "first" }, "tool", signal);
  assert.deepEqual(calls, ["about:blank", "first"]);
});

/** 창 목록과 닫기, 빈 화면, 카드 그림이 쓰는 창 상태의 대역이다. */
function fakeWindows(current: string | null = "parent", errorText = "") {
  const calls: string[] = [];
  const pages = [
    { id: "parent", url: "https://example.org/" },
    { id: "child", url: "https://example.org/popup" },
    { id: "temp", url: "about:blank#temp" },
  ];
  const order = new WindowOrder();
  order.parents.set("child", "parent");
  const state = {
    order,
    crashed: new Set<string>(),
    connection: { known: () => true, isCrashed: async () => false },
    openings: idleOpenings,
    exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
    snapshot: async () => ({
      currentTabId: current,
      tabs: pages.filter((page) => page.id === current),
    }),
    hiddenPages: () => new Set(["temp"]),
    isLogin: (id: string) => id === "login",
    session: async (id: string) => ({
      session: {
        send: async (method: string, params: { url: string }) => {
          calls.push(`${id} ${method} ${params.url}`);
          return { errorText };
        },
      },
    }),
    cdp: {
      pages: async () => pages,
      close: async (id: string): Promise<void | false> => {
        calls.push("close " + id);
      },
    },
  };
  return {
    calls,
    pages,
    state,
    service: new ScreenService(state as unknown as BrowserWindows),
  };
}

test("창 목록은 임시 탭을 빼고 모든 창과 그 창을 연 창을 돌려준다", async () => {
  const { service } = fakeWindows();
  assert.deepEqual(
    await service.run(
      "screen.windows",
      {},
      "tool",
      new AbortController().signal,
    ),
    {
      tabs: [
        { id: "parent", url: "https://example.org/", openerTabId: "" },
        {
          id: "child",
          url: "https://example.org/popup",
          openerTabId: "parent",
        },
      ],
    },
  );
});

const hash = (url: string) => createHash("sha256").update(url).digest("hex");

test("주소 지문 목록이 없거나 배열이면 요청을 거절하고 창을 닫지 않는다", async () => {
  const { service, calls } = fakeWindows();
  const signal = new AbortController().signal;
  for (const body of [
    { tabIds: ["child"] },
    { tabIds: ["child"], urlHashes: [] },
  ]) {
    await assert.rejects(service.run("screen.close", body, "tool", signal), {
      code: "internal",
    });
    assert.deepEqual(calls, []);
  }
});

test("주소가 바뀐 창과 로그인 전용 창, 마지막 창은 닫지 않는다", async () => {
  const { service, pages, calls } = fakeWindows();
  const close = (id: string, url: string) =>
    service.run(
      "screen.close",
      { tabIds: [id], urlHashes: { [id]: hash(url) } },
      "tool",
      new AbortController().signal,
    );
  assert.deepEqual(await close("child", "https://example.org/"), { closed: 0 });
  pages[1].id = "login";
  assert.deepEqual(await close("login", pages[1].url), { closed: 0 });
  pages.splice(1, 1);
  assert.deepEqual(await close("parent", pages[0].url), { closed: 0 });
  assert.deepEqual(calls, []);
});

test("목록에 가린 주소를 준 창도 닫는다", async () => {
  const { service, pages, calls } = fakeWindows();
  filledValues.note("windows-pw-1");
  pages[1].url = "https://example.org/popup?pw=windows-pw-1";
  const shown = filledValues.mask({ url: pages[1].url }).url;
  assert.notEqual(shown, pages[1].url);
  assert.deepEqual(
    await service.run(
      "screen.close",
      { tabIds: ["child"], urlHashes: { child: hash(shown) } },
      "tool",
      new AbortController().signal,
    ),
    { closed: 1 },
  );
  assert.deepEqual(calls, ["close child"]);
});

test("닫은 창이 목록에 잠시 남아도 마지막 창 하나를 남긴다", async () => {
  const { service, calls, pages } = fakeWindows();
  const urlHashes = Object.fromEntries(
    pages.map((page) => [page.id, hash(page.url)]),
  );
  assert.deepEqual(
    await service.run(
      "screen.close",
      { tabIds: ["child", "parent"], urlHashes },
      "tool",
      new AbortController().signal,
    ),
    { closed: 1 },
  );
  assert.deepEqual(calls, ["close child"]);
});

test("닫기 직전에 프레임의 창이 떠 닫지 않고 남긴 창은 닫은 수에 넣지 않는다", async () => {
  const { service, state, pages } = fakeWindows();
  state.cdp.close = async () => false;
  assert.deepEqual(
    await service.run(
      "screen.close",
      { tabIds: ["child"], urlHashes: { child: hash(pages[1].url) } },
      "tool",
      new AbortController().signal,
    ),
    { closed: 0 },
  );
});

test("닫기는 지금 있는 창 가운데 요청한 번호만 닫고 임시 탭과 없는 번호는 건너뛴다", async () => {
  const { service, calls } = fakeWindows();
  const signal = new AbortController().signal;
  assert.deepEqual(
    await service.run(
      "screen.close",
      {
        tabIds: ["child", "temp", "gone"],
        urlHashes: {
          child: hash("https://example.org/popup"),
          temp: hash("about:blank#temp"),
        },
      },
      "tool",
      signal,
    ),
    { closed: 1 },
  );
  assert.deepEqual(calls, ["close child"]);
  await assert.rejects(
    service.run("screen.close", { tabIds: "child" }, "tool", signal),
    { code: "internal" },
  );
  await assert.rejects(
    service.run(
      "screen.close",
      { tabIds: Array.from({ length: 51 }, (_, index) => "t" + index) },
      "tool",
      signal,
    ),
    { code: "internal" },
  );
});

test("빈 화면 보내기는 지금 화면만 about:blank 로 보내고, 지금 화면이 없으면 창을 만들지 않는다", async () => {
  const signal = new AbortController().signal;
  const { service, calls } = fakeWindows();
  assert.deepEqual(await service.run("screen.blank", {}, "tool", signal), {
    tabId: "parent",
  });
  assert.deepEqual(calls, ["parent Page.navigate about:blank"]);
  const none = fakeWindows(null);
  assert.deepEqual(
    await none.service.run("screen.blank", {}, "tool", signal),
    {},
  );
  assert.deepEqual(none.calls, []);
});

test("빈 화면 이동을 Chromium이 거절하면 성공으로 알리지 않는다", async () => {
  const { service } = fakeWindows("parent", "net::ERR_ABORTED");
  await assert.rejects(
    service.run("screen.blank", {}, "tool", new AbortController().signal),
    { code: "page_unreachable" },
  );
});

test("닫기 요청의 창 번호 상한은 중복을 빼기 전에 검사한다", async () => {
  const { service, calls } = fakeWindows();
  await assert.rejects(
    service.run(
      "screen.close",
      { tabIds: Array(51).fill("child") },
      "tool",
      new AbortController().signal,
    ),
    { code: "internal" },
  );
  assert.deepEqual(calls, []);
});

test("카드 그림은 공개 웹 주소가 아닌 빈 화면을 찍지 않는다", async () => {
  const { service, pages, calls } = fakeWindows();
  const tab = pages[0];
  tab.url = "about:blank";
  await assert.rejects(
    service.run(
      "screen.frame",
      { tabId: tab.id, ownedSites: [] },
      "tool",
      new AbortController().signal,
    ),
    { code: "blocked_site" },
  );
  assert.deepEqual(calls, []);
});

test("카드 그림은 없는 창과 임시 탭, 플러그인이 맡는 사이트의 창을 찍지 않는다", async () => {
  const { service, calls } = fakeWindows();
  const signal = new AbortController().signal;
  for (const tabId of ["gone", "temp"])
    await assert.rejects(
      service.run("screen.frame", { tabId, ownedSites: [] }, "tool", signal),
      { code: "page_changed" },
    );
  await assert.rejects(
    service.run(
      "screen.frame",
      {
        tabId: "parent",
        ownedSites: [{ host: "example.org", connectorId: "probe" }],
      },
      "tool",
      signal,
    ),
    { code: "owned_site" },
  );
  await assert.rejects(
    service.run("screen.frame", { tabId: "parent" }, "tool", signal),
    { code: "internal" },
  );
  assert.deepEqual(calls, []);
});

/** 이동 직후처럼 목록의 주소가 비어 있다가 urls 의 차례로 보이는 탭 하나다. */
function settling(...urls: (string | null)[]) {
  let asked = 0;
  let now = 0;
  const order = new WindowOrder();
  const state = {
    order,
    crashed: new Set<string>(),
    // 사이트 판정을 지나면 처음 닿는 곳이다. 통과한 것을 여기서 끊어 알린다
    connection: {
      known: () => {
        throw new ScreenFailure("tab_crashed");
      },
    },
    openings: idleOpenings,
    exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
    snapshot: async () => ({
      currentTabId: "tab",
      tabs: [{ id: "tab", url: "" }],
    }),
    hiddenPages: () => new Set(),
    isLogin: () => false,
    cdp: {
      pages: async () => {
        now += 100;
        const url = urls[Math.min(asked++, urls.length - 1)];
        return url === null ? [] : [{ id: "tab", url }];
      },
    },
  };
  const service = new ScreenService(
    state as unknown as BrowserWindows,
    () => now,
  );
  const inspected: string[] = [];
  const run = (op: Operation, more: object = {}) =>
    service.run(
      op,
      {
        ownedSites: [{ host: "owned.example.org", connectorId: "shop" }],
        excludedTabIds: [],
        busyRootTabIds: { relay: [], login: [] },
        tabId: "tab",
        ...more,
      },
      "tool",
      new AbortController().signal,
      (url) => inspected.push(url),
    );
  return { run, inspected, asked: () => asked };
}

const PRESS = {
  actId: "act-1",
  documentUrl: "https://example.org/",
  document: "doc",
  steps: [
    {
      action: "click",
      effect: "approved",
      target: {
        ref: "e1",
        kind: "button",
        label: "다음",
        human: false,
        state: "",
      },
    },
  ],
};

test("이동 직후 목록의 주소가 비어 있으면 적힐 때까지 기다려 그 주소로 사이트를 판정한다", async () => {
  for (const [op, more] of [
    ["screen.read", {}],
    ["screen.screenshot", {}],
    ["screen.act", PRESS],
    ["screen.frame", {}],
  ] as const) {
    // screen.frame 은 목록에서 탭을 찾으며 한 번 더 읽는다
    const open = settling("", "", "https://example.org/");
    await assert.rejects(open.run(op, more), { code: "tab_crashed" }, op);
    assert.deepEqual(open.inspected, ["https://example.org/"], op);
    // 기다린 끝에 적힌 주소에도 막는 규칙은 그대로다
    for (const [url, code] of [
      ["http://127.0.0.1/", "blocked_site"],
      ["about:blank", "blocked_site"],
      ["https://owned.example.org/", "owned_site"],
    ])
      await assert.rejects(settling("", url).run(op, more), { code }, op + url);
  }
});

test("주소가 끝내 적히지 않으면 빈 화면처럼 blocked_site 로, 기다리는 사이 탭이 닫히면 화면이 바뀐 것으로 끝낸다", async () => {
  for (const op of ["screen.read", "screen.frame"] as const) {
    const empty = settling("");
    await assert.rejects(empty.run(op), { code: "blocked_site" }, op);
    assert.ok(empty.asked() <= 7, `${op} 가 상한 안에 끝난다`);
    await assert.rejects(settling("", null).run(op), { code: "page_changed" });
  }
});

test("로그인 창의 자손은 다섯 단계까지 보호하고 예전 중계 목록은 무시한다", async () => {
  const order = new WindowOrder();
  for (let depth = 0; depth < 6; depth++)
    order.parents.set(String(depth), String(depth + 1));
  const state = {
    order,
    openings: idleOpenings,
    exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
    snapshot: async () => ({
      currentTabId: "0",
      tabs: [{ id: "0", url: "about:blank" }],
    }),
  };
  const service = new ScreenService(state as unknown as BrowserWindows);
  for (const op of ["screen.read", "screen.screenshot"] as const) {
    for (const kind of ["relay", "login"]) {
      for (let depth = 0; depth <= 6; depth++) {
        const busyRootTabIds = {
          relay: [],
          login: [],
          [kind]: [String(depth)],
        };
        const body = {
          pluginTabs: [],
          blockedSites: [],
          ownedSites: [],
          excludedTabIds: [],
          busyRootTabIds,
        };
        const protectedTab = kind === "login" && depth > 0 && depth <= 5;
        await assert.rejects(
          service.run(op, body, "tool", new AbortController().signal),
          { code: protectedTab ? "tab_in_use" : "blocked_site" },
        );
      }
    }
  }
});

test("프레임이 띄운 창이 남은 탭은 켠 직후 정리와 임시 탭 닫기도 남기고 닫은 수에 넣지 않으며, 창이 없어지면 닫는다", async (t) => {
  const directory = mkdtempSync(join(tmpdir(), "fos-framed-"));
  t.after(() => rmSync(directory, { recursive: true, force: true }));
  const open = new Map<string, TabDialog>();
  const ask = (id: string, kind: string, framed: boolean) =>
    open.set(id, { id: 1, kind, message: "", urls: [], framed });
  let pages: CdpPage[] = ["blank", "alert", "top", "leave"].map((id) => ({
    id,
    url: id === "blank" ? "about:blank" : "https://example.org/",
  }));
  const cdp = safeClose(
    {
      version: async () => {},
      pages: async () => pages,
      create: async (url) => {
        pages.push({ id: "temp", url });
        return pages.at(-1)!;
      },
      close: async (id) => {
        pages = pages.filter((page) => page.id !== id);
      },
    },
    { current: (id) => open.get(id) } as OpenDialogs,
  );
  const { signal } = new AbortController();
  ask("alert", "alert", true);
  ask("top", "confirm", false);
  ask("leave", "beforeunload", true);
  assert.deepEqual(await trimStartup(cdp, signal, 0), { closed: 2 });
  assert.deepEqual(
    pages.map(({ id }) => id),
    ["blank", "alert"],
  );

  const windows = new BrowserWindows(cdp, new BrowserConnection(0), directory);
  await windows.temporary("dedicated", signal);
  ask("temp", "confirm", true);
  assert.equal(await windows.closeTemporary("temp"), false);
  assert.ok(windows.isLogin("temp"), "다음 닫기가 로그인 창으로 알아본다");
  assert.ok(pages.some(({ id }) => id === "temp"));
  open.delete("temp");
  assert.equal(await windows.closeTemporary("temp"), true);
  assert.ok(!pages.some(({ id }) => id === "temp"));
});
