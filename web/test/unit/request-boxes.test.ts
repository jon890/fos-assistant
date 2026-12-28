import assert from "node:assert/strict";
import test from "node:test";
import { formatSentAt } from "../../packages/shared/src/lib/format.ts";
import type { Turn } from "../../src/components/chat/message-types.ts";
import {
  requestBoxes,
  type BoxPlace,
} from "../../src/components/chat/request-boxes.ts";
import { sentBubbles } from "../../src/lib/sent-bubbles.ts";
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

test("질문 카드의 답은 그 카드가 지금 상자에 있을 때만 앞 상자를 잇고, 번호가 없으면 새 상자다", () => {
  const text = "우유: 서울우유";
  const cardAnswer = (id: number): Partial<Turn> => ({
    content: text,
    parts: [part(text, { askMessageId: id })],
  });
  assert.deepEqual(
    grouped([ask(1), answer(2), ask(3, cardAnswer(2))]),
    [[1, 2, 3]],
    "카드의 답이 앞 상자를 잇는다",
  );
  assert.deepEqual(
    grouped([
      ask(1),
      answer(2),
      ask(3, { content: text, parts: [part(text)] }),
    ]),
    [[1, 2], [3]],
    "번호가 없으면 새 상자다",
  );
  assert.deepEqual(
    grouped([ask(1), answer(2), ask(3), answer(4), ask(5, cardAnswer(2))]),
    [[1, 2], [3, 4], [5]],
    "사이에 다른 부탁이 있으면 새 상자다",
  );
});

test("합쳐 보낸 글은 답장과 같이 모든 글이 지금 상자를 이을 때만 잇는다", () => {
  const milk = "우유: 서울우유";
  const bread = "빵: 식빵";
  const both = `${milk}\n\n${bread}`;
  assert.deepEqual(
    grouped([
      ask(1),
      answer(2),
      answer(4),
      ask(5, {
        content: both,
        parts: [
          part(milk, { askMessageId: 2 }),
          part(bread, { askMessageId: 4 }),
        ],
      }),
    ]),
    [[1, 2, 4, 5]],
    "모든 카드가 이 상자면 잇는다",
  );
  const mixed = `${milk}\n\n새 부탁`;
  assert.deepEqual(
    grouped([
      ask(1),
      answer(2),
      ask(3, {
        content: mixed,
        parts: [part(milk, { askMessageId: 2 }), part("새 부탁")],
      }),
    ]),
    [[1, 2], [3]],
    "카드의 답이 아닌 글이 섞이면 새 상자다",
  );
  const earlier = `${milk}\n\n${milk}`;
  assert.deepEqual(
    grouped([
      ask(1),
      answer(2),
      ask(3),
      answer(4),
      ask(5, {
        content: earlier,
        parts: [
          part(milk, { askMessageId: 2 }),
          part(milk, { askMessageId: 2 }),
        ],
      }),
    ]),
    [[1, 2], [3, 4], [5]],
    "가리킨 카드가 모두 앞 상자면 새 상자다",
  );
});

test("두 부탁의 카드에 답한 묶음은 대기 중에도 저장된 뒤에도 같은 새 상자다", () => {
  const milk = "우유: 서울우유";
  const bread = "빵: 식빵";
  const both = `${milk}\n\n${bread}`;
  const parts = [
    part(milk, { askMessageId: 2 }),
    part(bread, { askMessageId: 4 }),
  ];
  const earlier = [ask(1), answer(2), ask(3), answer(4)];
  const createdAt = "2026-12-27T09:30:00Z";
  const waiting = boxesOf(earlier, {
    sending: true,
    queued: [
      { createdAt, text: milk, replyMessageId: 2 },
      { createdAt, text: bread, replyMessageId: 4 },
    ],
  });
  assert.equal(
    waiting.queued?.start,
    true,
    "하나만 마지막 상자를 가리키면 새 상자",
  );
  assert.notEqual(waiting.queued?.box, "3");
  assert.deepEqual(
    grouped([...earlier, ask(5, { content: both, parts })]),
    [[1, 2], [3, 4], [5]],
    "저장된 뒤도 그 새 상자다",
  );
  assert.deepEqual(
    grouped(
      [...earlier, turn("pending-1", "USER", both, { content: both, parts })],
      { sending: true },
    ),
    [[1, 2], [3, 4], ["pending-1"]],
    "저장 전 말풍선도 그 새 상자다",
  );
});

