import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test from "node:test";
import {
  BASELINE,
  checkFileLengths,
  isLimited,
  LIMIT,
  updateBaseline,
} from "./check-file-length.ts";

const SCRIPT = join(import.meta.dirname, "check-file-length.ts");
const BIG = "backend/core/src/main/java/Big.java";

function fixture(t: test.TestContext) {
  const root = mkdtempSync(join(tmpdir(), "file-length-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  execFileSync("git", ["init", "-q", root]);
  const write = (file: string, text: string) => {
    mkdirSync(dirname(join(root, file)), { recursive: true });
    writeFileSync(join(root, file), text);
  };
  return {
    root,
    write,
    put: (file: string, lines: number) => write(file, "줄\n".repeat(lines)),
    freeze: (baseline: Record<string, number>) =>
      write(BASELINE, `${JSON.stringify(baseline, null, 2)}\n`),
    baseline: () => readFileSync(join(root, BASELINE), "utf8"),
  };
}

test("새 파일은 500줄까지 통과하고 501줄이면 파일과 줄 수, 상한, 할 일을 알린다", (t) => {
  const f = fixture(t);
  f.freeze({});
  f.put(BIG, LIMIT);
  assert.deepEqual(checkFileLengths(f.root).errors, []);
  f.put(BIG, LIMIT + 1);
  const { errors } = checkFileLengths(f.root);
  assert.equal(errors.length, 1);
  assert.match(errors[0], /Big\.java: 지금 501줄, 상한 500줄/);
  assert.match(errors[0], /역할 하나를 새 타입/);
});

test("기준에 든 파일은 적힌 줄 수까지 통과하고 한 줄이라도 늘면 실패한다", (t) => {
  const f = fixture(t);
  f.freeze({ [BIG]: 700 });
  f.put(BIG, 700);
  assert.deepEqual(checkFileLengths(f.root), {
    errors: [],
    notices: [],
    checked: 1,
  });
  f.put(BIG, 701);
  assert.match(
    checkFileLengths(f.root).errors.join("\n"),
    /Big\.java: 지금 701줄, 상한 700줄/,
  );
});

test("기준보다 줄었거나 500줄 안으로 들어왔거나 없어진 파일은 실패하지 않고 기준을 줄이라고 알린다", (t) => {
  const f = fixture(t);
  f.freeze({ "web/src/a.ts": 700, "web/src/b.ts": 700, "web/src/c.ts": 700 });
  f.put("web/src/a.ts", 650);
  f.put("web/src/b.ts", 500);
  const { errors, notices } = checkFileLengths(f.root);
  assert.deepEqual(errors, []);
  assert.equal(notices.length, 3);
  assert.match(notices[0], /a\.ts: 기준 700줄, 지금 650줄.*기준을 줄인다/);
  assert.match(notices[1], /b\.ts: 기준 700줄, 지금 500줄.*기준에서 뺀다/);
  assert.match(notices[2], /c\.ts: .*기준에서 뺀다/);
});

test("테스트와 생성된 파일, 글자 표, 소스가 아닌 파일은 보지 않고 운영 소스는 언어와 상관없이 본다", () => {
  for (const file of [
    "backend/core/src/test/java/A.java",
    "backend/core/src/testFixtures/java/A.java",
    "scripts/checks/a.test.ts",
    "web/test/browser/a.spec.ts",
    "hermes/plugins/fos-ctx/tests/test_a.py",
    "connectors/gmail/src/html-entities.ts",
    "connectors/tossinvest/src/api-contract-generated.ts",
    "docs/prd.md",
    "backend/core/src/main/resources/db/migration/V1__a.sql",
  ])
    assert.equal(isLimited(file), false, file);
  for (const file of [
    BIG,
    "backend/build.gradle.kts",
    "web/src/components/a.tsx",
    "web/scripts/a.mts",
    "scripts/ci/a.mjs",
    "hermes/plugins/fos-ctx/a.py",
    "web/src/lib/latest.ts",
    "web/src/components/test-card.tsx",
  ])
    assert.equal(isLimited(file), true, file);
});

test("아직 추적하지 않은 새 파일도 보고 gitignore 에 든 파일은 보지 않는다", (t) => {
  const f = fixture(t);
  f.freeze({});
  f.write(".gitignore", "build/\n");
  f.put("web/build/a.js", 900);
  f.put("web/src/가.ts", 900);
  const { errors, checked } = checkFileLengths(f.root);
  assert.equal(checked, 1);
  assert.match(errors.join("\n"), /web\/src\/가\.ts: 지금 900줄/);
});

test("다시 만들기는 500줄을 넘는 파일만 경로 순서로 한 줄씩 적고 늘어난 값을 알린다", (t) => {
  const f = fixture(t);
  f.freeze({
    "web/src/a.ts": 600,
    "web/src/b.ts": 700,
    "web/src/gone.ts": 900,
  });
  f.put("web/src/b.ts", 650);
  f.put("web/src/a.ts", 601);
  f.put("web/src/new.ts", 510);
  f.put("web/src/small.ts", 20);
  const raised = updateBaseline(f.root);
  assert.equal(
    f.baseline(),
    '{\n  "web/src/a.ts": 601,\n  "web/src/b.ts": 650,\n  "web/src/new.ts": 510\n}\n',
  );
  assert.deepEqual(raised, [
    "web/src/a.ts: 600줄 → 601줄",
    "web/src/new.ts: 새로 넣음 → 510줄",
  ]);
  assert.deepEqual(checkFileLengths(f.root).errors, []);
  assert.deepEqual(checkFileLengths(f.root).notices, []);
});

test("기준 파일에 머지 충돌 표시가 남으면 검사는 실패하고 명령 하나로 다시 만든다", (t) => {
  const f = fixture(t);
  f.put(BIG, 700);
  f.write(
    BASELINE,
    `{\n<<<<<<< HEAD\n  "${BIG}": 690\n=======\n  "${BIG}": 680\n>>>>>>> main\n}\n`,
  );
  const run = (...args: string[]) =>
    spawnSync(process.execPath, [SCRIPT, "--root", f.root, ...args], {
      encoding: "utf8",
    });
  const broken = run();
  assert.equal(broken.status, 1);
  assert.match(broken.stderr, /기준 파일을 읽지 못했다.*--update/s);
  const updated = run("--update");
  assert.equal(updated.status, 0, updated.stderr);
  assert.equal(f.baseline(), `{\n  "${BIG}": 700\n}\n`);
  assert.equal(run().status, 0);
});

test("명령은 위반이 있으면 1 로 끝나고 빈 줄과 주석을 지우지 말라고 알린다", (t) => {
  const f = fixture(t);
  f.freeze({});
  f.put(BIG, 501);
  const result = spawnSync(process.execPath, [SCRIPT, "--root", f.root], {
    encoding: "utf8",
  });
  assert.equal(result.status, 1);
  assert.match(result.stderr, /Big\.java: 지금 501줄/);
  assert.match(result.stderr, /빈 줄이나 주석을 지워/);
  const unknown = spawnSync(process.execPath, [SCRIPT, "--unknown"], {
    encoding: "utf8",
  });
  assert.equal(unknown.status, 2);
});
