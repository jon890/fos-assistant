import assert from "node:assert/strict";
import test from "node:test";
import type { Turn } from "../../src/components/chat/message-types.ts";
import type {
  PendingJudgment,
  PendingMessage,
} from "../../src/lib/pending-messages.ts";
import type { MessagePage, PageCursor } from "../../src/lib/message-pages.ts";
import {
  adoptQueued,
  applyConfirm,
  cancellable,
  findRowAcrossPages,
  partLineText,
  queuedLine,
  withLiveState,
  lastSavedId,
  learn,
  missingFrom,
  readMarkerTarget,
  rowPendingIds,
  sentBubbles,
  visibleQueued,
  type QueuedItem,
  isCardOnly,
} from "../../src/components/chat/queued-bubbles.ts";

function turn(
  id: Turn["id"],
  role: Turn["role"],
  extra: Partial<Turn> = {},
): Turn {
  return { id, role, content: `${role}-${id}`, senderName: null, ...extra };
}

test("카드 단추가 만든 조각만 있는 행은 그리지 않고, 사람이 쓴 조각이 섞인 행은 남긴다", () => {
  const part = (length: number, card?: boolean) => ({
    pendingId: 0,
    length,
    sentAt: "2026-12-03T01:00:00Z",
    ...(card ? { card } : {}),
  });
  const row = turn(1, "USER", { content: "로그인", parts: [part(3, true)] });
  assert.equal(isCardOnly(row), true);
  const mixed = turn(2, "USER", {
    content: "창가로\n\n2명",
    parts: [part(3, true), part(2)],
  });
  assert.equal(isCardOnly(mixed), false);
  assert.deepEqual(
    sentBubbles(mixed).map((bubble) => Boolean(bubble.card)),
    [true, false],
  );
  assert.equal(isCardOnly(turn(3, "USER")), false);
});

function pendingMessage(id: number, text = `글${id}`): PendingMessage {
  return { id, text, createdAt: `2026-12-03T00:00:0${id % 10}Z` };
}

function queued(id: number, read = false): QueuedItem {
  return { id, text: `글${id}`, createdAt: "", read };
}

/** 대기 글 둘로 만든 사용자 행이다 */
function splitRow(id: number, pendingIds: [number, number]): Turn {
  return turn(id, "USER", {
    content: "창가로\n\n2명",
    parts: [
      { pendingId: pendingIds[0], length: 3, sentAt: "2026-12-03T01:00:00Z" },
      { pendingId: pendingIds[1], length: 2, sentAt: "2026-12-03T01:00:05Z" },
    ],
  });
}

test("행을 경계대로 나눠 말풍선마다 보낸 시각을 둔다", () => {
  assert.deepEqual(sentBubbles(splitRow(10, [1, 2])), [
    { text: "창가로", sentAt: "2026-12-03T01:00:00Z", pendingId: 1 },
    { text: "2명", sentAt: "2026-12-03T01:00:05Z", pendingId: 2 },
  ]);
});

test("글 안의 빈 줄과 UTF-16 두 단위 글자도 길이대로 자른다", () => {
  const first = "첫 줄\n\n둘째 줄 😀";
  const row = turn(1, "USER", {
    content: `${first}\n\n끝`,
    parts: [
      { pendingId: 1, length: first.length, sentAt: "a" },
      { pendingId: 2, length: 1, sentAt: "b" },
    ],
  });
  assert.deepEqual(
    sentBubbles(row).map((bubble) => bubble.text),
    [first, "끝"],
  );
});

test("경계가 없거나 본문과 맞지 않으면 말풍선 하나로 행의 시각을 보인다", () => {
  const plain = turn(1, "USER", { content: "질문", createdAt: "t" });
  assert.deepEqual(sentBubbles(plain), [{ text: "질문", sentAt: "t" }]);
  const broken = splitRow(2, [1, 2]);
  broken.parts![1] = { ...broken.parts![1], length: 5 };
  assert.equal(sentBubbles(broken).length, 1);
  const noSeparator = turn(3, "USER", {
    content: "창가로XX2명",
    parts: splitRow(3, [1, 2]).parts,
  });
  assert.equal(sentBubbles(noSeparator).length, 1);
});