test("카드 하나에만 답한 대기 말풍선은 저장되기 전부터 그 상자에 붙는다", () => {
  const text = "우유: 서울우유";
  const createdAt = "2026-12-27T09:30:00Z";
  const waiting = boxesOf([ask(1), answer(2)], {
    sending: true,
    queued: [{ createdAt, text, replyMessageId: 2 }],
  });
  assert.equal(waiting.queued?.box, "1");
  assert.equal(waiting.queued?.start, false);
  assert.deepEqual(
    grouped([
      ask(1),
      answer(2),
      ask(3, { content: text, parts: [part(text, { askMessageId: 2 })] }),
    ]),
    [[1, 2, 3]],
    "저장된 뒤도 같은 상자다",
  );
});

test("글 조각의 경계가 본문과 맞지 않으면 카드 번호로 상자를 잇지 않는다", () => {
  const text = "abcde";
  const matched = ask(3, {
    content: text,
    parts: [part(text, { askMessageId: 2 })],
  });
  assert.equal(sentBubbles(matched)[0]?.askMessageId, 2);
  const broken = ask(3, {
    content: text,
    parts: [
      {
        pendingId: 1,
        length: 4,
        sentAt: "2026-12-27T09:20:00Z",
        askMessageId: 2,
      },
    ],
  });
  assert.equal(sentBubbles(broken).length, 1);
  assert.equal(sentBubbles(broken)[0]?.askMessageId, undefined);
  assert.deepEqual(grouped([ask(1), answer(2), broken]), [[1, 2], [3]]);
});

test("카드의 답을 보내는 중의 말풍선과 저장된 뒤의 상자가 같다", () => {
  const text = "우유: 서울우유";
  const marked = {
    content: text,
    parts: [part(text, { askMessageId: 2 })],
  };
  assert.deepEqual(
    grouped([ask(1), answer(2), turn("pending-1", "USER", text, marked)], {
      sending: true,
    }),
    [[1, 2, "pending-1"]],
    "아직 저장되지 않은 말풍선",
  );
  assert.deepEqual(
    grouped([ask(1), answer(2), ask(3, marked)]),
    [[1, 2, 3]],
    "저장된 뒤",
  );
  const createdAt = "2026-12-27T09:30:00Z";
  const waiting = boxesOf([ask(1), answer(2)], {
    sending: true,
    tail: true,
    queued: [{ createdAt, text, replyMessageId: 2 }],
  });
  assert.equal(waiting.queued?.box, "1", "대기 말풍선도 그 카드의 상자다");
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
    queued: [{ createdAt, text: "대기 글", replyMessageId: 2 }],
  });
  assert.equal(joined.tail?.box, "1");
  assert.equal(joined.tail?.end, false);
  assert.deepEqual(joined.queued, { box: "1", start: false, end: true });

  const opened = boxesOf(turns, {
    tail: true,
    queued: [{ createdAt, text: "대기 글" }],
  });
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

/*
 * 글의 종류와 때를 곱한 표다. 앞 상자는 1과 2, 지금 상자는 11부터다. 값은 그 줄이 지금 상자를 잇는지다. 그때 올 수 없는 줄은 null 이다.
 * 답이 도는 동안에는 끼워 넣은 글과 결과만 줄로 오고, 나머지 글은 대기 말풍선이었다가 답이 끝난 뒤 저장된다.
 */
const KINDS = {
  "새 글": () => ask(21),
  "끼워 넣은 글": () => ask(21, { steer: { state: "DELIVERED", child: null } }),
  "카드 단추가 만든 글": () =>
    ask(21, { parts: [part("부탁 21", { card: true })] }),
  "이 상자에 한 답장": () => ask(21, { reply: reply(13) }),
  "앞 상자에 한 답장": () => ask(21, { reply: reply(2) }),
  "예약 작업": () => turn(21, "SYSTEM", "예약 작업 「뉴스」 을 시작했어요"),
  "결과 메시지": () => turn(21, "SYSTEM", RESULT),
};
const START = turn(11, "SYSTEM", "예약 작업 「브리핑」 을 시작했어요");
const EARLIER = [ask(1), answer(2)];
const RUN = { taskRunId: "run" };
const SAVED_TIMES: Record<string, { now: Turn[]; joins: boolean[] }> = {
  "내 부탁의 답이 끝난 뒤": {
    now: [ask(12), answer(13)],
    joins: [false, true, true, true, false, false, false],
  },
  "예약 답이 끝난 뒤": {
    now: [START, ask(12), answer(13, RUN)],
    joins: [false, true, true, true, false, false, false],
  },
  "결과 메시지 뒤": {
    now: [turn(13, "SYSTEM", RESULT)],
    joins: [false, false, false, true, false, false, false],
  },
};

