import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import {
  existsSync,
  mkdirSync,
  mkdtempSync,
  readdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";
import {
  GATEWAY_INPUT_PATHS,
  MIGRATION_SOURCES,
  browserImageInputs,
  checkConnectorBundle,
  copyMigrations,
  gatewayInputs,
  releaseJson,
} from "./release-bundle.ts";

const ROOT = fileURLToPath(new URL("../../", import.meta.url));
const DIGEST = `sha256:${"a".repeat(64)}`;

function temp(t: test.TestContext) {
  const dir = mkdtempSync(join(tmpdir(), "release-bundle-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  return dir;
}

function gitRepo(t: test.TestContext) {
  const dir = temp(t);
  const git = (...args: string[]) =>
    execFileSync("git", args, { cwd: dir, encoding: "utf8" }).trim();
  git("init", "-q");
  git("config", "user.email", "test@example.invalid");
  git("config", "user.name", "test");
  const commit = (file: string, text: string) => {
    mkdirSync(join(dir, file, ".."), { recursive: true });
    writeFileSync(join(dir, file), text);
    git("add", "-A");
    git("commit", "-q", "-m", file);
    return git("rev-parse", "HEAD");
  };
  return { dir, commit };
}

test("gateway 입력은 Hermes 가 읽는 경로가 바뀔 때만 달라지고, 없는 경로는 건너뛴다", (t) => {
  const { dir, commit } = gitRepo(t);
  commit("hermes/plugins/fos-ctx/__init__.py", "a\n");
  const first = commit(
    "backend/core/src/main/java/com/bifos/assistant/mcp/A.java",
    "a\n",
  );
  const value = gatewayInputs(dir, first);
  assert.equal(value.split(";").length, 2);
  assert.match(
    value,
    /^hermes\/plugins=[0-9a-f]{40};backend\/core\/src\/main\/java\/com\/bifos\/assistant\/mcp=[0-9a-f]{40}$/,
  );

  // 목록 밖의 파일과 그 밖의 backend 코드는 gateway 입력이 아니다.
  const docs = commit("notes/a.txt", "a\n");
  const other = commit(
    "backend/core/src/main/java/com/bifos/assistant/chat/B.java",
    "b\n",
  );
  assert.equal(gatewayInputs(dir, docs), value);
  assert.equal(gatewayInputs(dir, other), value);

  for (const file of [
    "connectors/career/plugin/a.ts",
    "connectors/gmail/a.ts",
    "hermes/plugins/fos-ctx/__init__.py",
  ]) {
    const before = gatewayInputs(
      dir,
      execFileSync("git", ["rev-parse", "HEAD"], {
        cwd: dir,
        encoding: "utf8",
      }).trim(),
    );
    const after = commit(file, "changed\n");
    assert.notEqual(gatewayInputs(dir, after), before, file);
  }
  assert.throws(() => gatewayInputs(dir, "HEAD"), /40자리/);
});

test("지금 저장소에는 gateway 입력 경로가 모두 있다", () => {
  for (const entry of [
    "hermes/plugins",
    "connectors",
    "backend/core/src/main/java/com/bifos/assistant/mcp",
  ]) {
    assert.ok(GATEWAY_INPUT_PATHS.includes(entry), entry);
    assert.ok(existsSync(join(ROOT, entry)), entry);
  }
});

test("release.json 은 정한 다섯 키만 내고 commit, digest, 브라우저 이미지 입력의 모양을 확인한다", () => {
  const release = {
    commit: "b".repeat(40),
    backend_digest: DIGEST,
    web_digest: DIGEST,
    gateway_inputs: "hermes/plugins=c",
    browser_image_inputs: `browser-image=${"d".repeat(40)}`,
  };
  const text = releaseJson({ ...release, extra: "x" } as typeof release);
  assert.deepEqual(Object.keys(JSON.parse(text)), [
    "commit",
    "backend_digest",
    "web_digest",
    "gateway_inputs",
    "browser_image_inputs",
  ]);
  assert.deepEqual(JSON.parse(text), release);
  assert.ok(text.endsWith("}\n"));
  assert.throws(
    () => releaseJson({ ...release, commit: "b".repeat(7) }),
    /commit/,
  );
  assert.throws(
    () => releaseJson({ ...release, web_digest: "a".repeat(64) }),
    /web_digest/,
  );
  assert.throws(
    () => releaseJson({ ...release, gateway_inputs: "" }),
    /gateway_inputs/,
  );
  for (const value of [
    "",
    "browser-image=abc",
    `connectors=${"d".repeat(40)}`,
  ]) {
    assert.throws(
      () => releaseJson({ ...release, browser_image_inputs: value }),
      /browser_image_inputs/,
      value,
    );
  }
});

test("브라우저 이미지 입력은 browser-image 아래가 바뀔 때만 달라지고, 경로가 없으면 실패한다", (t) => {
  const { dir, commit } = gitRepo(t);
  const missing = commit("notes/a.txt", "a\n");
  assert.throws(() => browserImageInputs(dir, missing), /browser-image/);

  const first = commit("browser-image/Dockerfile", "a\n");
  const value = browserImageInputs(dir, first);
  assert.match(value, /^browser-image=[0-9a-f]{40}$/);

  const other = commit("backend/a.txt", "b\n");
  assert.equal(browserImageInputs(dir, other), value);

  const changed = commit("browser-image/service/a.ts", "c\n");
  assert.notEqual(browserImageInputs(dir, changed), value);
});

test("migration 은 sql/ 와 java/ 에 원본 파일 이름과 내용 그대로 들어간다", (t) => {
  const out = temp(t);
  copyMigrations(ROOT, out);
  for (const [kind, source] of Object.entries(MIGRATION_SOURCES)) {
    const names = readdirSync(join(ROOT, source)).sort();
    assert.deepEqual(
      readdirSync(join(out, "migrations", kind)).sort(),
      names,
      kind,
    );
    for (const name of names) {
      assert.deepEqual(
        readFileSync(join(out, "migrations", kind, name)),
        readFileSync(join(ROOT, source, name)),
        name,
      );
    }
  }
  assert.ok(
    readdirSync(join(out, "migrations", "sql")).every((name) =>
      name.endsWith(".sql"),
    ),
  );
  assert.ok(
    readdirSync(join(out, "migrations", "java")).every((name) =>
      name.endsWith(".java"),
    ),
  );
});

test("커넥터 묶음은 같은 commit 으로 만든 것만 받는다", (t) => {
  const out = temp(t);
  const commit = "d".repeat(40);
  assert.throws(() => checkConnectorBundle(out, commit), /먼저 꺼낸다/);
  mkdirSync(join(out, "bundle"));
  writeFileSync(
    join(out, "bundle", "manifest.json"),
    JSON.stringify({ source_commit: "e".repeat(40) }),
  );
  assert.throws(() => checkConnectorBundle(out, commit), /다르다/);
  writeFileSync(
    join(out, "bundle", "manifest.json"),
    JSON.stringify({ source_commit: commit }),
  );
  checkConnectorBundle(out, commit);
});
