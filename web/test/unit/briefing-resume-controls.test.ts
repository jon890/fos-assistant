import assert from "node:assert/strict";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType, type ReactNode } from "react";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import type { ResumeResult } from "../../src/lib/briefing-resume.ts";
import { parseResult } from "../../src/lib/result-block.ts";
import { loadScreenModule } from "../node/avatar-sheet.ts";

/**
 * [이어 하기] 가 갈 카드와 줄 아래 문구, 단추를 주는 조건을 서버 없이 본다(resume-yesterday 스펙 REQ6, REQ7, REQ8).
 * 그 카드가 실제로 화면에 들어오는 것과 대기 줄은 briefing-resume.spec.ts 가 본다.
 */

const CHAT = join(import.meta.dirname, "../../src/components/chat");
const { AnswerRowContexts, goToLiveCard, resumeNoticeOf } = loadScreenModule<{
  AnswerRowContexts: ComponentType<Record<string, unknown>>;
  goToLiveCard: (
    result: ResumeResult,
    openAnswer: (messageId: number, askIndex: number | null) => void,
    fallback?: boolean,
  ) => boolean;
  resumeNoticeOf: (result: unknown) => string | null;
}>(join(CHAT, "briefing-resume.tsx"));
const { ResultCard } = loadScreenModule<{
  ResultCard: ComponentType<Record<string, unknown>>;
}>(join(CHAT, "result-card.tsx"));

const ACTION_ID = "0f0e0d0c-0b0a-4908-8706-0504030201aa";
const HANDOFF_ID = "0190f5b4-0000-7000-8000-0000000000d7";
const ELSEWHERE = "0190f5b4-0000-7000-8000-00000000c001";

/** 대화에 함께 떠 있는 카드와, 그 카드를 찾는 선택자에 꼭 들어 있어야 하는 조각이다 */
const CARDS = {
  approval: `[data-approval-open="${ACTION_ID}"]`,
  handoff: `[data-handoff-card="${HANDOFF_ID}"]`,
  question: '[data-testid="delegated-ask"][data-ask-id="601"]',
  elsewhere: `[data-testid="elsewhere-conversation"][data-conversation-id="${ELSEWHERE}"]`,
  first: "[data-flow-todo]",
};

/** `shown` 카드만 떠 있는 대화를 만들고, 옮겨 간 카드의 이름을 차례로 모은다 */
function chat(t: TestContext, shown: (keyof typeof CARDS)[]) {
  const visited: string[] = [];
  const scroll = {
    dispatchEvent: () => true,
    querySelector: (selector: string) => {
      const name = shown.find((card) => selector.includes(CARDS[card]));
      return name
        ? {
            scrollIntoView: () => visited.push(name),
            dispatchEvent: () => true,
          }
        : null;
    },
  };
  Object.defineProperty(globalThis, "document", {
    configurable: true,
    value: {
      querySelector: (selector: string) =>
        selector === '[data-testid="message-scroll"]' ? scroll : null,
    },
  });
  t.after(() => Reflect.deleteProperty(globalThis, "document"));
  return visited;
}

const ALL = Object.keys(CARDS) as (keyof typeof CARDS)[];

function live(
  target: Partial<NonNullable<ResumeResult["target"]>>,
  extra: Record<string, unknown> = {},
): ResumeResult {
  return {
    outcome: "LIVE",
    conversationId: "room",
    defaultChat: true,
    target: {
      kind: null,
      id: null,
      messageId: null,
      askIndex: null,
      ...target,
    },
    ...extra,
  } as unknown as ResumeResult;
}

test("카드가 여럿 떠 있어도 응답이 가리킨 종류와 번호의 카드로만 간다", (t) => {
  const visited = chat(t, ALL);
  const opened: unknown[] = [];
  const open = (...answer: unknown[]) => opened.push(answer);
  goToLiveCard(live({ kind: "approval", id: ACTION_ID }), open);
  goToLiveCard(live({ kind: "handoff", id: HANDOFF_ID }), open);
  goToLiveCard(live({ kind: "question", id: "601" }), open);
  goToLiveCard(
    live(
      { kind: "approval", id: ACTION_ID },
      { defaultChat: false, conversationId: ELSEWHERE },
    ),
    open,
  );
  assert.deepEqual(visited, ["approval", "handoff", "question", "elsewhere"]);
  assert.deepEqual(opened, []);

  // 선택 카드는 스크롤이 아니라 그 답을 열어 답하지 않은 순번으로 간다.
  goToLiveCard(live({ kind: "ask", messageId: 39, askIndex: 1 }), open);
  assert.deepEqual(opened, [[39, 1]]);
  assert.equal(visited.length, 4);
});

test("질문 카드가 화면에 없으면 마지막 찾기에서만 대화 흐름의 첫 카드로 간다", (t) => {
  const visited = chat(t, ["first"]);
  const question = live({ kind: "question", id: "601" });
  assert.equal(
    goToLiveCard(question, () => {}, false),
    false,
  );
  assert.deepEqual(visited, []);
  assert.equal(
    goToLiveCard(question, () => {}),
    false,
  );
  assert.deepEqual(visited, ["first"]);
});

test("다시 시켰거나 이미 풀린 일이면 어느 카드로도 가지 않는다", (t) => {
  const visited = chat(t, ALL);
  for (const outcome of ["RESUMED", "ALREADY_RUNNING", "STOPPED"])
    goToLiveCard(live({ kind: "approval", id: ACTION_ID }, { outcome }), () =>
      assert.fail("답을 열지 않는다"),
    );
  assert.deepEqual(visited, []);
});

test("줄 아래 문구는 이미 풀린 일과 실패에만 있고, 카드로 갔거나 다시 시켰으면 없다", () => {
  const of = (outcome: string) =>
    resumeNoticeOf({ ok: true, data: { outcome } });
  assert.equal(of("ALREADY_RUNNING"), "이미 이어 가고 있어요");
  assert.equal(of("STOPPED"), "그만둔 일이에요");
  assert.equal(of("LIVE"), null);
  assert.equal(of("RESUMED"), null);
  assert.equal(
    resumeNoticeOf({ ok: false, code: "NETWORK", message: "" }),
    "이어 하지 못했어요. 다시 눌러 주세요",
  );
});

test("[이어 하기] 단추는 멈춘 일 줄에만 있고, 이어 하기를 주지 않은 대화에는 하나도 없다", () => {
  const block = parseResult(
    [
      '<result title="아침 브리핑">',
      '<item emoji="⏸" note="로그인에서 멈췄어요" resume="r1">두유 주문 이어 하기</item>',
      '<item emoji="📅" note="오후 3시">치과</item>',
      "</result>",
    ].join("\n"),
  );
  assert.ok(block);
  /** 줄마다 단추가 있는지다 */
  const buttons = (resume: unknown) => {
    const card: ReactNode = createElement(ResultCard, {
      block,
      resumeMessageId: 40,
    });
    const html = renderToStaticMarkup(
      createElement(
        AnswerRowContexts,
        {
          todos: () => [],
          resume,
          startedInChat: () => Promise.resolve(false),
          conversationId: "room",
          onOpenPlace() {},
        },
        card,
      ),
    );
    return html
      .split('data-testid="result-item"')
      .slice(1)
      .map((row) => /data-testid="resume-button"[^>]*>이어 하기</.test(row));
  };
  assert.deepEqual(
    buttons(() => {}),
    [true, false],
  );
  assert.deepEqual(buttons(null), [false, false]);
});
