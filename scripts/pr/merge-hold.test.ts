import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { findHold } from "./merge-hold.mjs";

const SCRIPT = fileURLToPath(new URL("./merge-hold.mjs", import.meta.url));

test("줄 머리의 머지 보류 줄에서 이유를 꺼낸다", () => {
  assert.equal(
    findHold("머지 보류: PR2 배포 대기\n\n## 배경"),
    "PR2 배포 대기",
  );
  assert.equal(findHold("## 배경\n본문\n  머지 보류: 사람 확인"), "사람 확인");
});

test("굵은 글씨와 목록 기호를 허용한다", () => {
  assert.equal(findHold("**머지 보류:** PR2 배포 대기"), "PR2 배포 대기");
  assert.equal(findHold("**머지 보류**: PR2 배포 대기"), "PR2 배포 대기");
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

test("필수 검사 이름은 보류 줄이 없을 때만 출력한다", () => {
  const run = (body: string) =>
    spawnSync(process.execPath, [SCRIPT], {
      env: { ...process.env, PR_BODY: body },
      encoding: "utf8",
    });

  for (const body of ["머지 보류: PR2 배포 대기", "머지 보류:"]) {
    const held = run(body);
    assert.equal(held.status, 0);
    assert.equal(held.stdout.trim(), "merge-hold (머지 보류 중)");
  }

  const released = run("## 배경\n머지 보류는 없다");
  assert.equal(released.status, 0);
  assert.equal(released.stdout.trim(), "merge-hold");
});

test("워크플로 실행이 취소되면 마지막 머지 보류 검사를 건너뛴다", () => {
  const workflow = readFileSync(
    new URL("../../.github/workflows/merge-hold.yml", import.meta.url),
    "utf8",
  );
  const [, mergeHoldJob] = workflow.split(/^  merge-hold:\s*$/m);
  assert.ok(mergeHoldJob);
  const [job] = mergeHoldJob.split(/^  \S/m);
  assert.match(job, /^    if: \$\{\{ !cancelled\(\) \}\}$/m);
});
