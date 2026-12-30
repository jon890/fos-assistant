// 이미 main 에 있는 지시문 변경 파일을 지키는 검사를 임시 git 저장소로 확인한다.
import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test, { type TestContext } from "node:test";

const SCRIPT = join(import.meta.dirname, "check-instruction-changes.ts");
const ROOT = "backend/core/src/main/resources/db/instructions";
const FIRST = `${ROOT}/changes/sample/1.md`;
const SECOND = `${ROOT}/changes/sample/2.md`;
const document = (contract: number, text: string) =>
  `---\nkey: sample\ncontract: ${contract}\n---\n${text}\n`;

/** main 에 변경 파일 둘이 있는 저장소의 작업 브랜치다. */
function repository(t: TestContext, root = ROOT) {
  const cwd = mkdtempSync(join(tmpdir(), "instruction-changes-"));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8" });
  const write = (path: string, text: string) => {
    mkdirSync(dirname(join(cwd, path)), { recursive: true });
    writeFileSync(join(cwd, path), text);
  };
  const commit = () => {
    git("add", "-A");
    git("commit", "-q", "-m", "change");
  };
  git("init", "-q", "-b", "main", "--template=");
  git("config", "user.email", "test@example.com");
  git("config", "user.name", "test");
  git("config", "commit.gpgsign", "false");
  git("config", "maintenance.auto", "false");
  git("config", "gc.auto", "0");
  write(`${root}/changes/sample/1.md`, document(1, "첫 글"));
  write(`${root}/changes/sample/2.md`, document(2, "둘째 글"));
  commit();
  git("checkout", "-q", "-b", "work");
  return {
    git,
    moveRoot: () => {
      mkdirSync(join(cwd, dirname(ROOT)), { recursive: true });
      git("mv", "instructions", ROOT);
    },
    write,
    commit,
    remove: (path: string) => rmSync(join(cwd, path)),
    check: (base = "main") => {
      const { status, stdout, stderr } = spawnSync(
        process.execPath,
        [SCRIPT, base],
        { cwd, encoding: "utf8" },
      );
      return { status, output: stdout + stderr };
    },
  };
}

test("main 에 있는 변경 파일을 고치거나 지우거나 옮기면 실패하고 할 일을 알린다", (t) => {
  const repo = repository(t);
  repo.write(FIRST, document(1, "고친 글"));
  repo.git("mv", SECOND, `${ROOT}/changes/sample/3.md`);
  repo.commit();
  const { status, output } = repo.check();
  assert.equal(status, 1);
  assert.match(output, /고쳤다.*새 파일로 적는다.*sample\/1\.md/);
  assert.match(output, /지웠다.*새 파일로 적는다.*sample\/2\.md/);
});

test("새 번호의 파일을 더하는 것과, 갈라진 뒤 main 에서 바뀐 것은 통과한다", (t) => {
  const repo = repository(t);
  repo.write(`${ROOT}/changes/sample/3.md`, document(3, "셋째 글"));
  repo.write(`${ROOT}/changes/other/1.md`, "새 지시문\n");
  repo.commit();
  repo.git("checkout", "-q", "main");
  repo.write(SECOND, document(2, "main 의 글"));
  repo.commit();
  repo.git("checkout", "-q", "work");
  const { status, output } = repo.check();
  assert.equal(status, 0, output);
});

test("사본의 모양 번호가 따라잡은 변경 파일은 지울 수 있고, 고치거나 앞선 번호를 지울 수는 없다", (t) => {
  const repo = repository(t);
  // 본문의 줄은 모양 번호로 읽지 않는다
  repo.write(`${ROOT}/sample.md`, document(1, "글\ncontract: 9"));
  repo.remove(FIRST);
  repo.commit();
  assert.equal(repo.check().status, 0);
  repo.remove(SECOND);
  repo.commit();
  assert.match(repo.check().output, /지웠다.*sample\/2\.md/);
  repo.write(`${ROOT}/sample.md`, document(2, "글"));
  repo.commit();
  assert.equal(repo.check().status, 0);
  repo.write(FIRST, document(1, "고친 글"));
  repo.commit();
  assert.match(repo.check().output, /고쳤다.*sample\/1\.md/);
});

test("지시문을 통째로 없애며 변경 파일을 모두 지우면 통과하고, 하나라도 남으면 실패한다", (t) => {
  const repo = repository(t);
  repo.remove(SECOND);
  repo.commit();
  assert.match(repo.check().output, /지웠다.*sample\/2\.md/);
  repo.remove(FIRST);
  repo.commit();
  const { status, output } = repo.check();
  assert.equal(status, 0, output);
});

test("기준이 비었거나 없거나 공통 조상이 없으면 통과하지 않는다", (t) => {
  const repo = repository(t);
  repo.git("checkout", "-q", "--orphan", "unrelated");
  // 같은 초에 같은 내용으로 커밋하면 main 과 같은 커밋이 된다
  repo.write("README.md", "다른 이력\n");
  repo.commit();
  for (const base of ["", "no-such-base", "main"]) {
    const { status, output } = repo.check(base);
    assert.equal(status, 1, base);
    assert.match(output, /기준을 찾지 못했다/);
  }
});

test("기준 브랜치의 지시문 폴더를 그대로 옮기면 통과하고 함께 고치거나 빠뜨리면 실패한다", (t) => {
  const repo = repository(t, "instructions");
  repo.moveRoot();
  repo.commit();
  assert.equal(repo.check().status, 0);
  repo.write(FIRST, document(1, "고친 글"));
  repo.remove(SECOND);
  repo.commit();
  const { status, output } = repo.check();
  assert.equal(status, 1);
  assert.match(output, /고쳤다.*sample\/1\.md/);
  assert.match(output, /지웠다.*sample\/2\.md/);
});
