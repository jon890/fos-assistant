import assert from "node:assert/strict";
import { test } from "node:test";
import {
  escapeFolds,
  foldTop,
  innerLayerOpen,
  popScreen,
  pushScreen,
} from "../../src/components/browser/use-screen-escape.ts";

test("넘겨받은 화면이 열린 동안 Esc 는 화면을 접는다", () => {
  /** 스펙 REQ5, DECISION37 의 Esc 가 화면을 접지 않으면 깨진다. */
  assert.equal(escapeFolds({ key: "Escape", isComposing: false }, false), true);
});

test("다른 키와 한글 조합 중의 Esc 는 화면을 접지 않는다", () => {
  /** 글자를 넣다 조합을 끝내는 Esc 로 화면이 닫히면 깨진다. */
  assert.equal(escapeFolds({ key: "Enter", isComposing: false }, false), false);
  assert.equal(escapeFolds({ key: "Escape", isComposing: true }, false), false);
});

test("화면 밖의 확인 창이나 메뉴가 열려 있으면 그 층이 Esc 를 받게 넘긴다", () => {
  /** 답장 메뉴나 스킬 목록을 닫으려던 Esc 가 화면까지 접으면 깨진다. */
  assert.equal(escapeFolds({ key: "Escape", isComposing: false }, true), false);
});

const esc = { key: "Escape", isComposing: false };

test("화면 둘이 열려 있으면 Esc 는 맨 나중에 연 화면만 접고, 그 화면을 내리면 다음 Esc 가 앞 화면을 접는다", () => {
  /** 데스크톱에서 넘기기 화면과 브라우저 카드 화면이 함께 열렸을 때 둘 다 접히거나 앞 화면이 먼저 접히면 깨진다. */
  const closed: string[] = [];
  const first = { close: () => closed.push("first") };
  const second = { close: () => closed.push("second") };
  assert.equal(pushScreen(first), true);
  assert.equal(pushScreen(second), false);
  assert.equal(foldTop(esc, false), true);
  assert.deepEqual(closed, ["second"]);
  assert.equal(popScreen(second), false);
  assert.equal(foldTop(esc, false), true);
  assert.deepEqual(closed, ["second", "first"]);
  assert.equal(popScreen(first), true);
  assert.equal(foldTop(esc, false), false);
});

test("화면 밖의 층이 열려 있거나 조합 중이면 쌓인 화면을 접지 않는다", () => {
  /** Esc 가 답장 메뉴 대신 화면을 접거나 한글 조합을 끝내는 Esc 로 화면이 닫히면 깨진다. */
  const closed: string[] = [];
  const entry = { close: () => closed.push("screen") };
  pushScreen(entry);
  assert.equal(foldTop(esc, true), false);
  assert.equal(foldTop({ key: "Escape", isComposing: true }, false), false);
  assert.deepEqual(closed, []);
  popScreen(entry);
});

/** `closest` 결과로 화면 껍데기 안인지 정하는 가짜 요소 목록을 돌려주는 문서다. */
function fakeDoc(insideStage: boolean[]) {
  return {
    querySelectorAll: () =>
      insideStage.map((inside) => ({ closest: () => (inside ? {} : null) })),
  } as unknown as Pick<Document, "querySelectorAll">;
}

test("화면 껍데기 안의 확인 줄은 다른 층으로 세지 않고, 껍데기 밖의 메뉴나 확인 창만 센다", () => {
  /** 화면 안 「직접 하시겠어요?」 줄 때문에 Esc 가 화면을 접지 못하거나, 밖의 메뉴를 무시하면 깨진다. */
  assert.equal(innerLayerOpen(fakeDoc([])), false);
  assert.equal(innerLayerOpen(fakeDoc([true])), false);
  assert.equal(innerLayerOpen(fakeDoc([true, false])), true);
});