test("대기 글은 번호 순서로 알게 되고, 끼우는 중인 글도 말풍선이 되며 이미 steer 말풍선인 글은 되지 않는다", () => {
  const items = learn(
    [queued(2)],
    [
      pendingMessage(3),
      pendingMessage(1),
      { ...pendingMessage(4), steering: true },
      { ...pendingMessage(5), messageId: 40 },
      null,
      pendingMessage(2),
    ],
  );
  assert.deepEqual(
    items.map((item) => item.id),
    [1, 2, 3, 4],
  );
  assert.equal(items.at(-1)?.steering, true);
});

test("판단 상태마다 말풍선 아래 한 줄이 다르고, 판단하지 않은 글은 한 줄이 없다(mid-turn-message 설계 「대기 글의 판단 상태」)", () => {
  const line = (judgment: PendingJudgment | null, held = false) =>
    queuedLine({ judgment }, held);
  assert.equal(line(null), null);
  assert.equal(line("JUDGING"), "CHECKING");
  assert.equal(queuedLine({ steering: true }, false), "CHECKING");
  assert.equal(line("LATER"), "LATER");
  assert.equal(line("CARRY"), "CARRY");
  assert.equal(line("STOPPING"), "STOPPED");
  assert.equal(line("STOPPING_THEN_SEND"), "STOPPED");
  assert.equal(line("SEND_FIRST"), "STOPPED");
  // 멈춘 줄의 「답이 끝나면 할게요」 는 넣을 답이 없어 보통 글처럼 「멈춰 뒀어요」 쪽으로 간다.
  assert.equal(line("LATER", true), null);
});

test("판단 중, 넣는 중, 멈추는 중인 글은 보내기를 취소하지 못하고 나머지는 취소한다", () => {
  assert.equal(cancellable({ judgment: "JUDGING" }), false);
  assert.equal(cancellable({ steering: true }), false);
  assert.equal(cancellable({ judgment: "STOPPING" }), false);
  assert.equal(cancellable({ judgment: "STOPPING_THEN_SEND" }), false);
  assert.equal(cancellable({}), true);
  assert.equal(cancellable({ judgment: "LATER" }), true);
  assert.equal(cancellable({ judgment: "CARRY" }), true);
  assert.equal(cancellable({ judgment: "SEND_FIRST" }), true);
});

test("판단 상태는 지금 대기 줄의 값으로 바뀌고, 줄에서 빠진 글은 마지막으로 본 상태를 지킨다", () => {
  const known = learn(
    [],
    [
      { ...pendingMessage(1), judgment: "JUDGING" },
      { ...pendingMessage(2), judgment: "JUDGING" },
    ],
  );
  const next = withLiveState(known, {
    held: false,
    items: [{ ...pendingMessage(1), judgment: "LATER" }],
  });
  assert.equal(next[0].judgment, "LATER");
  assert.equal(next[1].judgment, "JUDGING");
  const steering = withLiveState(next, {
    held: false,
    items: [{ ...pendingMessage(1), steering: true }],
  });
  assert.equal(steering[0].judgment, undefined);
  assert.equal(steering[0].steering, true);
});

test("판단을 거쳐 온 질문 조각은 말풍선 아래에 한 줄을 갖고, 모르는 값은 그리지 않는다", () => {
  const row = turn(9, "USER", {
    content: "창가로\n\n그만하고 대신 노트북",
    parts: [
      { pendingId: 1, length: 3, sentAt: "a", line: "CARRIED_OVER" },
      { pendingId: 2, length: 11, sentAt: "b", line: "STOPPED" },
    ],
  });
  const bubbles = sentBubbles(row);
  assert.deepEqual(
    bubbles.map((bubble) => partLineText(bubble.line)),
    ["답이 끝나서 이어서 할게요", "멈췄어요"],
  );
  assert.equal(partLineText("WHATEVER"), null);
  assert.equal(partLineText(undefined), null);
});

test("저장 응답의 줄이 이미 비어도 방금 더한 글로 대기 말풍선이 생긴다", () => {
  // 서버가 응답을 만들기 전에 다음 차례를 열어 그 글을 이미 가져갔다.
  const response = { items: [] as PendingMessage[], added: pendingMessage(7) };
  const items = learn([], [...response.items, response.added]);
  assert.deepEqual(
    items.map((item) => item.id),
    [7],
  );
});

