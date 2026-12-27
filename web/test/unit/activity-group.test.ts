import assert from "node:assert/strict";
import test from "node:test";
import {
  finishedActivityTitle,
  groupActivityItems,
  type ActivityGroup,
  runningProgress,
} from "../../src/components/chat/activity/activity-group.ts";
import type { ActivityItem } from "../../src/components/chat/activity/activity-state.ts";
import type { ActivityUse } from "../../packages/shared/src/lib/tool-kind.ts";

function tool(name: string, extra: Partial<ActivityItem> = {}): ActivityItem {
  return {
    key: extra.key ?? name,
    kind: "tool",
    name,
    connector: null,
    detail: null,
    model: null,
    inputTokens: null,
    outputTokens: null,
    durationMs: null,
    state: "done",
    pairKey: null,
    ...extra,
  };
}

function helper(key: string, extra: Partial<ActivityItem> = {}): ActivityItem {
  return tool(key, { kind: "subagent", pairKey: key, ...extra, key });
}

function group(items: ActivityItem[]): ActivityGroup {
  const row = groupActivityItems(items)[0];
  assert.equal(row?.type, "group");
  return row as ActivityGroup;
}

test("바로 이은 같은 페이지 읽기는 개수가 오른 한 줄이고 하나면 숫자를 붙이지 않는다", () => {
  const many = groupActivityItems([
    tool("web_extract", { key: "a" }),
    tool("web_extract", { key: "b" }),
    tool("web_extract", { key: "c" }),
  ]);
  assert.equal(many.length, 1);
  assert.equal(
    many[0]?.type === "group" && many[0].label,
    "웹 페이지 3곳을 읽었어요",
  );

  const one = groupActivityItems([tool("web_extract", { key: "only" })]);
  assert.equal(one.length, 1);
  assert.equal(one[0]?.type, "item");
});

test("사이에 다른 일이 있으면 줄을 나누고 처음 나온 순서를 지킨다", () => {
  const rows = groupActivityItems([
    tool("web_search", { key: "s1" }),
    tool("web_search", { key: "s2" }),
    tool("web_extract", { key: "page" }),
    tool("web_search", { key: "s3" }),
  ]);
  assert.deepEqual(
    rows.map((row) => (row.type === "group" ? row.label : row.item.key)),
    ["2곳을 검색했어요", "page", "s3"],
  );
});

test("묶음 안의 실패는 줄에 적고 페이지는 못 열었다고 누르기와 검색, 기억은 실패했다고 말한다", () => {
  const pages = group([
    tool("web_extract", { key: "a" }),
    tool("web_extract", { key: "b", state: "failed" }),
    tool("web_extract", { key: "c" }),
    tool("web_extract", { key: "d", state: "unfinished" }),
    tool("web_extract", { key: "e", state: "result-missing" }),
  ]);
  assert.equal(pages.label, "웹 페이지 5곳을 읽었어요");
  assert.equal(pages.failure, "5곳 중 3곳은 못 열었어요");

  const failureOf = (name: string) =>
    group([tool(name, { key: "a" }), tool(name, { key: "b", state: "failed" })])
      .failure;
  assert.equal(failureOf("browser_page_open"), "2곳 중 1곳은 못 열었어요");
  assert.equal(failureOf("browser_page_click"), "2곳 중 1곳은 실패했어요");
  assert.equal(failureOf("web_search"), "2곳 중 1곳은 실패했어요");

  const memories = group([
    tool("memory_read", { key: "a" }),
    tool("memory_read", { key: "b", state: "failed" }),
    tool("memory_read", { key: "c" }),
  ]);
  assert.equal(memories.label, "기억 3개를 떠올렸어요");
  assert.equal(memories.failure, "3개 중 1개는 실패했어요");
});

test("도는 묶음은 도는 문장으로 세고 알약에는 그 줄의 차례만 붙인다", () => {
  const latest = tool("web_extract", { key: "b", state: "running" });
  const items = [tool("web_extract", { key: "a", state: "done" }), latest];
  assert.equal(group(items).label, "웹 페이지 2곳을 읽고 있어요");
  assert.equal(runningProgress(items, latest), "(2/2)");
  assert.equal(runningProgress(items, items[0]!), "(1/2)");

  const single = tool("web_search", { key: "only", state: "running" });
  assert.equal(runningProgress([single], single), null);
  assert.equal(runningProgress(items, null), null);
});

