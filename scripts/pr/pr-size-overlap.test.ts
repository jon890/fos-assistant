import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import { GRADES, renderReport, report } from "./pr-size.mjs";
import { firstToMerge, type OpenPull } from "./pr-size-overlap.ts";

// 테스트를 돌리는 PR 의 번호로 자기 PR 을 고르지 않게 한다.
delete process.env.PR_NUMBER;

/** main 하나와 PR 브랜치들을 만드는 저장소. 파일 이름마다 줄 수를 정한다. */
function repo(t: TestContext) {
  const cwd = mkdtempSync(join(tmpdir(), "pr-size-overlap-"));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd, encoding: "utf8", stdio: "pipe" }).trim();
  git("init", "-q", "-b", "main");
  git("config", "user.name", "Test");
  git("config", "user.email", "test@example.com");
  const commit = (file: string, lines: number) => {
    writeFileSync(join(cwd, file), `${file}\n`.repeat(lines));
    git("add", ".");
    git("commit", "-qm", file);
  };
  commit("README.md", 1);
  const pull = (number: number, ref: string): OpenPull => ({
    number,
    ref,
    sha: git("rev-parse", ref),
    local: true,
  });
  const find = (head: string, pulls: OpenPull[], number?: number) =>
    firstToMerge("main", head, { cwd, number, list: () => pulls });
  return { cwd, git, commit, pull, find };
}

test("다른 열린 PR 을 담았어도 PR 전체로 등급을 매기고 먼저 머지할 PR 만 알린다", (t) => {
  const { cwd, git, commit, pull } = repo(t);
  const large = GRADES.D.production + 1;
  git("switch", "-qc", "other");
  commit("other.ts", large);
  git("switch", "-qc", "ours", "main");
  commit("ours.ts", 10);
  git("merge", "-q", "--no-edit", "other");
  // main 이 그 뒤로 나아가고 우리가 합쳐도 main 의 변경은 세지 않는다.
  git("switch", "-q", "main");
  commit("main.ts", 500);
  git("switch", "-q", "ours");
  git("merge", "-q", "--no-edit", "main");
  const pulls = [pull(1, "ours"), pull(2, "other")];
  const verdict = report("main", "HEAD", cwd, () => pulls);
  assert.equal(verdict.grade, "D");
  assert.deepEqual(verdict.size, {
    production: large + 10,
    total: large + 10,
    files: 2,
  });
  assert.match(renderReport(verdict), /^먼저 머지할 PR: #2$/m);
});

test("먼저 연 PR 이 우리가 담은 뒤로 커밋을 더했어도 찾는다", (t) => {
  const { git, commit, pull, find } = repo(t);
  git("switch", "-qc", "other");
  commit("other.ts", 5);
  git("switch", "-qc", "ours", "main");
  git("merge", "-q", "--no-ff", "--no-edit", "other");
  commit("ours.ts", 5);
  git("switch", "-q", "other");
  commit("later.ts", 5);
  git("switch", "-q", "ours");
  const pulls = [pull(1, "other"), pull(2, "ours")];
  assert.deepEqual(find("ours", pulls), [1]);
  // 상대에게는 우리 커밋이 없다.
  assert.deepEqual(find("other", pulls, 1), []);
});

test("우리 위에 쌓은 PR 과 우리 PR 자신은 담은 것으로 보지 않는다", (t) => {
  const { git, commit, pull, find } = repo(t);
  git("switch", "-qc", "ours");
  commit("ours.ts", 5);
  const pushed = pull(1, "ours");
  git("switch", "-qc", "stacked");
  commit("stacked.ts", 5);
  git("switch", "-q", "ours");
  const pulls = [pushed, pull(2, "stacked")];
  assert.deepEqual(find("HEAD", pulls), []);
  // push 하지 않은 커밋이 있어 열린 PR 의 커밋보다 앞서도 같다.
  commit("local.ts", 5);
  assert.deepEqual(find("HEAD", pulls), []);
  assert.deepEqual(find("stacked", pulls, 2), [1]);
});

test("같은 PR 위에 나란히 쌓은 형제 PR 은 담은 PR 로 적지 않는다", (t) => {
  const { git, commit, pull, find } = repo(t);
  git("switch", "-qc", "below");
  commit("below.ts", 5);
  git("switch", "-qc", "sibling");
  commit("sibling.ts", 5);
  git("switch", "-qc", "stacked", "below");
  commit("stacked.ts", 5);
  git("switch", "-qc", "merged", "main");
  git("merge", "-q", "--no-ff", "--no-edit", "below");
  const check = (head: string, number: number) => {
    const pulls = [pull(1, "below"), pull(2, "sibling"), pull(number, head)];
    assert.deepEqual(find(head, pulls, number), [1], head);
  };
  check("stacked", 3);
  check("merged", 3);
  // 아래 PR 이 그 뒤로 커밋을 더해도 같다.
  git("switch", "-q", "below");
  commit("later.ts", 5);
  check("stacked", 3);
  check("merged", 3);
});

test("세 단으로 쌓으면 맨 아래 PR 에 커밋이 더해져도 담은 PR 을 모두 적는다", (t) => {
  const { git, commit, pull, find } = repo(t);
  git("switch", "-qc", "bottom");
  commit("bottom.ts", 5);
  git("switch", "-qc", "middle");
  commit("middle.ts", 5);
  git("switch", "-qc", "top");
  commit("top.ts", 5);
  git("switch", "-q", "bottom");
  commit("later.ts", 5);
  const pulls = [pull(1, "bottom"), pull(2, "middle"), pull(3, "top")];
  assert.deepEqual(find("top", pulls, 3), [1, 2]);
});

test("CI 가 기준 브랜치에 합친 커밋에서도 PR 의 커밋을 자기 것으로 안다", (t) => {
  const { git, commit, pull, find } = repo(t);
  git("switch", "-qc", "ours");
  commit("ours.ts", 5);
  git("switch", "-qc", "stacked");
  commit("stacked.ts", 5);
  git("switch", "-q", "--detach", "main");
  git("merge", "-q", "--no-ff", "--no-edit", "ours");
  const pulls = [pull(1, "ours"), pull(2, "stacked")];
  assert.deepEqual(find("HEAD", pulls, 1), []);
});

test("열린 PR 이나 그 커밋을 읽지 못해도 멈추지 않는다", (t) => {
  const { cwd, git, commit } = repo(t);
  const logged = t.mock.method(console, "error", () => {});
  git("switch", "-qc", "ours");
  commit("ours.ts", 1);
  const lists = [
    () => {
      throw new Error("조회 실패");
    },
    () => [{ number: 2, ref: "x", sha: "a".repeat(40), local: true }],
  ];
  for (const list of lists)
    assert.deepEqual(firstToMerge("main", "HEAD", { cwd, list }), []);
  assert.equal(logged.mock.callCount(), lists.length);
});
