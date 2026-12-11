import assert from "node:assert/strict";
import test from "node:test";
import { createElement } from "react";
import { sameRowProps } from "../../src/components/chat/row-memo.ts";

test("새로 만든 배열과 객체라도 한 단계 안의 값이 같으면 같은 줄로 본다", () => {
  const use = { executionId: 1, memoryId: 2 };
  const turn = { id: 3, content: "답" };
  assert.equal(
    sameRowProps(
      { turn, memoryUses: [use], slot: { slotId: "a", index: 0 } },
      { turn, memoryUses: [use], slot: { slotId: "a", index: 0 } },
    ),
    true,
  );
});

test("배열 안의 값이나 객체의 칸이 바뀌면 다시 그린다", () => {
  assert.equal(
    sameRowProps({ uses: [{ id: 1 }] }, { uses: [{ id: 1 }] }),
    false,
  );
  assert.equal(
    sameRowProps({ slot: { index: 0 } }, { slot: { index: 1 } }),
    false,
  );
  assert.equal(sameRowProps({ latest: true }, { latest: false }), false);
});

test("넘기는 값이 생기거나 빠지면 다시 그린다", () => {
  assert.equal(sameRowProps({ onAnswer: undefined }, {}), false);
  assert.equal(sameRowProps({}, { onAnswer: () => undefined }), false);
});

test("React 요소와 함수는 같은 참조여야 같은 줄로 본다", () => {
  const footer = createElement("span", null, "카드");
  assert.equal(sameRowProps({ footer }, { footer }), true);
  assert.equal(
    sameRowProps(
      { footer: createElement("span", null, "카드") },
      { footer: createElement("span", null, "카드") },
    ),
    false,
  );
  assert.equal(
    sameRowProps({ onReply: () => undefined }, { onReply: () => undefined }),
    false,
  );
});
