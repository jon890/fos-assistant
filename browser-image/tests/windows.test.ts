import { ScreenService } from "../service/screen-service.ts";
import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { BrowserConnection } from "../service/connection.ts";
import { cdpHttp, DeadlineExceeded } from "../service/operations.ts";
import { BrowserWindows, WindowOrder } from "../service/windows.ts";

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

test("목록 순서가 뒤집혀도 자식 창을 현재 창으로 두고 비활성 중계의 자손을 제외한다", () => {
  const order = new WindowOrder();
  const pages = ["parent", "child"].map((id) => ({ id, url: id }));
  const parents = new Map([["child", "parent"]]);
  assert.equal(
    order.snapshot(pages, parents, [], new Set()).currentTabId,
    "child",
  );
  assert.equal(
    order.snapshot(pages.toReversed(), parents, [], new Set()).currentTabId,
    "child",
  );
  assert.equal(
    order.snapshot(
      pages,
      parents,
      [{ id: "parent", active: false, guarded: false }],
      new Set(),
    ).currentTabId,
    null,
  );
});

test("임시 탭만 남으면 현재 창이 비고 목록을 읽어도 다른 창이 생기지 않는다", () => {
  const order = new WindowOrder();
  assert.deepEqual(
    order.snapshot(
      [{ id: "one", url: "about:blank" }],
      new Map(),
      [],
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
    exclusive: (_signal: AbortSignal, work: () => unknown) => work(),
    snapshot: async () => ({
      currentTabId: current,
      tabs: pages.filter((page) => page.id === current),
    }),
    hiddenPages: () => new Set(["temp"]),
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
      close: async (id: string) => {
        calls.push("close " + id);
      },
    },
  };
  return {
    calls,
    pages,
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

test("닫기는 지금 있는 창 가운데 요청한 번호만 닫고 임시 탭과 없는 번호는 건너뛴다", async () => {
  const { service, calls } = fakeWindows();
  const signal = new AbortController().signal;
  assert.deepEqual(
    await service.run(
      "screen.close",
      { tabIds: ["child", "temp", "gone"] },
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

test("중계는 자기 창과 다섯 조상, 로그인은 다섯 조상까지 읽기와 사진을 막는다", async () => {
  const order = new WindowOrder();
  for (let depth = 0; depth < 6; depth++)
    order.parents.set(String(depth), String(depth + 1));
  const state = {
    order,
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
        const protectedTab = depth <= 5 && (kind === "relay" || depth > 0);
        await assert.rejects(
          service.run(op, body, "tool", new AbortController().signal),
          { code: protectedTab ? "tab_in_use" : "blocked_site" },
        );
      }
    }
  }
});
