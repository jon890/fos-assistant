import assert from "node:assert/strict";
import test from "node:test";
import {
  linkRequests,
  NO_LINKS,
  requestChain,
  requestRoot,
  type LinkTurn,
  type ResumeEvent,
} from "../../src/lib/request-links.ts";

// 넘기기를 마친 뒤 이어 간 실행을 처음 요청 카드에 묶는 판정이다(docs/features/connectors/chat-service-connection/spec.md 의 DECISION98).

const answer = (
  id: number,
  executionId: number,
  continues?: number,
): LinkTurn => ({
  id,
  role: "ASSISTANT",
  executionId,
  ...(continues === undefined ? {} : { continuesMessageId: continues }),
});
const closed = (key: string, origin: number): ResumeEvent => ({ key, origin });
const NONE = new Set<string>();

test("닫은 넘기기 뒤 처음 보이는 더 큰 실행을 그 넘기기를 띄운 요청에 묶는다", () => {
  const turns = [answer(1, 10)];
  const resumes = [closed("a", 10)];
  const clicked = linkRequests(NO_LINKS, turns, null, resumes, NONE);
  assert.deepEqual(clicked.waiting, resumes);
  assert.equal(clicked.changed, true);

  const running = linkRequests(clicked.links, turns, 11, resumes, NONE);
  assert.equal(running.links.follows.get(11), 10);
  assert.deepEqual(running.waiting, []);
  assert.equal(requestRoot(running.links.follows, 11), 10);
  assert.deepEqual(requestChain(running.links.follows, 10), [10, 11]);
});

test("닫기 응답보다 이어 간 실행이 먼저 보여도, 닫기 전에 남긴 기록이라 묶인다", () => {
  // 단추를 누른 때 기록을 남겨 기준 번호가 10 으로 잡힌 뒤, 응답 전에 11 이 돈다.
  const resumes = [closed("a", 10)];
  const clicked = linkRequests(NO_LINKS, [answer(1, 10)], null, resumes, NONE);
  const early = linkRequests(clicked.links, [answer(1, 10)], 11, resumes, NONE);
  assert.equal(early.links.follows.get(11), 10);
});

test("같은 실행이 띄운 넘기기를 차례로 닫으면 닫을 때마다 이어 간 실행을 처음 요청에 묶는다", () => {
  const first = [closed("a", 10)];
  const one = linkRequests(NO_LINKS, [answer(1, 10)], null, first, NONE);
  const two = linkRequests(one.links, [answer(1, 10)], 11, first, NONE);
  const both = [closed("a", 10), closed("b", 10)];
  const turns = [answer(1, 10), answer(2, 11)];
  const again = linkRequests(two.links, turns, null, both, NONE);
  assert.deepEqual(again.waiting, [closed("b", 10)]);
  const three = linkRequests(again.links, turns, 12, both, NONE);
  assert.equal(three.links.follows.get(12), 10);
  assert.deepEqual(requestChain(three.links.follows, 10), [10, 11, 12]);
});

test("닫았을 때 이미 보이던 뒤 답은 이어 간 실행으로 보지 않는다", () => {
  const turns = [answer(1, 10), answer(2, 20)];
  const resumes = [closed("a", 10)];
  const clicked = linkRequests(NO_LINKS, turns, null, resumes, NONE);
  assert.equal(clicked.links.follows.size, 0);
  const next = linkRequests(
    clicked.links,
    [...turns, answer(3, 21)],
    null,
    resumes,
    NONE,
  );
  assert.equal(next.links.follows.get(21), 10);
});

test("기다리는 시간이 지난 넘기기는 묶지 않고 기다리지도 않는다", () => {
  const resumes = [closed("a", 10)];
  const clicked = linkRequests(NO_LINKS, [answer(1, 10)], null, resumes, NONE);
  const late = linkRequests(
    clicked.links,
    [answer(1, 10)],
    11,
    resumes,
    new Set(["a"]),
  );
  assert.equal(late.links.follows.size, 0);
  assert.deepEqual(late.waiting, []);
});

test("이어 간 실행이 다시 넘기기를 마치면 그다음 실행도 처음 요청에 묶인다", () => {
  const first = [closed("a", 10)];
  const one = linkRequests(NO_LINKS, [answer(1, 10)], null, first, NONE);
  const two = linkRequests(one.links, [answer(1, 10)], 11, first, NONE);
  const chained = [closed("a", 10), closed("b", 11)];
  const turns = [answer(1, 10), answer(2, 11)];
  const again = linkRequests(two.links, turns, null, chained, NONE);
  const three = linkRequests(again.links, turns, 12, chained, NONE);
  assert.equal(requestRoot(three.links.follows, 12), 10);
  assert.deepEqual(requestChain(three.links.follows, 10), [10, 11, 12]);
});

