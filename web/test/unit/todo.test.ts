import assert from "node:assert/strict";
import { test } from "node:test";
import { activeAsk, needsCount, progressLine } from "../../src/lib/todo.ts";

const ASK = [
  "골라 주세요.",
  "<ask>",
  '<question header="식당">어디로 갈까?</question>',
  "<option>행복담</option>",
  "</ask>",
].join("\n");

const LATER_ASK = [
  "<ask>",
  "<question>몇 시?</question>",
  "<option>열두 시</option>",
  "</ask>",
].join("\n");

type Row = {
  id: number | string;
  role: "USER" | "ASSISTANT" | "SYSTEM";
  content: string;
  replacesMessageId?: number | null;
};

const user = (id: number, content = "물음"): Row => ({
  id,
  role: "USER",
  content,
});
const answer = (
  id: number,
  content: string,
  replaces: number | null = null,
): Row => ({
  id,
  role: "ASSISTANT",
  content,
  replacesMessageId: replaces,
});

test("마지막 답의 마지막 묻는 카드를 고른다", () => {
  const ask = activeAsk(
    [user(1), answer(2, `${ASK}\n\n${LATER_ASK}`)],
    {},
    false,
  );
  assert.equal(ask?.questions[0].text, "몇 시?");
});

test("마지막 줄이 사용자 글이거나 카드가 없는 답이면 없다", () => {
  assert.equal(
    activeAsk([user(1), answer(2, ASK), user(3, "행복담")], {}, false),
    null,
  );
  assert.equal(activeAsk([user(1), answer(2, "그냥 답")], {}, false), null);
  assert.equal(activeAsk([], {}, false), null);
});

test("돌고 있는 turn 이 있거나 저장 전 줄이 있으면 없다", () => {
  assert.equal(activeAsk([user(1), answer(2, ASK)], {}, true), null);
  assert.equal(
    activeAsk(
      [
        user(1),
        answer(2, ASK),
        { id: "user-pending", role: "USER", content: "다음" },
      ],
      {},
      false,
    ),
    null,
  );
});

test("이전 버전의 답을 보고 있으면 없고, 최신 버전이면 그 답의 카드다", () => {
  const turns = [user(1), answer(2, ASK), answer(3, "다시 만든 답", 2)];
  assert.equal(activeAsk(turns, {}, false), null);
  assert.equal(activeAsk(turns, { 2: 0 }, false), null);
  const regenerated = [user(1), answer(2, "처음 답"), answer(3, ASK, 2)];
  assert.equal(activeAsk(regenerated, {}, false)?.questions[0].header, "식당");
});

test("위 막대 한 줄은 확인 필요를 먼저, 없으면 진행 중을 센다", () => {
  assert.equal(progressLine({ running: [], needing: [], loose: 0 }), null);
  assert.deepEqual(
    progressLine({ running: ["task:7"], needing: [], loose: 0 }),
    {
      text: "맡긴 일 1건 진행 중",
      card: "task:7",
    },
  );
  assert.deepEqual(
    progressLine({ running: ["task:7", "work:8"], needing: [], loose: 0 }),
    {
      text: "맡긴 일 2건 진행 중",
      card: null,
    },
  );
  // 확인 필요가 있으면 진행 중은 글에 들지 않는다.
  assert.deepEqual(
    progressLine({ running: ["task:7"], needing: ["work:9"], loose: 0 }),
    {
      text: "확인할 일 1건",
      card: "work:9",
    },
  );
});

test("큰 작업 카드 하나의 확인 필요 줄 둘은 「확인할 일 2건」 이고 누르면 그 카드로 간다", () => {
  // multi-task-card spec REQ9: 확인할 일은 사람 손을 기다리는 하위 작업마다 센다.
  assert.deepEqual(
    progressLine({ running: [], needing: ["work:3", "work:3"], loose: 0 }),
    {
      text: "확인할 일 2건",
      card: "work:3",
    },
  );
  // 다른 카드나 카드 밖의 것이 섞이면 한 카드로 가지 않는다.
  assert.equal(
    progressLine({ running: [], needing: ["work:3", "task:4"], loose: 0 })
      ?.card,
    null,
  );
  assert.equal(
    progressLine({ running: [], needing: ["work:3", "work:3"], loose: 1 })
      ?.card,
    null,
  );
});

test("카드에 딸리지 않은 기다리는 것은 확인 필요로 세고 옆 패널로 보낸다", () => {
  assert.deepEqual(progressLine({ running: [], needing: [], loose: 1 }), {
    text: "확인할 일 1건",
    card: null,
  });
  assert.deepEqual(progressLine({ running: [], needing: [9], loose: 2 }), {
    text: "확인할 일 3건",
    card: null,
  });
});

test("확인할 일의 수는 확인 필요 카드와 카드에 딸리지 않은 기다리는 것을 더하고 진행 중은 세지 않는다", () => {
  assert.equal(needsCount({ running: [7], needing: [], loose: 0 }), 0);
  assert.equal(needsCount({ running: [], needing: [9], loose: 0 }), 1);
  assert.equal(needsCount({ running: [7], needing: [9], loose: 2 }), 3);
});
