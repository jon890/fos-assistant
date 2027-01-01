import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { mkdirSync, mkdtempSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test, type TestContext } from "node:test";

import "../shared/test-slot.ts";
import { upTouchesBackend } from "./backend-jar.ts";
import { contentHash } from "./content-hash.ts";
import { ensureWebImage, webBuild, webComposeEnv } from "./web-build.ts";

function repo(t: TestContext) {
  const dir = mkdtempSync(join(tmpdir(), "web-build-source-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd: dir, encoding: "utf8" }).trim();
  git("init", "-q");
  git("config", "user.email", "test@example.invalid");
  git("config", "user.name", "test");
  for (const path of ["web", "contracts"]) {
    mkdirSync(join(dir, path));
    writeFileSync(join(dir, path, "source.txt"), "same");
  }
  writeFileSync(join(dir, ".gitignore"), "ignored\n");
  git("add", "-A");
  git("commit", "-qm", "initial");
  return { dir, git, value: () => webBuild(dir) };
}

test("내용이 같은 서로 다른 커밋과 옛 웹 이미지를 구분하고 같은 원본은 다시 쓴다", (t) => {
  const { dir, git, value } = repo(t);
  const first = value();
  const content = contentHash(["web", "contracts"], dir);
  assert.equal(first.sourceCommit, git("rev-parse", "HEAD"));
  assert.equal(first.sourceTag, `${content}-${first.sourceCommit}`);
  assert.deepEqual(value(), first);
  git("commit", "-q", "--allow-empty", "-m", "another commit");
  const next = value();
  assert.equal(contentHash(["web", "contracts"], dir), content);
  assert.notEqual(first.sourceCommit, next.sourceCommit);
  assert.notEqual(first.sourceTag, next.sourceTag);
});

test("커밋하지 않은 변경은 빈 원본을 쓰고 바뀐 내용의 이미지를 만들어야 한다", (t) => {
  const { dir, git, value } = repo(t);
  const clean = value();
  writeFileSync(join(dir, "ignored"), "ignored");
  assert.deepEqual(value(), clean);
  writeFileSync(join(dir, "web/source.txt"), "changed");
  const dirty = value();
  assert.equal(dirty.sourceCommit, "");
  assert.match(dirty.sourceTag, /-unknown$/);
  assert.notEqual(dirty.sourceTag, clean.sourceTag);
  git("add", "web/source.txt");
  assert.deepEqual(value(), dirty);
  writeFileSync(join(dir, "web/new.txt"), "another change");
  assert.notEqual(value().sourceTag, dirty.sourceTag);
  rmSync(join(dir, "web/new.txt"));
  git("restore", "--staged", "--worktree", "web/source.txt");
  assert.deepEqual(value(), clean);
  // 웹 밖에 생긴 변경도 저장소 전체의 커밋으로 나타낼 수는 없다.
  writeFileSync(join(dir, "new"), "new");
  const outside = value();
  assert.equal(outside.sourceCommit, "");
  assert.notEqual(outside.sourceTag, clean.sourceTag);
  assert.notEqual(outside.sourceTag, dirty.sourceTag);
  rmSync(join(dir, "new"));
  assert.deepEqual(value(), clean);
});

const clean = {
  sourceTag: "content-" + "a".repeat(40),
  sourceCommit: "a".repeat(40),
};
const unknown = { sourceTag: "content-unknown", sourceCommit: "" };

test("Compose 은 셸의 오래된 태그와 커밋을 이번 빌드 값보다 먼저 쓰지 않는다", () => {
  const env = { WEB_TAG: "old", WEB_SOURCE_COMMIT: "wrong", OTHER: "keep" };
  assert.deepEqual(webComposeEnv(clean, "pending", env), {
    WEB_TAG: "pending",
    WEB_SOURCE_COMMIT: clean.sourceCommit,
    OTHER: "keep",
  });
  assert.deepEqual(webComposeEnv(unknown, undefined, env), {
    WEB_TAG: unknown.sourceTag,
    WEB_SOURCE_COMMIT: "",
    OTHER: "keep",
  });
  assert.equal(env.WEB_TAG, "old");
});

function imageBuild(current = clean, cached = false) {
  const events: string[] = [];
  let built = false;
  const steps = {
    exists: (image: string) => (events.push(`exists ${image}`), cached),
    current: () => (events.push("current"), built ? current : clean),
    build: (tag: string, plan: typeof clean) => {
      assert.deepEqual(plan, clean);
      assert.match(tag, /^pending-/);
      events.push(`build ${tag}`);
      built = true;
    },
    promote: (from: string, to: string) =>
      void events.push(`promote ${from} ${to}`),
    discard: (image: string) => void events.push(`discard ${image}`),
  };
  return { steps, events };
}

test("이번 웹 이미지가 이미 있으면 빌드를 건너뛴다", () => {
  const { steps, events } = imageBuild(clean, true);
  ensureWebImage(clean, steps);
  assert.deepEqual(events, [`exists fos-local-web:${clean.sourceTag}`]);
});

test("원본이 그대로인 웹 빌드만 다시 쓸 태그로 옮긴 뒤 임시 이름을 지운다", () => {
  const { steps, events } = imageBuild();
  ensureWebImage(clean, steps);
  const tag = events[2].slice("build ".length);
  assert.deepEqual(events, [
    `exists fos-local-web:${clean.sourceTag}`,
    "current",
    `build ${tag}`,
    "current",
    `promote fos-local-web:${tag} fos-local-web:${clean.sourceTag}`,
    `discard fos-local-web:${tag}`,
  ]);
});

test("원본이 바뀌거나 빌드가 실패하면 다시 쓸 이미지 태그를 남기지 않는다", () => {
  for (const failure of ["before", "after", "build"] as const) {
    const { steps, events } = imageBuild(failure === "after" ? unknown : clean);
    if (failure === "before") steps.current = () => unknown;
    if (failure === "build")
      steps.build = () => {
        throw new Error("broken");
      };
    assert.throws(
      () => ensureWebImage(clean, steps),
      failure === "build" ? /broken/ : /원본/,
    );
    assert.ok(!events.some((event) => event.startsWith("promote")));
    assert.equal(
      events.some((event) =>
        event.startsWith("discard fos-local-web:pending-"),
      ),
      failure !== "before",
    );
  }
});

test("웹만 의존 서비스 없이 띄우면 backend 실행 묶음을 준비하지 않는다", () => {
  assert.equal(upTouchesBackend(["web"], true), false);
  assert.equal(upTouchesBackend(["web"], false), true);
  assert.equal(upTouchesBackend(["backend"], true), true);
  assert.equal(upTouchesBackend(["web", "backend"], true), true);
  assert.equal(upTouchesBackend(["hermes"]), false);
  assert.equal(upTouchesBackend([]), true);
});
