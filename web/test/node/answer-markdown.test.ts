import assert from "node:assert/strict";
import test from "node:test";
import { createElement, type ComponentType } from "react";
import { loadMounted, mount } from "./mounted-screen.ts";

/** 답 Markdown 이 화면의 요소가 되는 것을 실제 부품으로 그려 본다. 글자 크기, 표의 폭, 그림은 chat.spec.ts 가 본다. */

const { Markdown } = loadMounted<{
  Markdown: ComponentType<{ children: string }>;
}>("packages/shared/src/components/chat/markdown.tsx");
const draw = (t: Parameters<typeof mount>[0], text: string) =>
  mount(t, createElement(Markdown, null, text));

test("구분 줄 없는 표도 머리와 칸이 있는 표로 그린다", async (t) => {
  const screen = await draw(
    t,
    "번호 | 구분 | 금액\n1 | 식비 | 100\n2 | 교통 | 200\n3 | 기타 | 300",
  );
  const texts = (tag: string) => screen.tags(tag).map((cell) => cell.text);
  assert.equal(screen.tags("table").length, 1);
  assert.deepEqual(texts("th"), ["번호", "구분", "금액"]);
  assert.equal(screen.tags("tr").length, 4);
  assert.deepEqual(texts("td"), [
    ...["1", "식비", "100"],
    ...["2", "교통", "200"],
    ...["3", "기타", "300"],
  ]);
});