test("승인과 파일 저장과 막힌 줄은 같은 도구가 이어져도 한 줄씩 남는다", () => {
  const names = [
    "approval_resume",
    "content_draft_save",
    "write_file",
    "artifact_write",
    "file_space_put",
    "agent_delegate",
    "delegate_task",
  ];
  for (const name of names) {
    const rows = groupActivityItems([
      tool(name, { key: `${name}-1` }),
      tool(name, { key: `${name}-2` }),
    ]);
    assert.equal(rows.length, 2, name);
    assert.deepEqual(
      rows.map((row) => row.type),
      ["item", "item"],
    );
  }

  const blocked = groupActivityItems([
    tool("web_extract", { key: "a" }),
    tool("web_extract", { key: "b", state: "blocked" }),
    tool("web_extract", { key: "c" }),
  ]);
  assert.deepEqual(
    blocked.map((row) => row.type),
    ["item", "item", "item"],
  );
});

test("도우미 하나는 그 아래 도구를 보이고 바로 이은 셋은 맡긴 일 한 줄로 접는다", () => {
  const single = groupActivityItems([
    helper("쇼핑", { name: "쇼핑 담당" }),
    tool("web_search", { key: "search", parent: "쇼핑", detail: "운동화" }),
  ]);
  assert.deepEqual(
    single.map((row) => (row.type === "item" ? row.item.key : row.label)),
    ["쇼핑", "search"],
  );

  const third = helper("셋", { state: "failed" });
  const rows = groupActivityItems([
    helper("하나"),
    tool("web_search", { key: "child", parent: "하나" }),
    helper("둘", { state: "running" }),
    third,
  ]);
  assert.equal(rows.length, 1);
  const bundled = rows[0] as ActivityGroup;
  assert.equal(bundled.label, "일 3개를 맡고 있어요");
  assert.equal(bundled.failure, "3번 중 1번은 실패했어요");
  assert.deepEqual(
    bundled.shown.map((item) => item.key),
    ["하나", "둘", "셋"],
  );
  assert.equal(bundled.items.length, 4);
  const items = [
    helper("하나"),
    tool("web_search", { key: "child", parent: "하나" }),
    helper("둘", { state: "running" }),
    third,
  ];
  assert.equal(runningProgress(items, items[1]!), "(1/3)");
});

test("끝난 머리줄은 많이 한 일부터 세고 한 번은 숫자를 빼며 실패를 같은 줄에 적는다", () => {
  const items = [
    ...Array.from({ length: 7 }, (_, index) =>
      tool("memory_read", { key: `memory-${index}` }),
    ),
    ...Array.from({ length: 5 }, (_, index) =>
      tool("web_extract", { key: `page-${index}` }),
    ),
    tool("web_search", { key: "search", state: "failed" }),
  ];
  assert.equal(
    finishedActivityTitle({
      items,
      uses: [],
      outcome: "done",
      duration: "38초",
    }),
    "38초 동안 작업했어요 · 기억 7 · 페이지 5 · 검색 · 1곳 실패",
  );
  assert.equal(
    finishedActivityTitle({
      items: [tool("web_search")],
      uses: [],
      outcome: "done",
      duration: null,
    }),
    "작업했어요 · 검색",
  );
  assert.equal(
    finishedActivityTitle({
      items: [
        tool("fake-tool", { key: "a" }),
        tool("fake-reader", { key: "b" }),
      ],
      uses: [],
      outcome: "done",
      duration: "1분 12초",
    }),
    "1분 12초 동안 작업했어요 · 다른 작업 2",
  );
});

test("실행 트리를 읽기 전에는 종류 이름만 나열하고 항목이 비면 요약을 쓰지 않는다", () => {
  const uses: ActivityUse[] = [
    { kind: "TOOL", toolName: "web_search" },
    { kind: "TOOL", toolName: "web_extract" },
    { kind: "TOOL", toolName: "memory_read" },
    { kind: "TOOL", toolName: "terminal" },
    { kind: "SUBAGENT" },
  ];
  assert.equal(
    finishedActivityTitle({
      items: null,
      uses,
      outcome: "done",
      duration: null,
    }),
    "작업했어요 · 웹 검색 · 페이지 읽기 · 기억 외 2",
  );
  assert.equal(
    finishedActivityTitle({
      items: null,
      uses: [{ kind: "TOOL", toolName: "web_search" }],
      outcome: "failed",
      duration: null,
    }),
    "끝까지 하지 못했어요 · 웹 검색",
  );
  assert.equal(
    finishedActivityTitle({
      items: [],
      uses,
      outcome: "done",
      duration: null,
    }),
    "차례로 정리했어요",
  );
  assert.equal(
    finishedActivityTitle({
      items: [tool("web_search")],
      uses: [],
      outcome: "stopped",
      duration: "3초",
    }),
    "3초 동안 하다가 멈췄어요 · 검색",
  );
});
