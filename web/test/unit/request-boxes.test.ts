import assert from "node:assert/strict";
import test from "node:test";
import { formatSentAt } from "../../packages/shared/src/lib/format.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";
import {
  requestBoxes,
  type BoxPlace,
} from "../../src/components/chat/request-boxes.ts";
import { visibleTurns } from "../../src/components/chat/visible-turns.ts";

type Part = NonNullable<Turn["parts"]>[number];

function turn(
  id: number | string,
  role: Turn["role"],
  content: string,
  extra: Partial<Turn> = {},
): Turn {
  return { id, role, content, senderName: null, ...extra };
}

const ask = (id: number, extra: Partial<Turn> = {}) =>
  turn(id, "USER", `부탁 ${id}`, extra);
const answer = (id: number, extra: Partial<Turn> = {}) =>
  turn(id, "ASSISTANT", `답 ${id}`, extra);

/** 글 하나를 담은 조각이다 */
const part = (content: string, extra: Partial<Part> = {}): Part => ({
  pendingId: 1,
  length: content.length,
  sentAt: "2026-12-27T09:20:00Z",
  ...extra,
});

const reply = (messageId: number): Turn["reply"] => ({
  messageId,
  role: "ASSISTANT",
  excerpt: "",
  available: true,
  images: [],
});

const RESULT = `[결과 메시지] ${JSON.stringify({ v: 1, agent: { name: "뉴스" }, lines: [] })}`;

function boxesOf(
  turns: Turn[],
  options: Partial<Parameters<typeof requestBoxes>[0]> = {},
) {
  const { visible } = visibleTurns(turns, {});
  return {
    ids: visible.map((line) => line.turn.id),
    ...requestBoxes({
      visible,
      sending: false,
      gapAfter: new Map(),
      outgoing: false,
      tail: false,
      queued: [],
      ...options,
    }),
  };
}

/** 상자마다 든 메시지 번호다 */
function grouped(...args: Parameters<typeof boxesOf>) {
  const { ids, lines } = boxesOf(...args);
  const groups = new Map<string, Turn["id"][]>();
  lines.forEach(({ box }, index) =>
    groups.set(box, [...(groups.get(box) ?? []), ids[index]]),
  );
  return [...groups.values()];
}

test("내가 보낸 말부터 다음에 내가 보낸 말 전까지의 답과 알림 줄이 상자 하나에 들어간다", () => {
  const { lines } = boxesOf([
    ask(1, { createdAt: "2026-12-27T09:20:00Z" }),
    answer(2),
    turn(3, "SYSTEM", "맡긴 일이 끝났어요"),
    answer(4),
    ask(5),
    answer(6),
  ]);
  assert.deepEqual(lines, [
    { box: "1", start: true, sentAt: "2026-12-27T09:20:00Z", end: false },
    { box: "1", start: false, end: false },
    { box: "1", start: false, end: false },
    { box: "1", start: false, end: true },
    { box: "5", start: true, sentAt: null, end: false },
    { box: "5", start: false, end: true },
  ] satisfies BoxPlace[]);
});

test("서버가 앞 부탁에 딸린 말로 표시한 글은 새 상자를 만들지 않는다", () => {
  const text = "부탁 3";
  const follows: [string, Partial<Turn>][] = [
    ["도는 답에 끼워 넣은 글", { steer: { state: "DELIVERED", child: null } }],
    ["이 상자의 답을 가리킨 답장", { reply: reply(2) }],
    ["지난 질문 카드의 답", { parts: [part(text, { replyMessageId: 2 })] }],
    [
      "판단하는 사이 답이 끝나 넘어온 글",
      { parts: [part(text, { line: "CARRIED_OVER" })] },
    ],
    ["카드 단추가 만든 글", { parts: [part(text, { card: true })] }],
  ];
  for (const [name, extra] of follows)
    assert.deepEqual(
      grouped([ask(1), answer(2), ask(3, extra), answer(4)]),
      [[1, 2, 3, 4]],
      name,
    );
});

test("앞 부탁을 이어 간다는 값이 없거나 다른 상자를 가리키면 새 상자가 된다", () => {
  const text = "부탁 5";
  const both = `${text}\n\n${text}`;
  const opens: [string, Partial<Turn>][] = [
    ["표시가 없는 글", {}],
    ["앞 상자의 답을 가리킨 답장", { reply: reply(2) }],
    ["멈추고 새로 시킨 글", { parts: [part(text, { line: "STOPPED" })] }],
    [
      "카드의 답과 새 부탁을 합쳐 보낸 글",
      {
        content: both,
        parts: [part(text, { replyMessageId: 4 }), part(text)],
      },
    ],
  ];
  for (const [name, extra] of opens)
    assert.deepEqual(
      grouped([ask(1), answer(2), ask(3), answer(4), ask(5, extra), answer(6)]),
      [
        [1, 2],
        [3, 4],
        [5, 6],
      ],
      name,
    );
});

