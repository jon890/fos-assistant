import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { copyFileSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { fileURLToPath } from "node:url";
import test from "node:test";
import { GRADES, LAYER_MIX_LINES, METRICS, classify } from "./pr-size.mjs";
import {
  WARN_RATIO,
  advice,
  isGitCommit,
  shouldSkip,
} from "./pr-size-hook.mjs";

const { production: MAX_LINES, files: MAX_FILES } = GRADES.D;
const SCRIPT = fileURLToPath(new URL("./pr-size-hook.mjs", import.meta.url));
const WARN_AT = Math.ceil(MAX_LINES * WARN_RATIO);
// 테스트 자식이 CI 출력이나 다른 저장소의 PR 을 보지 않게 한다.
const ENV = { ...process.env };
for (const key of [
  "GITHUB_OUTPUT",
  "GITHUB_STEP_SUMMARY",
  "GITHUB_ACTIONS",
  "GH_REPO",
])
  delete ENV[key];
// pr-size.mjs --json 과 같은 모양의 결과를 만든다.
const size = (
  production: number,
  layers = { server: 0, web: 0 },
  files = 1,
) => {
  const measured = { production, total: production, files };
  return {
    size: measured,
    limits: GRADES,
    metrics: METRICS,
    layers,
    ...classify(measured, layers),
  };
};

test("git commit 이 든 명령만 잡는다", () => {
  for (const command of [
    "git commit -m x",
    "git add -A && git commit -F msg",
    "git -C a/b commit",
    "cd x; git commit",
  ]) {
    assert.equal(isGitCommit(command), true, command);
  }
  for (const command of [
    "git status",
    "git log --grep commit",
    "echo git",
    "git commit-tree abc",
    undefined,
  ]) {
    assert.equal(isGitCommit(command), false, String(command));
  }
});

test("main 과 분리된 HEAD 는 건너뛴다", () => {
  assert.equal(shouldSkip({ branch: "main" }), true);
  assert.equal(shouldSkip({ branch: "" }), true);
  assert.equal(shouldSkip({ branch: "jon890/a" }), false);
});

test("기준의 80% 부터 알리고, 넘으면 다음 단계로 가기 전에 나누거나 예외 줄을 적으라고 한다", () => {
  assert.equal(advice(size(WARN_AT - 1)), null);
  const near = advice(size(WARN_AT)) ?? "";
  assert.match(near, new RegExp(`${WARN_AT}줄\\(기준 ${MAX_LINES}줄\\)`));
  assert.match(near, /한 층의 한 관심사만/);
  assert.match(near, /남은 범위/);
  assert.doesNotMatch(near, /크기 예외/);
  assert.doesNotMatch(advice(size(MAX_LINES)) ?? "", /크기 예외/);
  const over = advice(size(MAX_LINES + 1)) ?? "";
  assert.match(over, /다음 단계로 가기 전에 나눈다/);
  assert.match(over, /막지는 않는다.*크기 예외: <까닭>/);
  // 줄 수가 적어도 파일이 많으면 알린다.
  const files = advice(size(1, undefined, MAX_FILES + 1)) ?? "";
  assert.match(files, new RegExp(`파일 ${MAX_FILES + 1}개`));
  assert.doesNotMatch(files, /운영 코드/);
});

test("줄 수가 적어도 서버 쪽과 web 을 함께 크게 바꾸면 층을 나누라고 안내한다", () => {
  const mix = LAYER_MIX_LINES + 1;
  assert.equal(
    advice(size(mix + LAYER_MIX_LINES, { server: mix, web: LAYER_MIX_LINES })),
    null,
  );
  const mixed = advice(size(2 * mix, { server: mix, web: mix })) ?? "";
  assert.match(
    mixed,
    new RegExp(
      `서버 쪽\\(backend, hermes, connectors\\) 운영 코드 ${mix}줄과 web 운영 코드 ${mix}줄`,
    ),
  );
  assert.match(mixed, /web 연동 PR/);
  assert.match(mixed, /PR 본문에 까닭/);
  assert.doesNotMatch(mixed, /80%/);
});

function repoWith(lines: number, branch: string) {
  const dir = mkdtempSync(join(tmpdir(), "pr-size-hook-"));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd: dir, encoding: "utf8" });
  git("init", "-q", "-b", "main");
  git("config", "user.email", "test@example.com");
  git("config", "user.name", "test");
  writeFileSync(join(dir, "README.md"), "base\n");
  git("add", ".");
  git("commit", "-qm", "base");
  git("update-ref", "refs/remotes/origin/main", "HEAD");
  if (branch !== "main") git("switch", "-qc", branch);
  writeFileSync(join(dir, "app.ts"), "x\n".repeat(lines));
  git("add", ".");
  git("commit", "-qm", "change");
  return { dir, git };
}

function runHook(cwd: string, command = "git commit -m change") {
  const result = spawnSync(process.execPath, [SCRIPT], {
    input: JSON.stringify({ cwd, tool_input: { command } }),
    env: ENV,
    encoding: "utf8",
  });
  assert.equal(result.status, 0);
  return result.stdout ? JSON.parse(result.stdout).hookSpecificOutput : null;
}

test("실제 저장소에서 commit 뒤 80% 이상이면 안내를 내고 미만이거나 main 이면 내지 않는다", (t) => {
  const cases: Array<[number, string, boolean]> = [
    [WARN_AT - 1, "feature", false],
    [WARN_AT, "feature", true],
    [WARN_AT, "main", false],
  ];
  for (const [lines, branch, expected] of cases) {
    const { dir } = repoWith(lines, branch);
    t.after(() => rmSync(dir, { recursive: true, force: true }));
    const output = runHook(dir);
    assert.equal(Boolean(output), expected, `${lines}줄, ${branch}`);
    if (output) {
      assert.equal(output.hookEventName, "PostToolUse");
      assert.match(output.additionalContext, new RegExp(`${lines}줄`));
    }
  }
});

test("분리된 HEAD, commit 이 아닌 명령, 잘못된 입력에서는 조용히 끝난다", (t) => {
  const { dir, git } = repoWith(MAX_LINES + 1, "feature");
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  assert.equal(runHook(dir, "git status"), null);
  assert.match(runHook(dir).additionalContext, /크기 예외/);
  git("switch", "-q", "--detach");
  assert.equal(runHook(dir), null);
  const broken = spawnSync(process.execPath, [SCRIPT], {
    input: "not json",
    env: ENV,
    encoding: "utf8",
  });
  assert.equal(broken.status, 0);
  assert.equal(broken.stdout, "");
});

test("크기 스크립트를 읽지 못해도 오류를 내지 않고 끝난다", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "size-hook-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const hook = join(dir, "pr-size-hook.mjs");
  copyFileSync(new URL("./pr-size-hook.mjs", import.meta.url), hook);
  const { status, stdout, stderr } = spawnSync(process.execPath, [hook], {
    encoding: "utf8",
    input: JSON.stringify({ tool_input: { command: "git commit -m x" } }),
  });
  assert.deepEqual(
    { status, stdout, stderr },
    { status: 0, stdout: "", stderr: "" },
  );
});
