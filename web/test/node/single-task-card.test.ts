import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import radix from "../../node_modules/radix-ui/dist/index.js";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import type { TaskCard } from "../../src/lib/task-card.ts";
import { taskCardFixture } from "../browser/task-card-fixture.ts";
import { loadScreenModule } from "./avatar-sheet.ts";
import { taggedParts, visibleText } from "./screen-html.ts";

/**
 * 맡긴 일 카드의 상태마다 보이는 글과 단추를 실제 부품으로 그려 본다(docs/features/agent/multi-task-card/README.md).
 * 카드의 자리와 이동, 메뉴와 확인 창은 task-card.spec.ts 가 본다.
 */

const CHAT = join(import.meta.dirname, "../../src/components/chat");
const { TaskCardView } = loadScreenModule<{
  TaskCardView: ComponentType<Record<string, unknown>>;
}>(join(CHAT, "task-card.tsx"));
const { AvatarFigureProvider } = loadScreenModule<{
  AvatarFigureProvider: ComponentType<{ value: unknown; children?: unknown }>;
}>(
  join(
    import.meta.dirname,
    "../../packages/shared/src/components/agent/avatar-figure.tsx",
  ),
);
const { ApprovalRejected } = loadScreenModule<{
  ApprovalRejected: ComponentType<{ action: unknown }>;
}>(join(CHAT, "approval-rejected.tsx"));

const SHOPPING = {
  code: "shopping",
  name: "쇼핑 담당",
  icon: null,
  color: null,
};
const MENU = "맡긴 일 메뉴";

/** 카드 하나를 그려 부분마다의 글과 단추 이름을 돌려준다. 그리지 않은 부분은 undefined 다. */
function draw(state: TaskCard["state"], extra: Partial<TaskCard> = {}) {
  const card = createElement(TaskCardView, {
    card: taskCardFixture({
      taskId: 1007,
      answerExecutionId: 7,
      state,
      agent: SHOPPING,
      startedAt: "2026-11-29T00:00:00Z",
      ...extra,
    }),
    actions: { handoffsOf: () => [], onRetryDelivery() {} },
    renderApproval: (id: string) =>
      createElement("i", { "data-testid": "approval" }, id),
  });
  const html = renderToStaticMarkup(
    createElement(
      AvatarFigureProvider,
      // 비서의 그림은 보지 않는다.
      { value: () => null },
      createElement(radix.Tooltip.Provider, null, card),
    ),
  );
  const text = (testId: string) => taggedParts(html, testId)[0]?.text;
  return {
    html,
    name: text("task-card-name"),
    state: text("task-card-state"),
    elapsed: text("task-card-elapsed"),
    progress: text("task-card-progress"),
    delivery: text("delivery-status"),
    approvals: taggedParts(html, "approval").map((part) => part.text),
    buttons: [...html.matchAll(/<button([^>]*)>(.*?)<\/button>/g)].map(
      ([, tag, body]) =>
        /aria-label="([^"]*)"/.exec(tag)?.[1] ?? visibleText(body),
    ),
  };
}

/** 하위 작업이 하나인 일 카드의 칸이다. */
const WORK: Partial<TaskCard> = {
  taskId: null,
  workId: 77,
  subtasks: [
    {
      subtaskId: 1,
      offerIds: [],
      asks: [],
      lastStepAt: null,
      name: "운동화 찾기",
      agent: SHOPPING,
      state: "RUNNING",
      progress: null,
      handoffIds: [],
      approvalIds: [],
      report: null,
      stepCount: 0,
    },
  ],
};

test("카드는 상태마다 정한 글과 그 상태의 단추만 보인다", () => {
  for (const [state, label, buttons, extra] of [
    ["RUNNING", "진행 중", [MENU], {}],
    ["NEEDS_ACTION", "확인 필요", [MENU], {}],
    ["DEFERRED", "나중에 하기로 했어요", [MENU], {}],
    ["SUCCEEDED", "끝났어요", ["결과 보기", MENU], { resultExecutionId: 7 }],
    ["SUCCEEDED", "끝났어요", [MENU], {}],
    ["FAILED", "실패했어요", ["다시 맡기기", MENU], {}],
    ["STOPPED", "그만뒀어요", [MENU], {}],
  ] as const) {
    const card = draw(state, extra);
    assert.equal(card.state, label);
    assert.deepEqual(card.buttons, buttons, state);
  }
});