test("행에 나타난 대기 글은 대기 말풍선에서 빠져 같은 글이 두 번 보이지 않는다", () => {
  const rowIds = rowPendingIds([turn(1, "ASSISTANT"), splitRow(10, [1, 2])]);
  assert.deepEqual(
    visibleQueued([queued(1), queued(2), queued(3)], rowIds).map(
      (item) => item.id,
    ),
    [3],
  );
});

test("대기 줄 다시 읽기가 user 사건보다 먼저 와도 말풍선을 지우지 않고 확인 읽기로 넘긴다", () => {
  const items = [queued(1), queued(2), queued(3, true)];
  // 다음 차례가 1, 2 를 가져가 대기 줄은 비었지만 user 사건은 아직 미뤄져 행이 화면에 없다.
  const missing = missingFrom(items, new Set(), new Set());
  assert.deepEqual(missing, [1, 2]);
  assert.deepEqual(
    visibleQueued(items, new Set()).map((item) => item.id),
    [1, 2, 3],
  );
  assert.deepEqual(missingFrom(items, new Set([1]), new Set([2])), []);
});

function pages(
  list: MessagePage<Turn>[],
  seen: PageCursor[],
): (cursor: PageCursor) => Promise<MessagePage<Turn> | null> {
  return async (cursor) => {
    seen.push(cursor);
    return list.shift() ?? null;
  };
}

test("확인 읽기는 마지막 저장 줄 뒤를 읽고 둘째 페이지의 행도 찾는다", async () => {
  const seen: PageCursor[] = [];
  const first = Array.from({ length: 30 }, (_, index) =>
    turn(101 + index, index % 2 === 0 ? "USER" : "ASSISTANT"),
  );
  const row = splitRow(140, [8, 9]);
  const found = await findRowAcrossPages(
    pages(
      [
        { messages: first, hasOlder: true, hasNewer: true },
        { messages: [row], hasOlder: true, hasNewer: false },
      ],
      seen,
    ),
    100,
    9,
  );
  assert.equal(found, row);
  assert.deepEqual(seen, [{ after: 100 }, { after: 130 }]);
});

test("마지막 페이지까지 행이 없으면 다른 창에서 취소된 것이고, 읽지 못하면 모른다", async () => {
  const seen: PageCursor[] = [];
  const gone = await findRowAcrossPages(
    pages(
      [{ messages: [turn(101, "ASSISTANT")], hasOlder: true, hasNewer: false }],
      seen,
    ),
    100,
    9,
  );
  assert.equal(gone, null);
  assert.equal(await findRowAcrossPages(pages([], []), 100, 9), undefined);
});

test("화면에 저장 줄이 없으면 최근 페이지를 읽는다", async () => {
  const seen: PageCursor[] = [];
  const row = splitRow(5, [1, 2]);
  const found = await findRowAcrossPages(
    pages([{ messages: [row], hasOlder: false, hasNewer: false }], seen),
    lastSavedId([turn("pending-1", "USER")]),
    2,
  );
  assert.equal(found, row);
  assert.deepEqual(seen, [null]);
});

test("다시 붙어 보는 중으로 넘어가면 확인 읽기가 그 행 하나만 번호 자리에 넣는다", () => {
  const turns = [turn(1, "USER"), turn(2, "ASSISTANT"), turn(20, "SYSTEM")];
  const row = splitRow(10, [7, 8]);
  const result = applyConfirm(turns, [queued(7), queued(8)], 7, row);
  assert.deepEqual(
    result.turns.map((line) => line.id),
    [1, 2, 10, 20],
  );
  // 행이 들어가면 대기 말풍선은 행 말풍선으로 바뀐다.
  assert.deepEqual(
    visibleQueued(result.items, rowPendingIds(result.turns)),
    [],
  );
  assert.equal(applyConfirm(result.turns, [], 8, row).turns, result.turns);
});

