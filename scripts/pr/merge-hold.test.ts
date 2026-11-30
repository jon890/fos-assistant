import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { findHold } from "./merge-hold.mjs";

const SCRIPT = fileURLToPath(new URL("./merge-hold.mjs", import.meta.url));

test("줄 머리의 머지 보류 줄에서 이유를 꺼낸다", () => {
  assert.equal(findHold("머지 보류: 독립 verify 대기\n\n## 배경"), "독립 verify 대기");
  assert.equal(findHold("## 배경\n본문\n  머지 보류: 사람 확인"), "사람 확인");
});

test("굵은 글씨와 목록 기호를 허용한다", () => {
  assert.equal(findHold("**머지 보류:** 독립 verify 대기"), "독립 verify 대기");
  assert.equal(findHold("**머지 보류**: 독립 verify 대기"), "독립 verify 대기");
  assert.equal(findHold("- 머지 보류: 대기"), "대기");
  assert.equal(findHold("* **머지 보류:** 대기"), "대기");
});

test("이유가 비어 있어도 보류로 본다", () => {
  assert.equal(findHold("머지 보류:"), "");
});

test("본문 중간의 일반 문장과 빈 본문은 통과한다", () => {
  assert.equal(findHold("머지 보류는 verify 뒤 지운다."), null);
  assert.equal(findHold("이 PR 은 머지 보류: 줄을 다룬다."), null);
  assert.equal(findHold(""), null);
  assert.equal(findHold(undefined), null);
});

test("스크립트는 보류 줄이 있으면 1, 없으면 0 으로 끝난다", () => {
  const run = (body: string) =>
    spawnSync(process.execPath, [SCRIPT], { env: { ...process.env, PR_BODY: body }, encoding: "utf8" });
  const held = run("머지 보류: 독립 verify 대기");
  assert.equal(held.status, 1);
  assert.match(held.stdout, /독립 verify 대기/);
  assert.equal(run("## 배경\n머지 보류는 없다").status, 0);
});
