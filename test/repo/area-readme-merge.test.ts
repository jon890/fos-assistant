import assert from "node:assert/strict";
import { execFileSync, spawnSync } from "node:child_process";
import {
  copyFileSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test, { type TestContext } from "node:test";
import {
  REPO_ROOT,
  readFeatures,
  renderAreaIndex,
} from "../../scripts/docs/feature-docs.ts";

const AREA = "admin";
const AREA_README = "docs/features/admin/README.md";
const SCRIPT = "scripts/docs/merge-area-readmes.ts";

function startMerge(t: TestContext, ourNote: string, theirNote: string) {
  const root = mkdtempSync(join(tmpdir(), "area-readme-test-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd: root, encoding: "utf8" });
  const write = (file: string, content: string) => {
    mkdirSync(dirname(join(root, file)), { recursive: true });
    writeFileSync(join(root, file), content);
  };
  const addFeature = (id: string, note: string) => {
    write(`docs/features/admin/${id}/README.md`, `# ${id}\n\n상태: 스펙만\n`);
    write(
      AREA_README,
      renderAreaIndex(AREA, readFeatures(root)) + `\n${note}\n`,
    );
    git("add", "--", "docs");
    git("commit", "-qm", id);
  };

  git("init", "-q", "-b", "main");
  git("config", "user.name", "테스트");
  git("config", "user.email", "test@example.test");
  git("config", "core.hooksPath", ".git/hooks");
  git("config", "commit.gpgSign", "false");
  git("config", "rerere.enabled", "false");
  mkdirSync(join(root, "scripts/docs"), { recursive: true });
  for (const file of [
    SCRIPT,
    "scripts/docs/feature-docs.ts",
    "scripts/docs/feature-areas.json",
  ]) {
    copyFileSync(join(REPO_ROOT, file), join(root, file));
  }
  addFeature("base", "기존 설명");
  git("switch", "-qc", "feature");
  addFeature("new-feature", ourNote);
  git("switch", "-q", "main");
  addFeature("new-main", theirNote);
  git("switch", "-q", "feature");

  const merge = spawnSync("git", ["merge", "--no-commit", "main"], {
    cwd: root,
    encoding: "utf8",
  });
  const unmerged = () => git("diff", "--name-only", "--diff-filter=U");
  assert.equal(merge.status, 1, merge.stderr);
  assert.equal(unmerged(), `${AREA_README}\n`);

  return {
    root,
    unmerged,
    readme: () => readFileSync(join(root, AREA_README), "utf8"),
    stagedReadme: () => git("show", `:${AREA_README}`),
    resolve: () =>
      spawnSync(process.execPath, [SCRIPT], { cwd: root, encoding: "utf8" }),
  };
}

test("두 브랜치가 같은 영역에 기능을 추가하면 표에 두 기능을 넣고 한쪽에서 고친 설명도 살린다", (t) => {
  const merge = startMerge(t, "브랜치에서 고친 설명", "기존 설명");
  const resolved = merge.resolve();
  assert.equal(resolved.status, 0, resolved.stderr);
  assert.equal(merge.unmerged(), "");
  const expected =
    renderAreaIndex(AREA, readFeatures(merge.root)) +
    "\n브랜치에서 고친 설명\n";
  assert.equal(merge.readme(), expected);
  assert.equal(merge.stagedReadme(), expected);
  assert.match(expected, /\(new-feature\/README\.md\)/);
  assert.match(expected, /\(new-main\/README\.md\)/);
});

test("두 브랜치가 표 바깥의 같은 설명을 다르게 고치면 README 충돌을 남긴다", (t) => {
  const merge = startMerge(t, "브랜치에서 고친 설명", "main에서 고친 설명");
  const before = merge.readme();
  const resolved = merge.resolve();
  assert.equal(resolved.status, 1);
  assert.match(resolved.stderr, /표 밖을 Git 이 합치지 못했다/);
  assert.equal(merge.unmerged(), `${AREA_README}\n`);
  assert.equal(merge.readme(), before);
});
