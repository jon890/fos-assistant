import assert from "node:assert/strict";
import test from "node:test";
import { isAwaitingApply } from "../../packages/shared/src/lib/binding-poll.ts";

type View = Parameters<typeof isAwaitingApply>[0];

/** 서버가 준비하는 중이고 재시작 대기가 아닌 바인딩이다. 표의 줄마다 다른 칸만 바꾼다. */
const applying: View = {
  status: "PENDING",
  preparing: true,
  restartRequired: false,
  removed: false,
};

const cases: [name: string, change: Partial<View>, awaiting: boolean][] = [
  ["서버가 준비하는 중이면 기다리면 바뀌므로 다시 읽는다", {}, true],
  [
    "서버가 멈춘 바인딩은 사람이 다시 확인하기 전에 바뀌지 않아 읽지 않는다",
    { preparing: false },
    false,
  ],
  [
    "재시작 대기는 준비하는 중이어도 몇 시간 걸릴 수 있어 읽지 않는다",
    { restartRequired: true },
    false,
  ],
  [
    "없앤 플러그인의 바인딩은 준비하는 중이어도 반영되지 않아 읽지 않는다",
    { removed: true },
    false,
  ],
  ["이미 READY 면 읽지 않는다", { status: "READY", preparing: false }, false],
  [
    "READY 인데 재시작을 기다리면 읽지 않는다",
    { status: "READY", restartRequired: true },
    false,
  ],
  ["붙지 않았으면 읽지 않는다", { status: null, preparing: false }, false],
];

for (const [name, change, awaiting] of cases)
  test(name, () => {
    assert.equal(isAwaitingApply({ ...applying, ...change }), awaiting);
  });
