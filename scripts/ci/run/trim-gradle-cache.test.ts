import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  chmodSync,
  existsSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";

const file = ".github/workflows/trim-gradle-cache.yml";
const workflow = existsSync(file) ? readFileSync(file, "utf8") : "";

/** 가짜 gh 로 지우는 단계의 셸을 그대로 돌리고 gh 가 받은 인자를 돌려준다. */
function runTrim(cachesPerPrefix: number, deleteStatus = 0) {
  const script = /^ {8}run: \|\n((?: {10}.*\n|\n)+)/m
    .exec(workflow)?.[1]
    .replace(/^ {10}/gm, "");
  assert.ok(script, "캐시를 지우는 단계가 없다");
  const bin = mkdtempSync(join(tmpdir(), "fos-trim-"));
  try {
    const log = join(bin, "calls");
    // 목록은 요청한 정렬대로 최근에 쓴 것부터 id 를 낸다. jq 식은 실제 jq 로 돌린다.
    writeFileSync(
      join(bin, "gh"),
      `#!/usr/bin/env bash
echo "$*" >> "${log}"
if [ "$2" = delete ]; then exit ${deleteStatus}; fi
while [ $# -gt 0 ]; do
  case "$1" in --key) key=$2 ;; --jq) filter=$2 ;; esac
  shift
done
base=100; case "$key" in gradle-home-*) base=200 ;; esac
jq -n --argjson base "$base" '[range(${cachesPerPrefix}) | {id: ($base + .)}]' | jq -r "$filter"
`,
    );
    chmodSync(join(bin, "gh"), 0o755);
    const { status, stderr } = spawnSync(
      "bash",
      ["-eo", "pipefail", "-c", script],
      {
        encoding: "utf8",
        env: { ...process.env, PATH: `${bin}:${process.env.PATH}` },
      },
    );
    const calls = readFileSync(log, "utf8").trim().split("\n");
    return { status, stderr, calls };
  } finally {
    rmSync(bin, { recursive: true, force: true });
  }
}

const deleted = (calls: string[]) =>
  calls
    .filter((call) => call.startsWith("cache delete "))
    .map((call) => call.split(" ")[2]);

test("main 의 Gradle 빌드 캐시와 홈 캐시는 최근에 쓴 세 개만 남기고 지운다", () => {
  const { status, stderr, calls } = runTrim(5);
  assert.equal(status, 0, stderr);
  assert.deepEqual(deleted(calls), ["103", "104", "203", "204"]);
  const lists = calls.filter((call) => call.startsWith("cache list "));
  assert.equal(lists.length, 2);
  for (const call of lists) {
    // 라이브러리 캐시(gradle-dependencies-)와 PR 의 캐시는 목록에 넣지 않는다.
    assert.match(call, /--key gradle-(?:build-cache|home)- /);
    assert.match(call, /--ref refs\/heads\/main /);
    assert.match(call, /--sort last_accessed_at --order desc /);
  }
});

test("남길 개수를 넘지 않으면 캐시를 지우지 않는다", () => {
  const { status, stderr, calls } = runTrim(3);
  assert.equal(status, 0, stderr);
  assert.deepEqual(deleted(calls), []);
});

test("캐시를 지우지 못하면 실행이 실패로 드러난다", () => {
  assert.notEqual(runTrim(5, 1).status, 0);
});

test("캐시를 지우는 권한은 main 의 CI 가 끝난 뒤 저장소 코드를 받지 않는 job 만 갖는다", () => {
  assert.match(
    workflow,
    /workflow_run:\n {4}workflows: \[CI\]\n {4}types: \[completed\]\n {4}branches: \[main\]/,
  );
  // 포크의 main 브랜치에서 연 PR 도 branches 조건에 맞으므로 이벤트로 한 번 더 거른다.
  assert.match(
    workflow,
    /if: github\.event\.workflow_run\.event != 'pull_request'/,
  );
  assert.match(workflow, /^permissions: \{\}$/m);
  assert.match(workflow, /^ {4}permissions:\n {6}actions: write\n {4}steps:/m);
  assert.doesNotMatch(workflow, /uses:/);
  assert.doesNotMatch(
    readFileSync(".github/workflows/ci.yml", "utf8"),
    /actions: write/,
  );
});