test("끝난 카드는 초록, 확인이 필요한 카드는 노란 알약이고 나머지 상태와 일부만 끝난 카드는 글자다", () => {
  const pill = (state: TaskCard["state"], extra: Partial<TaskCard> = {}) => {
    const { html } = draw(state, extra);
    const [tag] = /<span[^>]*data-testid="task-card-state"[^>]*>/.exec(html)!;
    return /data-variant="([^"]*)"/.exec(tag)?.[1];
  };
  assert.equal(pill("SUCCEEDED"), "success");
  assert.equal(pill("NEEDS_ACTION"), "warning");
  assert.equal(pill("SUCCEEDED", { ...WORK, partial: true }), undefined);
  for (const state of ["RUNNING", "FAILED", "STOPPED", "TIMED_OUT"] as const)
    assert.equal(pill(state), undefined, state);
});

test("카드 머리는 작업 이름이고 없으면 에이전트 이름이며, 지난 시간은 끝나지 않은 카드에만 있다", () => {
  assert.equal(draw("RUNNING").name, "쇼핑 담당에게 맡긴 일");
  const named = draw("RUNNING", { title: "두유 주문" });
  assert.equal(named.name, "두유 주문");
  assert.ok(!named.html.includes("쇼핑 담당에게 맡긴 일"));
  assert.match(named.elapsed ?? "", /째$/);
  const ended = draw("SUCCEEDED", { title: "두유 주문" });
  assert.equal(ended.name, "두유 주문");
  assert.equal(ended.elapsed, undefined);
});

test("진행 중 카드의 한 줄은 도구 문구이고 중간 안내가 있으면 그 글이며, 끝난 카드에는 없다", () => {
  const tool = { text: null, toolName: "web_search", connector: null };
  const interim = {
    text: "운동화 3개를 찾았어요",
    toolName: null,
    connector: null,
  };
  const running = draw("RUNNING", { progress: tool });
  assert.equal(running.progress, "검색하고 있어요");
  assert.ok(!running.html.includes("data-interim"));
  const said = draw("RUNNING", { progress: interim });
  assert.equal(said.progress, "비서 안내 운동화 3개를 찾았어요");
  assert.ok(said.html.includes('data-interim="true"'));
  assert.equal(draw("SUCCEEDED", { progress: interim }).progress, undefined);
});

test("그만둔 카드는 접혀도 딸린 승인을 품고, 그 승인은 단추 없이 일을 그만둬서 거절됐다고 알린다", () => {
  assert.deepEqual(draw("STOPPED", { approvalIds: ["a1"] }).approvals, ["a1"]);
  const rejected = (errorCode: string | null, status = "REJECTED") =>
    visibleText(
      renderToStaticMarkup(
        createElement(ApprovalRejected, { action: { status, errorCode } }),
      ),
    );
  assert.equal(rejected("task_stopped"), "일을 그만둬서 거절됐어요");
  assert.equal(rejected(null), "거절됐어요");
  assert.equal(rejected(null, "PENDING"), "");
});

test("하위 작업이 하나인 일 카드는 맡긴 일 카드와 같은 모양이고 일 번호의 열쇠를 갖는다", () => {
  const card = draw("RUNNING", WORK);
  assert.match(card.html, /data-testid="task-card" data-task-key="work:77"/);
  assert.equal(card.state, "진행 중");
  assert.equal(card.name, "쇼핑 담당에게 맡긴 일");
  assert.deepEqual(card.buttons, [MENU]);
});

test("결과 답이 실패한 일 카드에만 「결과 다시 전달」 이 있고 끝난 일 카드에는 메뉴가 없다", () => {
  const failed = draw("SUCCEEDED", {
    ...WORK,
    resultDelivery: { deliveryId: 31, status: "FAILED" },
  });
  assert.equal(failed.state, "끝났어요");
  assert.equal(failed.delivery, "결과를 정리하지 못했어요");
  assert.deepEqual(failed.buttons, ["결과 다시 전달"]);
  const delivered = draw("SUCCEEDED", {
    ...WORK,
    resultDelivery: { deliveryId: 31, status: "SUCCEEDED" },
  });
  assert.equal(delivered.delivery, undefined);
  assert.deepEqual(delivered.buttons, []);
});
