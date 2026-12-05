import assert from "node:assert/strict";
import test from "node:test";
import {
  linkRequests,
  NO_LINKS,
  requestChain,
  requestRoot,
  type LinkTurn,
} from "../../src/lib/request-links.ts";

// 넘기기를 마친 뒤 이어 간 실행을 처음 요청 카드에 묶는 판정이다(docs/features/connectors/chat-service-connection/spec.md 의 DECISION98).

const answer = (id: number, executionId: number, continues?: number): LinkTurn => ({
  id,
  role: "ASSISTANT",
  executionId,
  ...(continues === undefined ? {} : { continuesMessageId: continues }),
});

test("이어 가게 닫은 뒤 처음 보이는 더 큰 실행을 그 요청에 묶는다", () => {
  const before = [answer(1, 10)];
  const closed = linkRequests(NO_LINKS, before, null, [10], new Set());
  assert.deepEqual(closed.waiting, [10]);
  assert.equal(closed.changed, true);

  const running = linkRequests(closed.links, before, 11, [10], new Set());
  assert.equal(running.links.follows.get(11), 10);
  assert.deepEqual(running.waiting, []);
  assert.equal(requestRoot(running.links.follows, 11), 10);
  assert.deepEqual(requestChain(running.links.follows, 10), [10, 11]);
});

test("닫았을 때 이미 보이던 뒤 답은 이어 간 실행으로 보지 않는다", () => {
  // 앞 답(10)의 넘기기를 닫았을 때 그 뒤 답(20)이 이미 있었다.
  const turns = [answer(1, 10), answer(2, 20)];
  const closed = linkRequests(NO_LINKS, turns, null, [10], new Set());
  assert.equal(closed.links.follows.size, 0);
  assert.deepEqual(closed.waiting, [10]);

  const next = linkRequests(
    closed.links,
    [...turns, answer(3, 21)],
    null,
    [10],
    new Set(),
  );
  assert.equal(next.links.follows.get(21), 10);
});

test("기다리는 시간이 지난 요청은 묶지 않고 기다리지도 않는다", () => {
  const closed = linkRequests(NO_LINKS, [answer(1, 10)], null, [10], new Set());
  const late = linkRequests(closed.links, [answer(1, 10)], 11, [10], new Set([10]));
  assert.equal(late.links.follows.size, 0);
  assert.deepEqual(late.waiting, []);
});

test("이어 간 실행이 다시 넘기기를 마치면 그다음 실행도 처음 요청에 묶인다", () => {
  const first = linkRequests(NO_LINKS, [answer(1, 10)], null, [10], new Set());
  const second = linkRequests(first.links, [answer(1, 10)], 11, [10], new Set());
  const reclosed = linkRequests(
    second.links,
    [answer(1, 10), answer(2, 11)],
    null,
    [10, 11],
    new Set(),
  );
  const third = linkRequests(
    reclosed.links,
    [answer(1, 10), answer(2, 11)],
    12,
    [10, 11],
    new Set(),
  );
  assert.equal(requestRoot(third.links.follows, 12), 10);
  assert.deepEqual(requestChain(third.links.follows, 10), [10, 11, 12]);
});

test("서버가 적은 앞 답이 있으면 화면에서 닫지 않았어도 그 답의 요청에 묶는다", () => {
  const turns = [answer(1, 10), answer(2, 11, 1)];
  const linked = linkRequests(NO_LINKS, turns, null, [], new Set());
  assert.equal(linked.links.follows.get(11), 10);
  assert.deepEqual(linked.waiting, []);
});

test("기다리는 사이 사람이 새 질문을 보내면 그 답은 처음 요청에 묶지 않고, 이어 가는 글 뒤의 답은 묶는다", () => {
  const closed = linkRequests(NO_LINKS, [answer(1, 10)], null, [10], new Set());
  const asked = linkRequests(
    closed.links,
    [answer(1, 10), { id: 2, role: "USER", content: "내일 날씨 알려 줘" }],
    11,
    [10],
    new Set(),
  );
  assert.equal(asked.links.follows.size, 0);
  // 새 요청이 왔으니 처음 요청 카드는 기다리지 않고 접는다.
  assert.deepEqual(asked.waiting, []);

  const continued = linkRequests(
    closed.links,
    [
      answer(1, 10),
      {
        id: 2,
        role: "USER",
        content: "[네이버 쇼핑] 로그인했어요. 이어서 해 주세요. 다른 일은 그대로 두세요.",
      },
    ],
    11,
    [10],
    new Set(),
  );
  assert.equal(continued.links.follows.get(11), 10);
});

test("닫기 전에 이미 있던 뒤 질문은 새 요청으로 보지 않는다", () => {
  // 앞 답(10) 뒤에 다른 질문과 답(20)이 이미 있을 때 앞 답의 넘기기를 닫았다.
  const turns: LinkTurn[] = [
    answer(1, 10),
    { id: 2, role: "USER", content: "다른 질문" },
    answer(3, 20),
  ];
  const closed = linkRequests(NO_LINKS, turns, null, [10], new Set());
  const next = linkRequests(
    closed.links,
    [
      ...turns,
      { id: 4, role: "USER", content: "[쇼핑] 다 했어요. 다른 일은 그대로 두세요." },
    ],
    21,
    [10],
    new Set(),
  );
  assert.equal(next.links.follows.get(21), 10);
});

test("연결이 돌아도 처음 요청 판정은 멈춘다", () => {
  const loop = new Map([
    [1, 2],
    [2, 1],
  ]);
  assert.equal(typeof requestRoot(loop, 1), "number");
});