test("답이 흐르는 중이면 확인 읽기가 줄을 바꾸지 않고 말풍선을 읽음으로 표시한다", () => {
  // 앞 차례의 임시 질문과 흐르는 답이다. 페이지를 합치면 흐르는 답을 버리거나 저장된 같은 질문과 답이 두 번 보인다.
  const turns = [
    turn(1, "USER"),
    turn("pending-1", "USER"),
    turn("assistant-1", "ASSISTANT", { content: "흐르는 답" }),
  ];
  const result = applyConfirm(turns, [queued(7)], 7, splitRow(10, [7, 8]));
  assert.equal(result.turns, turns);
  assert.deepEqual(result.items, [queued(7, true)]);
});

test("취소하는 사이 비서가 읽었으면 말풍선이 남고, 다른 창에서 취소됐으면 사라진다", () => {
  const items = [queued(7), queued(8)];
  const read = applyConfirm([turn(1, "USER")], items, 7, splitRow(10, [7, 9]));
  assert.deepEqual(
    read.turns.map((line) => line.id),
    [1, 10],
  );
  const gone = applyConfirm([turn(1, "USER")], items, 7, null);
  assert.deepEqual(
    gone.items.map((item) => item.id),
    [8],
  );
});

test("바쁨으로 대기에 넘어간 보통 보내기는 띄운 말풍선과 기다림 줄만 뺀다", () => {
  const turns = [
    turn(1, "USER"),
    turn("pending-1", "USER"),
    turn("assistant-1", "ASSISTANT"),
  ];
  assert.deepEqual(
    adoptQueued(turns, ["pending-1", "assistant-1"]).map((line) => line.id),
    [1],
  );
});

test("읽음은 읽은 내 말 가운데 가장 최근 행에만 붙고 steer 말풍선은 뺀다", () => {
  const steer = turn(5, "USER", {
    steer: { state: "DELIVERED", child: null },
  });
  const turns = [turn(1, "USER"), turn(2, "ASSISTANT"), turn(3, "USER"), steer];
  assert.deepEqual(
    readMarkerTarget(turns, [queued(9)], {
      tempStarted: false,
    }),
    { kind: "turn", id: 3 },
  );
});

test("확인 읽기로 읽음 표시한 대기 말풍선이 있으면 그 가운데 마지막에 읽음을 붙인다", () => {
  assert.deepEqual(
    readMarkerTarget([turn(1, "USER")], [queued(7, true), queued(8, true)], {
      tempStarted: true,
    }),
    { kind: "queued", id: 8 },
  );
});

test("보통 보내기의 띄운 말풍선은 차례가 열린 뒤에만 읽음이 된다", () => {
  const turns = [turn(1, "USER"), turn("pending-1", "USER")];
  assert.deepEqual(readMarkerTarget(turns, [], { tempStarted: false }), {
    kind: "turn",
    id: 1,
  });
  assert.deepEqual(readMarkerTarget(turns, [], { tempStarted: true }), {
    kind: "turn",
    id: "pending-1",
  });
});

test("사용자 행이 없으면 읽음을 붙이지 않는다", () => {
  assert.equal(
    readMarkerTarget([turn(1, "SYSTEM")], [], { tempStarted: true }),
    null,
  );
});

test("취소 응답보다 user 사건이 먼저 와 행이 이미 화면에 있으면 확인 읽기 없이 읽은 것으로 본다", async () => {
  // `after` 커서는 그 번호를 빼고 읽어, 화면의 마지막 저장 줄이 그 행이면 기록에서 찾지 못한다.
  // 그래서 확인 읽기(`useQueuedConfirm.confirm`)는 먼저 화면의 행 경계를 보고 "읽음" 으로 끝낸다.
  const turns = [turn(1, "USER"), splitRow(10, [7, 8])];
  assert.equal(rowPendingIds(turns).has(7), true);
  const afterRow = await findRowAcrossPages(
    pages([{ messages: [], hasOlder: true, hasNewer: false }], []),
    lastSavedId(turns),
    7,
  );
  assert.equal(afterRow, null);
});

test("읽음 자리는 그리지 않는 카드 이어 가기 글을 건너뛰고 앞의 내 말풍선을 고른다", () => {
  const card: Turn = {
    ...turn(2, "USER"),
    content: "마쳤어요",
    parts: [{ pendingId: 1, length: 4, sentAt: "", card: true }],
  };
  assert.deepEqual(
    readMarkerTarget([turn(1, "USER"), card], [], { tempStarted: true }),
    { kind: "turn", id: 1 },
  );
});
