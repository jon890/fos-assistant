import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { collect, repoRoot, toJunit } from "./node-test-times-reporter.ts";

const reporter = new URL("./node-test-times-reporter.ts", import.meta.url).pathname;

test("top-level 테스트만 파일마다 묶어 시간을 더하고, 하위 테스트와 다른 이벤트는 세지 않는다", () => {
  const files = collect(
    [
      { type: "test:pass", data: { name: "a1", nesting: 0, file: "/r/test/a.test.ts", details: { duration_ms: 1500 } } },
      { type: "test:pass", data: { name: "a1-sub", nesting: 1, file: "/r/test/a.test.ts", details: { duration_ms: 1400 } } },
      { type: "test:fail", data: { name: "a2", nesting: 0, file: "/r/test/a.test.ts", details: { duration_ms: 500 } } },
      { type: "test:start", data: { name: "b1", nesting: 0, file: "/r/web/test/b.test.ts" } },
      { type: "test:pass", data: { name: "b1", nesting: 0, file: "/r/web/test/b.test.ts", details: { duration_ms: 250 } } },
    ],
    "/r",
  );
  assert.deepEqual(
    files.map((f) => [f.name, f.tests, f.failures, f.seconds]),
    [
      ["test/a.test.ts", 2, 1, 2],
      ["web/test/b.test.ts", 1, 0, 0.25],
    ],
  );
});

test("JUnit XML 은 파일마다 testsuite 하나에 file 속성과 실패 수를 두고, 이름의 특수 문자를 escape 한다", () => {
  const xml = toJunit([
    { name: "test/a&b.test.ts", tests: 2, failures: 1, seconds: 2, cases: [{ name: '"<x>"', seconds: 1.5, failed: false }, { name: "y", seconds: 0.5, failed: true }] },
  ]);
  assert.match(xml, /<testsuite name="test\/a&amp;b\.test\.ts" file="test\/a&amp;b\.test\.ts" tests="2" failures="1" errors="0" time="2\.000">/);
  assert.match(xml, /<testcase name="&quot;&lt;x&gt;&quot;" classname="test\/a&amp;b\.test\.ts" time="1\.500"\/>/);
  assert.match(xml, /<testcase name="y" [^>]*><failure\/><\/testcase>/);
});

test("저장소 root 는 cwd 에서 위로 올라가 .git 이 있는 폴더이고, 워크트리처럼 .git 이 파일이어도 찾는다", () => {
  const root = mkdtempSync(join(tmpdir(), "node-test-times-"));
  try {
    writeFileSync(join(root, ".git"), "gitdir: elsewhere\n");
    mkdirSync(join(root, "web/test"), { recursive: true });
    assert.equal(repoRoot(join(root, "web/test")), root);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});

test("node --test 의 reporter 로 붙이면 결과 파일에 실제 테스트 파일의 시간과 실패가 남는다", () => {
  const root = mkdtempSync(join(tmpdir(), "node-test-times-run-"));
  try {
    mkdirSync(join(root, ".git"));
    writeFileSync(join(root, "ok.test.ts"), 'import test from "node:test";\ntest("통과", () => {});\n');
    writeFileSync(join(root, "bad.test.ts"), 'import test from "node:test";\ntest("실패", () => { throw new Error("x"); });\n');
    const out = join(root, "times.xml");
    // 바깥 node --test 가 넣은 NODE_TEST_CONTEXT 가 남으면 안쪽 실행이 자식 모드로 돌아 reporter 를 쓰지 않는다.
    const { NODE_TEST_CONTEXT: _, ...env } = process.env;
    const result = spawnSync(
      process.execPath,
      ["--test", "--test-reporter=dot", "--test-reporter-destination=stdout", `--test-reporter=${reporter}`, `--test-reporter-destination=${out}`, "ok.test.ts", "bad.test.ts"],
      { cwd: root, encoding: "utf8", env },
    );
    assert.equal(result.status, 1, "실패한 테스트가 있으면 종료 코드는 그대로 1 이다");
    const xml = readFileSync(out, "utf8");
    assert.match(xml, /<testsuite name="ok\.test\.ts" file="ok\.test\.ts" tests="1" failures="0"/);
    assert.match(xml, /<testsuite name="bad\.test\.ts" file="bad\.test\.ts" tests="1" failures="1"/);
  } finally {
    rmSync(root, { recursive: true, force: true });
  }
});
