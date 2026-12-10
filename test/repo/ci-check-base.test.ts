// PR CI 의 base 비교 검사가 이벤트의 base.sha 대신 CI 가 합친 main 을 기준으로 쓰는지 본다.
// base.sha 는 그 뒤 main 에 들어온 커밋(버전 봇 PR 등)을 빠뜨려, 그 변경을 이 PR 의 변경으로 잡는다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

const CI = readFileSync(join(import.meta.dirname, "../../.github/workflows/ci.yml"), "utf8");

function envLine(name: string): string {
  const line = CI.split("\n").find((item) => item.trim().startsWith(`${name}:`));
  assert.ok(line, `ci.yml 에 ${name} 줄이 없다`);
  return line.trim();
}

test("플러그인 버전 조각 검사는 merge 커밋의 첫째 부모(HEAD^1)와 비교한다", () => {
  assert.equal(envLine("PLUGIN_BASE"), "PLUGIN_BASE: HEAD^1");
});

test("마이그레이션 버전 검사는 PR 에서 base.sha 대신 merge 커밋의 첫째 부모와 비교한다", () => {
  const line = envLine("MIGRATION_BASE");
  assert.match(line, /github\.event_name == 'pull_request' && 'HEAD\^1'/);
  assert.doesNotMatch(line, /pull_request\.base\.sha/);
});

test("unit job 은 HEAD^1 을 읽을 수 있게 전체 이력을 받는다", () => {
  const unit = CI.slice(CI.indexOf("\n  unit:\n"), CI.indexOf("\n  bun-audit:\n"));
  assert.match(unit, /fetch-depth: 0/);
});
