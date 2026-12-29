import assert from "node:assert/strict";
import { mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import {
  git,
  nearestSpot,
  parseDiff,
  readDiff,
  renderDiff,
  splitFiles,
  reviewRange,
} from "./review-range.ts";

const lines = (count: number, edit: Record<number, string> = {}) =>
  Array.from({ length: count }, (_, i) => edit[i + 1] ?? `줄 ${i + 1}`).join(
    "\n",
  ) + "\n";

function repository(t: TestContext) {
  const cwd = mkdtempSync(join(tmpdir(), "review-range-"));
  t.after(() => rmSync(cwd, { recursive: true, force: true }));
  git(cwd, ["init", "-q", "-b", "main"]);
  git(cwd, ["config", "user.email", "test@example.com"]);
  git(cwd, ["config", "user.name", "test"]);
  git(cwd, ["config", "commit.gpgsign", "false"]);
  const commit = (files: Record<string, string>) => {
    for (const [name, text] of Object.entries(files))
      writeFileSync(join(cwd, name), text);
    git(cwd, ["add", "-A"]);
    git(cwd, ["commit", "-q", "-m", "변경"]);
    return git(cwd, ["rev-parse", "HEAD"]).trim();
  };
  const paths = (base: string, head: string, last: string | null) => {
    const { from, mode } = reviewRange(cwd, base, head, last);
    return { mode, files: readDiff(cwd, from, head).map(({ path }) => path) };
  };
  return { cwd, commit, paths };
}

test("첫 리뷰는 main 에서 갈라진 뒤의 PR 변경 전체를 본다", (t) => {
  const { cwd, commit, paths } = repository(t);
  commit({ "a.txt": "1\n" });
  git(cwd, ["switch", "-q", "-c", "pr"]);
  const head = commit({ "b.txt": "1\n" });
  git(cwd, ["switch", "-q", "main"]);
  const base = commit({ "main.txt": "1\n" });
  assert.deepEqual(paths(base, head, null), {
    mode: "full",
    files: ["b.txt"],
  });
});

test("다시 리뷰할 때 main 을 합쳐 들어온 변경은 빼고 작성자가 고친 파일만 본다", (t) => {
  const { cwd, commit, paths } = repository(t);
  commit({ "a.txt": "1\n" });
  git(cwd, ["switch", "-q", "-c", "pr"]);
  const last = commit({ "b.txt": "1\n" });
  git(cwd, ["switch", "-q", "main"]);
  const base = commit({ "main.txt": "1\n" });
  git(cwd, ["switch", "-q", "pr"]);
  git(cwd, ["merge", "-q", "--no-edit", "main"]);
  const merged = git(cwd, ["rev-parse", "HEAD"]).trim();
  assert.deepEqual(
    paths(base, merged, last),
    { mode: "incremental", files: [] },
    "main 만 합친 push 는 볼 변경이 없다",
  );
  const head = commit({ "c.txt": "1\n" });
  assert.deepEqual(paths(base, head, last).files, ["c.txt"]);
});

test("main 과 충돌한 곳을 푼 줄은 다시 리뷰한다", (t) => {
  const { cwd, commit, paths } = repository(t);
  commit({ "a.txt": "처음\n" });
  git(cwd, ["switch", "-q", "-c", "pr"]);
  const last = commit({ "a.txt": "PR\n" });
  git(cwd, ["switch", "-q", "main"]);
  const base = commit({ "a.txt": "main\n" });
  git(cwd, ["switch", "-q", "pr"]);
  git(cwd, ["merge", "main"], [0, 1]);
  const head = commit({ "a.txt": "둘을 합침\n" });
  assert.deepEqual(paths(base, head, last).files, ["a.txt"]);
});

test("지난 리뷰 커밋이 사라졌으면 전체를 다시 본다", (t) => {
  const { cwd, commit, paths } = repository(t);
  const base = commit({ "a.txt": "1\n" });
  git(cwd, ["switch", "-q", "-c", "pr"]);
  const head = commit({ "b.txt": "1\n" });
  assert.equal(paths(base, head, "f".repeat(40)).mode, "full");
});

test("diff 의 줄마다 새 파일의 줄 번호를 붙이고 생성물은 이름만 알린다", (t) => {
  const { cwd, commit } = repository(t);
  const base = commit({ "a b.txt": lines(20), "pnpm-lock.yaml": "1\n" });
  const head = commit({
    "a b.txt": lines(20, { 10: "--- 머리처럼 보이는 줄" }),
    "pnpm-lock.yaml": "2\n",
  });
  const rendered = renderDiff(readDiff(cwd, base, head));
  assert.equal(rendered.count, 1);
  assert.match(rendered.diff, /^=== a b\.txt$/m);
  assert.match(rendered.diff, /^ {4}10 \+--- 머리처럼 보이는 줄$/m);
  assert.match(rendered.diff, /^ {6} -줄 10$/m);
  assert.match(rendered.diff, /^ {4}13 {2}줄 13$/m);
  assert.doesNotMatch(rendered.diff, /pnpm-lock/);
  assert.match(rendered.index, /pnpm-lock\.yaml: 도구가 만든/);
});

test("PR 이 .gitattributes 로 글 파일을 이진 파일이라고 적어도 바뀐 내용을 리뷰한다", (t) => {
  const { cwd, commit } = repository(t);
  const names = ["diff.ts", "binary.ts", "driver.ts"];
  const all = (text: string) =>
    Object.fromEntries(names.map((name) => [name, text]));
  const base = commit(all("옛 줄\n"));
  const head = commit({
    ...all("숨기려는 줄\n"),
    ".gitattributes":
      "diff.ts -diff\nbinary.ts binary\ndriver.ts diff=hidden\n",
  });
  git(cwd, ["config", "diff.hidden.binary", "true"]);
  const files = readDiff(cwd, base, head);
  for (const name of names) {
    const file = files.find(({ path }) => path === name);
    assert.match(renderDiff([file!]).diff, /\+숨기려는 줄/, name);
  }
});

test("이미지 같은 이진 파일은 PR 이 글이라고 적어도 내용 없이 이름만 알린다", (t) => {
  const { cwd, commit } = repository(t);
  const base = commit({ "a.txt": "1\n" });
  const head = commit({
    "a.png": "\x89PNG\0" + "그림\n".repeat(1000),
    ".gitattributes": "*.png diff\n",
  });
  const image = readDiff(cwd, base, head).find(({ path }) => path === "a.png");
  assert.deepEqual(image, { path: "a.png", hunks: [] });
});

test("PR 이 .gitmodules 에 ignore = all 을 적어도 서브모듈이 가리키는 커밋의 변경을 리뷰한다", (t) => {
  const { cwd, commit } = repository(t);
  commit({
    ".gitmodules":
      '[submodule "sub"]\n\tpath = sub\n\turl = ./sub\n\tignore = all\n',
  });
  const point = (sha: string) => {
    git(cwd, ["update-index", "--add", "--cacheinfo", `160000,${sha},sub`]);
    git(cwd, ["commit", "-q", "-m", "서브모듈"]);
    return git(cwd, ["rev-parse", "HEAD"]).trim();
  };
  const base = point("a".repeat(40));
  const head = point("b".repeat(40));
  const { diff } = renderDiff(readDiff(cwd, base, head));
  assert.match(diff, /^=== sub$/m);
  assert.match(diff, /\+Subproject commit b{40}/);
});

test("모든 파일이 순서대로 정확히 한 부분에 들어가고, 크기를 넘는 파일은 혼자 한 부분이 된다", () => {
  const file = (path: string, size: number) => ({
    path,
    hunks: [[{ kind: "+" as const, old: 0, now: 1, text: "x".repeat(size) }]],
  });
  const paths = (parts: { path: string }[][]) =>
    parts.map((files) => files.map(({ path }) => path));
  const sizes = [10, 900, 10, 200, 200, 200, 10, 5000, 10, 0];
  const files = sizes.map((size, index) => file(`${index}.ts`, size));
  const parts = splitFiles([...files, file("pnpm-lock.yaml", 9000)], 600);
  assert.deepEqual(
    paths(parts).flat(),
    files.map(({ path }) => path),
  );
  for (const part of parts)
    assert.ok(
      part.length === 1 || Buffer.byteLength(renderDiff(part).diff) <= 600,
    );
  assert.ok(paths(parts).some((part) => part.join() === "1.ts"));
  assert.ok(paths(parts).some((part) => part.join() === "7.ts"));
  assert.deepEqual(paths(splitFiles(files, 1e6)), [
    files.map(({ path }) => path),
  ]);
});

test("이름만 바뀐 파일과 지운 파일의 경로를 읽는다", (t) => {
  const { cwd, commit } = repository(t);
  const base = commit({ "old.txt": lines(20), "gone.txt": "1\n" });
  git(cwd, ["mv", "old.txt", "new.txt"]);
  git(cwd, ["rm", "-q", "gone.txt"]);
  git(cwd, ["commit", "-q", "-m", "옮김"]);
  const files = readDiff(cwd, base, "HEAD");
  assert.deepEqual(files.map(({ path }) => path).toSorted(), [
    "gone.txt",
    "new.txt",
  ]);
  assert.deepEqual(nearestSpot(files, "gone.txt", 1), {
    path: "gone.txt",
    side: "LEFT",
    line: 1,
  });
});

test("지적은 PR diff 에 보이는 가장 가까운 줄에 단다", () => {
  const files = parseDiff(
    [
      "diff --git a/web/src/a.ts b/web/src/a.ts",
      "--- a/web/src/a.ts",
      "+++ b/web/src/a.ts",
      "@@ -10,2 +10,3 @@",
      " 문맥",
      "+더한 줄",
      " 문맥",
      "diff --git a/backend/b.java b/backend/b.java",
      "--- a/backend/b.java",
      "+++ b/backend/b.java",
      "@@ -1 +1 @@",
      "-옛 줄",
      "+새 줄",
      "",
    ].join("\n"),
  );
  const at = (path: string, line: number | null) => {
    const spot = nearestSpot(files, path, line);
    return spot && `${spot.path}:${spot.line}`;
  };
  assert.equal(at("web/src/a.ts", 12), "web/src/a.ts:12");
  assert.equal(at("web/src/a.ts", 90), "web/src/a.ts:12");
  assert.equal(at("web/src/a.ts", null), "web/src/a.ts:11");
  assert.equal(at("web/src/other.ts", 3), "web/src/a.ts:11");
  assert.equal(at("backend/c.java", 3), "backend/b.java:1");
  assert.equal(nearestSpot([], "a", 1), null);
});
