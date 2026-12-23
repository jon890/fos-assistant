import assert from "node:assert/strict";
import { test } from "node:test";

import { tearDown, type TearDownSteps } from "./local-stack.ts";

function steps(calls: string[], left?: string[]): TearDownSteps {
  return {
    stopCreators: () => calls.push("stop"),
    removeBrowsers: () => calls.push("browsers"),
    removeSandboxes: () => calls.push("sandboxes"),
    composeDown: () => calls.push("compose-down"),
    leftoverNetwork: () => left,
  };
}

test("슬롯을 내릴 때 브라우저와 실행 공간을 지운 뒤에 compose 를 내린다", () => {
  const calls: string[] = [];
  tearDown("fos-local-x", steps(calls));
  assert.deepEqual(calls, ["stop", "browsers", "sandboxes", "compose-down"]);
});

test("내린 뒤에도 슬롯의 망이 남으면 붙어 있는 컨테이너 이름을 알리고 실패한다", () => {
  assert.throws(
    () => tearDown("fos-local-x", steps([], ["fos-browser-1"])),
    /fos-local-x 이 남았다.*fos-browser-1/,
  );
});
