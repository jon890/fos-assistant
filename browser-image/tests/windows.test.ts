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
