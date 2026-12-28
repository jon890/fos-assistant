// PR CI 의 base 비교 검사가 이벤트의 base.sha 대신 CI 가 합친 main 을 기준으로 쓰는지 본다.
// base.sha 는 그 뒤 main 에 들어온 커밋(버전 봇 PR 등)을 빠뜨려, 그 변경을 이 PR 의 변경으로 잡는다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { checksFor } from "../../scripts/ci/run/quality-checks.ts";

const CI = readFileSync(
  join(import.meta.dirname, "../../.github/workflows/ci.yml"),
  "utf8",
);

/** 그 이름의 env 줄이 하나뿐인지 보고 돌려준다. 같은 이름이 둘이면 한쪽만 고쳐질 수 있다. */
function envLine(name: string): string {
  const lines = CI.split("\n").filter((item) =>
    item.trim().startsWith(`${name}:`),
  );
  assert.equal(lines.length, 1, `ci.yml 에 ${name} 줄이 하나여야 한다`);
  return lines[0].trim();
}

const QUALITY = CI.slice(
  CI.indexOf("\n  quality:\n"),
  CI.indexOf("\n  required:\n"),
);
const base = "test/repo/ci-check-base.test.ts";
const command = (name: string) =>
  checksFor({ GITHUB_EVENT_NAME: "pull_request", FRAGMENT_BASE: base })
    .find((check) => check.name === name)
    ?.commands[0].args.join(" ") ?? "";

test("지시문 변경 파일과 플러그인, 계약 조각 검사는 merge 커밋의 첫째 부모(HEAD^1)와 비교한다", () => {
  assert.equal(envLine("FRAGMENT_BASE"), "FRAGMENT_BASE: HEAD^1");
  assert.ok(
    command("플러그인 버전 조각 검사").includes(
      `check-plugin-versions.ts ${base} `,
    ),
  );
  assert.ok(
    command("지시문 변경 파일 검사").endsWith(
      `check-instruction-changes.ts ${base}`,
    ),
  );
  assert.ok(command("계약 변경 조각 검사").includes(` --base ${base} `));
});

test("마이그레이션 버전 검사는 PR 에서 base.sha 대신 merge 커밋의 첫째 부모와 비교한다", () => {
  // 첫 줄은 기준을 정하는 단계이고, 둘째 줄은 그 단계의 결과를 검사에 넘긴다.
  const [line, passed, ...rest] = CI.split("\n").filter((item) =>
    item.trim().startsWith("MIGRATION_BASE:"),
  );
  assert.deepEqual(rest, []);
  assert.match(passed, /\$\{\{ steps\.migration\.outputs\.base \}\}/);
  assert.match(line, /github\.event_name == 'pull_request' && 'HEAD\^1'/);
  assert.doesNotMatch(line, /pull_request\.base\.sha/);
});

test("quality job 은 HEAD^1 을 읽을 수 있게 전체 이력을 받는다", () => {
  assert.match(QUALITY, /fetch-depth: 0/);
});

test("quality job 은 checkout ref 를 바꾸지 않아 HEAD^1 이 CI 가 합친 main 으로 남는다", () => {
  // ref 를 PR head 로 바꾸면 HEAD^1 이 PR 의 직전 커밋이 되어 검사가 조용히 약해진다.
  assert.doesNotMatch(QUALITY, /^\s+ref:/m);
});
