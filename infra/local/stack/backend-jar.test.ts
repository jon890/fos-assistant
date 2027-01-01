import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import {
  mkdirSync,
  mkdtempSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test, type TestContext } from "node:test";

import "../shared/test-slot.ts";
import { backendJarBuild, backendJarGradle } from "./backend-jar.ts";

function repo(t: TestContext) {
  const dir = mkdtempSync(join(tmpdir(), "backend-jar-source-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd: dir, encoding: "utf8" }).trim();
  git("init", "-q");
  git("config", "user.email", "test@example.invalid");
  git("config", "user.name", "test");
  writeFileSync(join(dir, "source"), "code");
  writeFileSync(join(dir, ".gitignore"), "ignored\n");
  git("add", "-A");
  git("commit", "-qm", "initial");
  return { dir, git, value: () => backendJarBuild("content", dir) };
}

test("내용이 같은 다른 커밋을 빌드해도 커밋 값과 jar 이름이 함께 바뀐다", (t) => {
  const { git, value } = repo(t);
  const first = value();
  assert.equal(first.sourceCommit, git("rev-parse", "HEAD"));
  assert.notEqual(first.sourceTag, "content"); // 앞서 커밋 값 없이 만든 jar 를 쓰지 않는다
  assert.deepEqual(value(), first);
  git("commit", "-q", "--allow-empty", "-m", "different commit");
  const second = value();
  assert.equal(second.sourceCommit, git("rev-parse", "HEAD"));
  assert.notEqual(second.sourceTag, first.sourceTag);
});

test("추적 변경과 새 파일이 있으면 커밋 값을 비우고, 정리하면 커밋한 빌드로 돌아온다", (t) => {
  const { dir, git, value } = repo(t);
  const clean = value();
  writeFileSync(join(dir, "ignored"), "ignored");
  assert.deepEqual(value(), clean);
  writeFileSync(join(dir, "source"), "changed");
  const dirty = value();
  assert.equal(dirty.sourceCommit, "");
  assert.notEqual(dirty.sourceTag, clean.sourceTag);
  git("add", "source");
  assert.deepEqual(value(), dirty);
  git("restore", "--staged", "--worktree", "source");
  assert.deepEqual(value(), clean);
  writeFileSync(join(dir, "new"), "new");
  assert.deepEqual(value(), dirty);
  rmSync(join(dir, "new"));
  assert.deepEqual(value(), clean);
});

test("Gradle 에 커밋 원본을 명시해 전역 값이나 환경 변수로 바뀌지 않게 한다", (t) => {
  const dir = mkdtempSync(join(tmpdir(), "backend-jar-java-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const tools = readFileSync(
    new URL("../../../.tool-versions", import.meta.url),
    "utf8",
  );
  const major = /^java \D*(\d+)/m.exec(tools)?.[1];
  assert.ok(major);
  mkdirSync(join(dir, "bin"), { recursive: true });
  writeFileSync(join(dir, "bin/javac"), "");
  writeFileSync(join(dir, "release"), `JAVA_VERSION="${major}.0.1"\n`);
  const search = {
    env: {
      PATH: "",
      JAVA_HOME: dir,
      ORG_GRADLE_PROJECT_sourceCommit: "f".repeat(40),
    },
    homeDir: dir,
    systemDirs: [],
  };
  for (const sourceCommit of ["a".repeat(40), ""]) {
    const gradle = backendJarGradle(sourceCommit, search);
    assert.deepEqual(gradle.args, [
      `-Dorg.gradle.java.home=${dir}`,
      "--quiet",
      ":app:bootJar",
      `-PsourceCommit=${sourceCommit}`,
    ]);
  }
});
