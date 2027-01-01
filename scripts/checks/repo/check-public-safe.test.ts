import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  rmSync,
  symlinkSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";

function fixture(t: TestContext, content = "fixture-only-node") {
  const repo = mkdtempSync(join(tmpdir(), "public-playbook-copies-"));
  t.after(() => rmSync(repo, { recursive: true, force: true }));
  const checks = join(repo, "scripts/checks/repo");
  const site = join(repo, "playbook/example-org");
  mkdirSync(checks, { recursive: true });
  mkdirSync(site, { recursive: true });
  const script = join(checks, "check-public-safe.ts");
  copyFileSync(join(import.meta.dirname, "check-public-safe.ts"), script);
  const denylist = join(repo, "denylist.txt");
  const file = "playbook/example-org/PLAYBOOK.md";
  writeFileSync(denylist, "fixture-only-node\n");
  writeFileSync(join(repo, file), `# 요령\n${content}\n`);
  execFileSync("git", ["init", "-q"], { cwd: repo });
  execFileSync("git", ["add", "--", file], { cwd: repo });
  const config = join(repo, "private-config");
  mkdirSync(join(config, "fos-assistant"), { recursive: true });
  const local = join(config, "fos-assistant", "public-repo-denylist.txt");
  function check(override?: string, required = false) {
    const result = spawnSync(process.execPath, [script], {
      cwd: repo,
      env: {
        ...process.env,
        XDG_CONFIG_HOME: config,
        PUBLIC_REPO_DENYLIST: override,
        PUBLIC_REPO_DENYLIST_REQUIRED: required ? "1" : undefined,
      },
      encoding: "utf8",
    });
    const output = result.stdout + result.stderr;
    assert.ok(!output.includes(repo));
    assert.doesNotMatch(
      output,
      /fixture-only-node|private-config|denylist\.txt/,
    );
    return { status: result.status, output };
  }
  return { check, file, denylist, local };
}

test("공개 정보 검사는 Git에 추가한 공용 playbook 사본도 검사하고 걸린 내용은 숨긴다", (t) => {
  const { check, file, denylist } = fixture(t);
  const result = check(denylist);
  assert.equal(result.status, 1);
  assert.ok(result.output.includes(file));
});

test("로컬 설정에 연결한 목록을 읽고 환경 변수가 있으면 그 목록만 쓴다", (t) => {
  const { check, denylist, local } = fixture(t);
  symlinkSync(denylist, local);
  assert.equal(check().status, 1);
  const alternate = denylist + ".other";
  writeFileSync(alternate, "another-node\n");
  assert.equal(check(alternate).status, 0);
  assert.equal(check(denylist + ".missing").status, 2);
});

test("설정이 없으면 형태 검사로 알리고 연결이 끊겼을 때는 실패한다", (t) => {
  const { check, denylist, local } = fixture(t);
  const result = check();
  assert.equal(result.status, 0);
  assert.match(result.output, /형태 패턴만/);
  symlinkSync(denylist + ".missing", local);
  assert.equal(check().status, 2);
});

test("패턴 오류가 나면 정규식이나 경로를 출력하지 않고 검사를 중단한다", (t) => {
  const { check, local } = fixture(t);
  writeFileSync(local, "# 주석\r\nfixture-only-node[\r\n");
  assert.equal(check().status, 2);
});

test("목록이 없어도 원격 명령 형태를 잡고 명령 원문을 숨긴다", (t) => {
  const { check } = fixture(
    t,
    ["ssh", "fixture-only-node", "cat", "example"].join(" "),
  );
  const result = check();
  assert.equal(result.status, 1);
  assert.match(result.output, /운영 서버에서 명령/);
});

test("비공개 목록 필수 모드는 누락된 목록과 빈 목록을 실패로 처리한다", (t) => {
  const { check, denylist, local } = fixture(t);
  assert.equal(check(undefined, true).status, 2);
  assert.equal(check().status, 0);
  writeFileSync(local, "# 주석\n\n");
  assert.equal(check(undefined, true).status, 2);
  assert.equal(check().status, 0);
  assert.equal(check(denylist, true).status, 1);
  writeFileSync(local, "fixture-only-node\n");
  assert.equal(check(undefined, true).status, 1);
  writeFileSync(local, "another-node\n");
  assert.equal(check(undefined, true).status, 0);
  assert.equal(check(denylist + ".missing", true).status, 2);
});
