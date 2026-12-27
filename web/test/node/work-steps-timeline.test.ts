import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import type {
  ActivityItem,
  ActivityState,
} from "../../src/components/chat/activity/activity-state.ts";
import type { ChatEvent } from "../../src/lib/chat-event.ts";
import type { SubtaskStep } from "../../src/lib/work-report.ts";
import { loadScreenModule } from "./avatar-sheet.ts";
import { visibleText } from "./screen-html.ts";

/**
 * 맡긴 일의 작업 과정이 비서가 한 일과 같은 줄로 그려지는지 본다(docs/features/agent/multi-task-card/spec.md 의 DECISION64).
 * 펼치고 다시 읽는 것은 work-report.spec.ts, 진행 중 세 줄은 work-in-view.spec.ts 가 본다.
 */

const ACTIVITY = join(
  import.meta.dirname,
  "../../src/components/chat/activity",
);
const { stepItems } = loadScreenModule<{
  stepItems: (steps: SubtaskStep[]) => ActivityItem[];
}>(join(ACTIVITY, "activity-steps.ts"));
const { applyChatEvent, emptyActivity } = loadScreenModule<{
  applyChatEvent: (state: ActivityState, event: ChatEvent) => ActivityState;
  emptyActivity: (startedAt: number) => ActivityState;
}>(join(ACTIVITY, "activity-state.ts"));
const { ActivityTimeline } = loadScreenModule<{
  ActivityTimeline: ComponentType<{ items: ActivityItem[] }>;
}>(join(ACTIVITY, "activity-timeline.tsx"));
const { ActivityTimelineItem } = loadScreenModule<{
  ActivityTimelineItem: ComponentType<{
    item: ActivityItem;
    compact?: boolean;
  }>;
}>(join(ACTIVITY, "activity-timeline-item.tsx"));

function step(
  toolName: string,
  fields: Partial<SubtaskStep> = {},
): SubtaskStep {
  return {
    toolName,
    connector: null,
    purpose: null,
    detail: null,
    durationMs: null,
    failed: false,
    blocked: false,
    ...fields,
  };
}

const draw = (items: ActivityItem[]) =>
  renderToStaticMarkup(createElement(ActivityTimeline, { items }));
const drawSteps = (...steps: SubtaskStep[]) => draw(stepItems(steps));

test("같은 도구 호출은 비서가 했든 맡겼든 똑같이 그려진다", () => {
  const steps = [
    step("web_search", { detail: "제주 날씨", durationMs: 1_200 }),
    step("web_extract", { detail: "example.com", failed: true }),
    step("terminal", { blocked: true }),
    step("mcp__demo__list", {
      connector: { service: "메모", title: "목록 보기" },
    }),
  ];
  const own = steps.reduce(
    (state, { toolName, connector, detail, durationMs, failed, blocked }) =>
      applyChatEvent(state, {
        type: "tool",
        phase: "completed",
        toolName,
        connector,
        detail: "가리지 않은 원문",
        shownDetail: detail,
        durationMs,
        failed,
        code: blocked ? "blocked" : null,
      }),
    emptyActivity(0),
  );
  const html = drawSteps(...steps);
  assert.equal(html, draw(own.items));
  const text = visibleText(html);
  for (const word of ["제주 날씨", "1초", "example.com", "실패"])
    assert.ok(text.includes(word), `${word}: ${text}`);
  assert.ok(text.includes("하지 못했어요"), text);
  assert.doesNotMatch(text, /실패했어요|막혔어요|원문/);
});

test("목적이 있으면 도구 문구 대신 목적을 보이고 덧붙임이 없으면 아래 글을 그리지 않는다", () => {
  const html = drawSteps(
    step("browser_page_click", { purpose: "소개 수정 창 열기" }),
    step("web_search"),
  );
  const text = visibleText(html);
  assert.ok(text.includes("소개 수정 창 열기"), text);
  assert.ok(text.includes("검색했어요"), text);
  assert.ok(!html.includes('data-testid="activity-detail"'));
});

test("목적이 다른 조작은 같은 도구라도 묶지 않고, 목적까지 같으면 그 목적이 남은 한 줄로 묶는다", () => {
  const click = (purpose: string | null, failed = false) =>
    step("browser_page_click", { purpose, failed });
  const separate = drawSteps(click("창 열기"), click("글 넣기"), click(null));
  assert.ok(!separate.includes('data-testid="activity-group"'));

  const text = visibleText(
    drawSteps(click("다음 쪽 보기"), click("다음 쪽 보기", true)),
  );
  assert.ok(text.includes("다음 쪽 보기 2번"), text);
  assert.ok(text.includes("2번 중 1번은 실패했어요"), text);
});

test("진행 중 카드의 줄은 같은 아이콘과 시간을 한 줄에 보이고 아래 덧붙임으로 높이를 늘리지 않는다", () => {
  const [item] = stepItems([
    step("web_search", { detail: "제주 날씨", durationMs: 2_000 }),
  ]);
  const html = renderToStaticMarkup(
    createElement(ActivityTimelineItem, { item, compact: true }),
  );
  assert.ok(html.includes('data-testid="activity-kind-icon"'));
  assert.ok(visibleText(html).includes("2초"));
  assert.ok(!html.includes("제주 날씨"));
});
