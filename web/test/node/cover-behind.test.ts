import assert from "node:assert/strict";
import test from "node:test";
import { coverBehind } from "../../src/components/browser/cover-behind.ts";

/** `coverBehind` 가 쓰는 `parentElement`, `children`, `inert` 만 가진 대역이다. */
class FakeElement {
  inert = false;
  parentElement: FakeElement | null = null;
  children: FakeElement[] = [];
  append(...children: FakeElement[]) {
    for (const child of children) child.parentElement = this;
    this.children.push(...children);
    return this;
  }
}
Object.assign(globalThis, { HTMLElement: FakeElement });

function page() {
  const [chat, first, second] = [
    new FakeElement(),
    new FakeElement(),
    new FakeElement(),
  ];
  new FakeElement().append(chat, first, second);
  const cover = (screen: FakeElement) =>
    coverBehind(screen as unknown as HTMLElement);
  return { chat, first, second, cover };
}

test("나중에 연 덮는 화면이 먼저 닫히면 앞 화면은 다시 쓸 수 있고 대화는 막힌 채다", () => {
  const { chat, first, second, cover } = page();
  const closeFirst = cover(first);
  const closeSecond = cover(second);
  closeSecond();
  assert.deepEqual([chat.inert, first.inert], [true, false]);
  closeFirst();
  assert.deepEqual(
    [chat.inert, first.inert, second.inert],
    [false, false, false],
  );
});

test("앞에 연 덮는 화면이 먼저 닫히면 뒤 화면은 그대로 쓰고 모두 닫히면 원래 값으로 돌아온다", () => {
  const { chat, first, second, cover } = page();
  const closeFirst = cover(first);
  const closeSecond = cover(second);
  closeFirst();
  assert.deepEqual([chat.inert, second.inert], [true, false]);
  closeSecond();
  assert.deepEqual(
    [chat.inert, first.inert, second.inert],
    [false, false, false],
  );
});