test("보낸 글의 종류와 때마다 지금 상자를 잇는지가 표와 같다", () => {
  for (const [time, { now, joins }] of Object.entries(SAVED_TIMES))
    Object.entries(KINDS).forEach(([kind, line], index) => {
      const { ids, lines } = boxesOf([...EARLIER, ...now, line()]);
      const own = lines[ids.indexOf(13)].box;
      // 끼워 넣은 글은 그 차례의 답 옆에 놓이므로 번호로 찾는다
      assert.equal(
        lines[ids.indexOf(21)].box === own,
        joins[index],
        `${time}: ${kind}`,
      );
    });
});

test("답이 도는 동안 온 줄은 도는 답과 한 상자에 있고, 저장된 뒤에도 끼워 넣은 글과 답은 그 상자에 남는다", () => {
  const result = KINDS["결과 메시지"]();
  const steer = (id: Turn["id"]) => ({ ...KINDS["끼워 넣은 글"](), id });
  const live = turn("assistant-1", "ASSISTANT", "답");
  const openers: Record<string, { head: Turn[]; extra?: Partial<Turn> }> = {
    "내 부탁": { head: [ask(12)] },
    "예약 작업": { head: [START, ask(12)], extra: RUN },
    "맡긴 일의 결과로 연 차례": {
      head: [ask(12), answer(13), turn(14, "SYSTEM", "맡긴 일이 끝났어요")],
    },
    "이어 간 답": {
      head: [ask(12), answer(13)],
      extra: { continuesMessageId: 13 },
    },
  };
  for (const [name, { head, extra }] of Object.entries(openers)) {
    const ids = head.map(({ id }) => id);
    for (const middle of [
      [],
      [result],
      [steer("steer-22")],
      [result, steer("steer-22")],
    ])
      assert.deepEqual(
        grouped([...EARLIER, ...head, ...middle, live], { sending: true }),
        [
          [1, 2],
          [...ids, ...middle.map(({ id }) => id), live.id],
        ],
        `${name}, 도는 중: ${middle.map(({ id }) => id).join(",")}`,
      );
    // 첫 글이 오기 전이라 흐르는 답 줄이 없다. 기다림 줄과 로그인 카드가 이 상자에 있다
    const waiting = boxesOf([...EARLIER, ...head, result], {
      sending: true,
      tail: true,
    });
    assert.equal(waiting.tail?.box, String(ids[0]), `${name}, 첫 글이 오기 전`);
    assert.deepEqual(
      grouped([...EARLIER, ...head, result, steer(22), answer(23, extra)]),
      [[1, 2], [...ids, 22, 23], [21]],
      `${name}, 저장된 뒤`,
    );
  }
});

test("답이 도는 중 보낸 글은 이 상자에 한 답장일 때만 상자를 잇고, 예약 작업 바로 뒤에 띄운 내 글은 지시로 보지 않는다", () => {
  const createdAt = "2026-12-27T09:30:00Z";
  for (const head of [
    [ask(12), answer(13)],
    [START, ask(12), answer(13, RUN)],
  ])
    for (const [replyMessageId, joins] of [
      [undefined, false],
      [13, true],
      [2, false],
    ] as const) {
      const { queued, tail } = boxesOf([...EARLIER, ...head], {
        sending: true,
        tail: true,
        queued: [{ createdAt, text: "대기 글", replyMessageId }],
      });
      assert.equal(queued?.box === tail?.box, joins, String(replyMessageId));
    }
  assert.deepEqual(grouped([START, turn("pending-1", "USER", "내 글")]), [
    [11],
    ["pending-1"],
  ]);
});