test("서버가 적은 앞 답이 있으면 화면에서 닫지 않았어도 그 답의 요청에 묶는다", () => {
  const turns = [answer(1, 10), answer(2, 11, 1)];
  const linked = linkRequests(NO_LINKS, turns, null, [], NONE);
  assert.equal(linked.links.follows.get(11), 10);
  assert.deepEqual(linked.waiting, []);
});

test("서버가 적은 앞 답으로 먼저 보인 이어 간 실행도 그 넘기기의 기다림을 끝낸다", () => {
  // 실시간 연결이 끊긴 사이에 서버가 이어 가면, 저장한 답에서 앞 답의 번호와 함께 처음 본다.
  const resumes = [closed("a", 10), closed("b", 10)];
  const clicked = linkRequests(NO_LINKS, [answer(1, 10)], null, resumes, NONE);
  const turns = [answer(1, 10), answer(2, 11, 1)];
  const seen = linkRequests(clicked.links, turns, null, resumes, NONE);
  assert.equal(seen.links.follows.get(11), 10);
  // 실행 하나는 넘기기 하나만 끝낸다.
  assert.deepEqual(seen.waiting, [closed("b", 10)]);
  const again = linkRequests(
    seen.links,
    [...turns, answer(3, 12, 1)],
    null,
    resumes,
    NONE,
  );
  assert.deepEqual(again.waiting, []);
});

test("기다리는 사이 사람이 새 질문을 보내면 그 답은 묶지 않고 기다림을 끝내며, 이어 가는 글 뒤의 답은 묶는다", () => {
  const resumes = [closed("a", 10)];
  const clicked = linkRequests(NO_LINKS, [answer(1, 10)], null, resumes, NONE);
  const asked = linkRequests(
    clicked.links,
    [answer(1, 10), { id: 2, role: "USER", content: "내일 날씨 알려 줘" }],
    11,
    resumes,
    NONE,
  );
  assert.equal(asked.links.follows.size, 0);
  assert.deepEqual(asked.waiting, []);

  const continued = linkRequests(
    clicked.links,
    [
      answer(1, 10),
      {
        id: 2,
        role: "USER",
        content:
          "[네이버 쇼핑] 로그인했어요. 이어서 해 주세요. 다른 일은 그대로 두세요.",
      },
    ],
    11,
    resumes,
    NONE,
  );
  assert.equal(continued.links.follows.get(11), 10);
});

test("닫기 전에 이미 있던 뒤 질문은 새 요청으로 보지 않는다", () => {
  const turns: LinkTurn[] = [
    answer(1, 10),
    { id: 2, role: "USER", content: "다른 질문" },
    answer(3, 20),
  ];
  const resumes = [closed("a", 10)];
  const clicked = linkRequests(NO_LINKS, turns, null, resumes, NONE);
  const next = linkRequests(
    clicked.links,
    [
      ...turns,
      {
        id: 4,
        role: "USER",
        content: "[쇼핑] 다 했어요. 다른 일은 그대로 두세요.",
      },
    ],
    21,
    resumes,
    NONE,
  );
  assert.equal(next.links.follows.get(21), 10);
});

test("닫기에 실패한 뒤 다시 누른 시도는 새 기록이라 그때의 기준으로 묶인다", () => {
  // 첫 시도(a#1)는 닫기에 실패해 지워졌고, 그사이 사람이 질문을 보낸 뒤 다시 눌렀다(a#2).
  const turns: LinkTurn[] = [
    answer(1, 10),
    { id: 2, role: "USER", content: "다른 질문" },
    answer(3, 20),
  ];
  const first = linkRequests(
    NO_LINKS,
    [answer(1, 10)],
    null,
    [closed("a#1", 10)],
    NONE,
  );
  const retry = [closed("a#2", 10)];
  const clicked = linkRequests(first.links, turns, null, retry, NONE);
  assert.deepEqual(clicked.waiting, retry);
  const next = linkRequests(clicked.links, turns, 21, retry, NONE);
  assert.equal(next.links.follows.get(21), 10);
});

test("연결이 돌아도 처음 요청 판정은 멈춘다", () => {
  const loop = new Map([
    [1, 2],
    [2, 1],
  ]);
  assert.equal(typeof requestRoot(loop, 1), "number");
});