test("예약 작업과 결과 메시지처럼 내가 보내지 않은 답은 자기 상자를 갖는다", () => {
  assert.deepEqual(
    grouped([
      ask(1),
      answer(2),
      turn(3, "SYSTEM", "예약 작업 「아침 브리핑」 을 시작했어요"),
      turn(4, "USER", "아침 브리핑을 해 줘"),
      answer(5, { taskRunId: "run" }),
      turn(6, "SYSTEM", RESULT),
      turn(7, "SYSTEM", "맡긴 일이 끝났어요"),
      answer(8),
    ]),
    [[1, 2], [3, 4, 5], [6], [7, 8]],
  );
  assert.deepEqual(
    grouped([
      ask(1),
      answer(2),
      turn(3, "SYSTEM", RESULT),
      ask(4, { reply: reply(3) }),
      answer(5),
    ]),
    [
      [1, 2],
      [3, 4, 5],
    ],
    "결과에 답장하면 그 상자를 잇는다",
  );
});

test("답을 받는 중에 온 결과는 그 부탁의 상자를 끊지 않고, 답이 저장되면 자기 상자로 나뉜다", () => {
  const result = turn(2, "SYSTEM", RESULT);
  assert.deepEqual(
    grouped([ask(1), result, turn("assistant-1", "ASSISTANT", "답")], {
      sending: true,
    }),
    [[1, 2, "assistant-1"]],
  );
  assert.deepEqual(grouped([ask(1), result, answer(3)]), [[1, 3], [2]]);
});

test("받지 않은 기록의 앞뒤는 서로 다른 상자다", () => {
  assert.deepEqual(
    grouped([ask(1), answer(2), turn(3, "SYSTEM", "알림"), answer(4)], {
      gapAfter: new Map([[1, []]]),
    }),
    [
      [1, 2],
      [3, 4],
    ],
  );
});

test("맨 아래 카드는 마지막 상자에 들어가고, 대기 말풍선은 카드의 답일 때만 그 상자를 잇는다", () => {
  const turns = [ask(1), answer(2)];
  const createdAt = "2026-12-27T09:30:00Z";
  const joined = boxesOf(turns, {
    tail: true,
    queued: [{ createdAt, replyMessageId: 2 }],
  });
  assert.equal(joined.tail?.box, "1");
  assert.equal(joined.tail?.end, false);
  assert.deepEqual(joined.queued, { box: "1", start: false, end: true });

  const opened = boxesOf(turns, { tail: true, queued: [{ createdAt }] });
  assert.equal(opened.tail?.end, true);
  assert.deepEqual(opened.queued, {
    box: "queued",
    start: true,
    sentAt: createdAt,
    end: true,
  });

  const uploading = boxesOf(turns, { tail: true, outgoing: true });
  assert.equal(uploading.outgoing?.start, true);
  assert.equal(uploading.tail?.box, uploading.outgoing?.box);

  const alone = boxesOf([turn(1, "SYSTEM", RESULT)], { tail: true });
  assert.deepEqual(alone.tail, {
    box: "tail",
    start: true,
    sentAt: undefined,
    end: true,
  });
});

test("상자의 시각은 차례가 열린 때가 아니라 보낸 때이고, 오늘이 아니면 날짜를 함께 적는다", () => {
  const { lines } = boxesOf([
    ask(1, { createdAt: "2026-12-27T09:40:00Z", parts: [part("부탁 1")] }),
  ]);
  assert.equal(lines[0].sentAt, "2026-12-27T09:20:00Z");

  const now = new Date("2026-12-27T14:00:00Z");
  assert.equal(formatSentAt("2026-12-27T09:20:00Z", now), "오늘 18:20");
  assert.equal(formatSentAt("2026-12-26T14:59:00Z", now), "12월 26일 23:59");
  assert.equal(formatSentAt("2026-12-26T15:05:00Z", now), "오늘 00:05");
  assert.equal(
    formatSentAt("2025-12-27T09:20:00Z", now),
    "2025년 12월 27일 18:20",
  );
});
