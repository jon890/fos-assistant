import assert from "node:assert/strict";
import test from "node:test";
import { WindowOrder } from "../service/windows.ts";

test("목록 순서가 뒤집혀도 자식 창을 현재 창으로 두고 비활성 중계의 자손을 제외한다", () => {
  const order = new WindowOrder();
  const pages = ["parent", "child"].map(id => ({ id, url: id }));
  const parents = new Map([["child", "parent"]]);
  assert.equal(order.snapshot(pages, parents, [], new Set()).currentTabId, "child");
  assert.equal(order.snapshot(pages.toReversed(), parents, [], new Set()).currentTabId, "child");
  assert.equal(order.snapshot(pages, parents, [{ id: "parent", active: false, guarded: false }], new Set()).currentTabId, null);
});

test("임시 탭만 남으면 현재 창이 비고 목록을 읽어도 다른 창이 생기지 않는다", () => {
  const order = new WindowOrder();
  assert.deepEqual(order.snapshot([{ id: "one", url: "about:blank" }], new Map(), [], new Set(["one"])), { currentTabId: null, tabs: [] });
});
