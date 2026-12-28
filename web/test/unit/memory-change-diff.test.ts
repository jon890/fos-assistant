import assert from "node:assert/strict";
import test from "node:test";
import { memoryChangeBlocks } from "../../src/lib/memory-change-diff.ts";

test("문단에 문장을 더하면 그 문장만 더함이고 나머지 문단은 수만 남는다", () => {
  assert.deepEqual(
    memoryChangeBlocks(
      "산책은 아침에 한다.\n\n- 물을 챙긴다.\n- 모자를 쓴다.",
      "산책은 아침에 한다. 비가 오면 쉰다.\n\n- 물을 챙긴다.\n- 모자를 쓴다.",
    ),
    [
      {
        kind: "changed",
        sentences: [
          { kind: "same", text: "산책은 아침에 한다. " },
          { kind: "added", text: "비가 오면 쉰다." },
        ],
      },
      { kind: "folded", count: 2 },
    ],
  );
});

test("문단을 통째로 빼면 그 문단만 뺌이다", () => {
  assert.deepEqual(memoryChangeBlocks("가다.\n나다.\n다다.", "가다.\n다다."), [
    { kind: "folded", count: 1 },
    { kind: "changed", sentences: [{ kind: "removed", text: "나다." }] },
    { kind: "folded", count: 1 },
  ]);
});

test("문장을 바꾸면 뺀 문장이 더한 문장보다 먼저 온다", () => {
  assert.deepEqual(
    memoryChangeBlocks(
      "차를 마신다. 아침에 걷는다. 일찍 잔다.",
      "차를 마신다. 저녁에 걷는다. 일찍 잔다.",
    ),
    [
      {
        kind: "changed",
        sentences: [
          { kind: "same", text: "차를 마신다. " },
          { kind: "removed", text: "아침에 걷는다. " },
          { kind: "added", text: "저녁에 걷는다. " },
          { kind: "same", text: "일찍 잔다." },
        ],
      },
    ],
  );
});

test("문장의 순서만 바꾸면 옮긴 문장이 한 번 빠지고 한 번 더해진다", () => {
  const blocks = memoryChangeBlocks("가다. 나다.", "나다. 가다.");
  const sentences = blocks.flatMap((block) =>
    block.kind === "changed"
      ? block.sentences.map(({ kind, text }) => `${kind}:${text.trim()}`)
      : [],
  );
  assert.deepEqual(sentences, ["removed:가다.", "same:나다.", "added:가다."]);
});

test("같은 글이거나 빈 줄, 줄 나누기만 다르면 바뀐 문장이 없다", () => {
  assert.deepEqual(memoryChangeBlocks("가다.\n나다.", "가다.\n나다."), []);
  assert.deepEqual(memoryChangeBlocks("가다.\n나다.", "가다.\n\n나다."), []);
  assert.deepEqual(memoryChangeBlocks("가다. 나다.", "가다.\n나다."), []);
});

test("문단의 첫 문장만 빼면 남은 문장을 바뀌지 않은 문단으로 접지 않는다", () => {
  assert.deepEqual(memoryChangeBlocks("가다. 나다.", "나다."), [
    { kind: "changed", sentences: [{ kind: "removed", text: "가다. " }] },
    { kind: "changed", sentences: [{ kind: "same", text: "나다." }] },
  ]);
});

test("빈 글에서 시작하면 모든 문단이 더함이다", () => {
  assert.deepEqual(memoryChangeBlocks("", "가다."), [
    { kind: "changed", sentences: [{ kind: "added", text: "가다." }] },
  ]);
});

test("날짜와 번호의 마침표에서는 나누지 않고 소문자와 기호로 시작하는 문장은 나눈다", () => {
  assert.deepEqual(
    memoryChangeBlocks(
      "1. 시작은 2026. 3. 5. 이다. pc 를 쓴다! <b>끝</b>",
      "1. 시작은 2026. 3. 6. 이다. pc 를 쓴다! <b>끝</b>",
    ),
    [
      {
        kind: "changed",
        sentences: [{ kind: "removed", text: "1. 시작은 2026. 3. 5. 이다. " }],
      },
      {
        kind: "changed",
        sentences: [
          { kind: "added", text: "1. 시작은 2026. 3. 6. 이다. " },
          { kind: "same", text: "pc 를 쓴다! " },
          { kind: "same", text: "<b>끝</b>" },
        ],
      },
    ],
  );
});
