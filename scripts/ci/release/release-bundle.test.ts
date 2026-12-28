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
  TOOLSET_GROUPS,
  checkConnectorBundle,
  connectorRuntime,
  copyMigrations,
  gatewayInputs,
  hermesContract,
  hermesToolsets,
  releaseJson,
} from "./release-bundle.ts";

const ROOT = fileURLToPath(new URL("../../../", import.meta.url));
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
    "connectors/career/a.ts",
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

test("plugin 의 테스트만 바뀌면 gateway 입력이 그대로이고, 테스트가 없으면 git 의 tree id 와 같다", (t) => {
  const { dir, commit } = gitRepo(t);
  const plain = commit("hermes/plugins/fos-ctx/__init__.py", "a\n");
  const tree = execFileSync("git", ["rev-parse", `${plain}:hermes/plugins`], {
    cwd: dir,
    encoding: "utf8",
  }).trim();
  const value = gatewayInputs(dir, plain);
  assert.equal(value, `hermes/plugins=${tree}`);

  for (const [file, text] of [
    ["hermes/plugins/fos-ctx/tests/test_a.py", "a\n"],
    ["hermes/plugins/fos-ctx/tests/test_a.py", "b\n"],
    ["hermes/plugins/fos-ctx/tests/fixtures/한글 이름.json", "{}\n"],
    ["hermes/plugins/only-tests/tests/test_b.py", "a\n"],
  ] as const)
    assert.equal(gatewayInputs(dir, commit(file, text)), value, file);

  // plugin 바로 아래의 tests/ 만 뺀다. 제품 코드는 어느 깊이든 값을 바꾼다.
  let before = value;
  for (const file of [
    "hermes/plugins/fos-ctx/nested/tests/data.py",
    "hermes/plugins/fos-ctx/hooks.py",
    "hermes/plugins/tests/__init__.py",
  ]) {
    const after = gatewayInputs(dir, commit(file, "a\n"));
    assert.notEqual(after, before, file);
    before = after;
  }
});

test("플러그인 문서만 바뀌면 gateway 입력이 그대로이고, 플러그인 코드가 바뀌면 달라진다", (t) => {
  const { dir, commit } = gitRepo(t);
  commit("connectors/core/bundle/package.ts", "a\n");
  const value = gatewayInputs(dir, commit("connectors/gmail/a.ts", "a\n"));

  // 바뀐 점 조각, 여러 플러그인에 걸친 결정, 플러그인마다의 결정은 설치 묶음에 들어가지 않는다.
  for (const [file, text] of [
    ["connectors/changes/gmail/search.minor.md", "- 고쳤어요\n"],
    ["connectors/docs/adr/INDEX.md", "a\n"],
    ["connectors/docs/adr/INDEX.md", "b\n"],
    ["connectors/gmail/docs/adr/INDEX.md", "a\n"],
    ["connectors/only-docs/docs/adr/INDEX.md", "a\n"],
  ] as const)
    assert.equal(gatewayInputs(dir, commit(file, text)), value, file);

  // 더 깊은 docs/ 는 제품 파일일 수 있어 빼지 않는다.
  let before = value;
  for (const file of [
    "connectors/core/bundle/package.ts",
    "connectors/gmail/a.ts",
    "connectors/gmail/skills/docs/SKILL.md",
  ]) {
    const after = gatewayInputs(dir, commit(file, "changed\n"));
    assert.notEqual(after, before, file);
    before = after;
  }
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

test("release.json 은 정한 아홉 키만 내고 commit, digest, 브라우저 이미지 입력, 버전의 모양을 확인한다", () => {
  const release = {
    commit: "b".repeat(40),
    backend_digest: DIGEST,
    web_digest: DIGEST,
    gateway_inputs: "hermes/plugins=c",
    browser_image_inputs: `browser=${"d".repeat(40)}`,
    connector_runtime: {
      gmail: { command: "bun", operator_env: [] },
      career: { command: "bun", operator_env: ["B_URL", "A_URL"] },
    },
    hermes_version: "v1.0.8",
    provider_plugin_commit: "e".repeat(40),
    hermes_toolsets: {
      sandboxed: ["terminal", "file"],
      unattended_blocked: [],
    },
  };
  const text = releaseJson({ ...release, extra: "x" } as typeof release);
  const parsed = JSON.parse(text);
  assert.deepEqual(Object.keys(parsed), [
    "commit",
    "backend_digest",
    "web_digest",
    "gateway_inputs",
    "browser_image_inputs",
    "connector_runtime",
    "hermes_version",
    "provider_plugin_commit",
    "hermes_toolsets",
  ]);
  // 운영 저장소가 비교하는 목록과 커넥터 id 는 이름순으로 낸다.
  assert.deepEqual(parsed.connector_runtime, {
    career: { command: "bun", operator_env: ["A_URL", "B_URL"] },
    gmail: { command: "bun", operator_env: [] },
  });
  assert.deepEqual(Object.keys(parsed.connector_runtime), ["career", "gmail"]);
  assert.deepEqual(parsed.hermes_toolsets, {
    sandboxed: ["file", "terminal"],
    unattended_blocked: [],
  });
  assert.equal(parsed.hermes_version, "v1.0.8");
  assert.equal(parsed.provider_plugin_commit, "e".repeat(40));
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
  for (const value of ["", "browser=abc", `connectors=${"d".repeat(40)}`]) {
    assert.throws(
      () => releaseJson({ ...release, browser_image_inputs: value }),
      /browser_image_inputs/,
      value,
    );
  }
  for (const value of ["", "0.23.5", "v0.23", "main"])
    assert.throws(
      () => releaseJson({ ...release, hermes_version: value }),
      /hermes_version/,
      value,
    );
  assert.throws(
    () => releaseJson({ ...release, provider_plugin_commit: "E".repeat(40) }),
    /provider_plugin_commit/,
  );
  assert.throws(
    () => releaseJson({ ...release, connector_runtime: {} }),
    /connector_runtime/,
  );
  assert.throws(
    () =>
      releaseJson({
        ...release,
        connector_runtime: { gmail: { command: "bun" } },
      } as unknown as typeof release),
    /connector_runtime\.gmail/,
  );
  assert.throws(
    () =>
      releaseJson({
        ...release,
        hermes_toolsets: {
          sandboxed: ["file", "file"],
          unattended_blocked: [],
        },
      }),
    /두 번/,
  );
  assert.throws(
    () =>
      releaseJson({
        ...release,
        hermes_toolsets: { sandboxed: ["file"] },
      } as unknown as typeof release),
    /hermes_toolsets/,
  );
});

test("커넥터 실행 정보는 묶음의 manifest 와 커넥터마다 선언, MCP 설정에서 읽고 operator_env 가 없으면 빈 배열이다", (t) => {
  const bundle = temp(t);
  writeFileSync(
    join(bundle, "manifest.json"),
    JSON.stringify({ connectors: { gmail: {}, career: {} } }),
  );
  const connector = (id: string, declaration: object, command: string) => {
    const dir = join(bundle, "hermes", "connectors", id);
    mkdirSync(dir, { recursive: true });
    writeFileSync(join(dir, "assistant.json"), JSON.stringify(declaration));
    writeFileSync(
      join(dir, ".mcp.json"),
      JSON.stringify({ mcpServers: { [id]: { command, args: [] } } }),
    );
  };
  connector("gmail", { id: "gmail" }, "bun");
  connector(
    "career",
    { id: "career", operator_env: ["Z_URL", "A_URL"] },
    "bun",
  );
  assert.deepEqual(connectorRuntime(bundle), {
    career: { command: "bun", operator_env: ["A_URL", "Z_URL"] },
    gmail: { command: "bun", operator_env: [] },
  });
  assert.deepEqual(Object.keys(connectorRuntime(bundle)), ["career", "gmail"]);

  // 원격 플러그인은 띄울 실행 파일이 없어 목록에 넣지 않는다.
  writeFileSync(
    join(bundle, "hermes", "connectors", "gmail", ".mcp.json"),
    JSON.stringify({
      mcpServers: { gmail: { type: "http", url: "https://mcp.example.test/" } },
    }),
  );
  assert.deepEqual(Object.keys(connectorRuntime(bundle)), ["career"]);

  writeFileSync(
    join(bundle, "hermes", "connectors", "gmail", ".mcp.json"),
    JSON.stringify({
      mcpServers: { a: { command: "bun" }, b: { command: "bun" } },
    }),
  );
  assert.throws(() => connectorRuntime(bundle), /하나가 아니다/);
});

test("toolset 묶음과 Hermes 버전, provider 커밋은 저장소의 원본 하나에서 읽는다", () => {
  const toolsets = hermesToolsets(ROOT);
  const source = JSON.parse(readFileSync(join(ROOT, TOOLSET_GROUPS), "utf8"));
  assert.deepEqual(toolsets.sandboxed, [...source.sandboxed].sort());
  assert.deepEqual(
    toolsets.unattended_blocked,
    [...source.unattended_blocked].sort(),
  );
  assert.match(hermesContract(ROOT, "HERMES_VERSION"), /^v\d+\.\d+\.\d+$/);
  assert.match(
    hermesContract(ROOT, "PROVIDER_PLUGIN_COMMIT"),
    /^[0-9a-f]{40}$/,
  );
});

test("브라우저 이미지 입력은 browser 아래가 바뀔 때만 달라지고, 경로가 없으면 실패한다", (t) => {
  const { dir, commit } = gitRepo(t);
  const missing = commit("notes/a.txt", "a\n");
  assert.throws(() => browserImageInputs(dir, missing), /browser/);

  const first = commit("browser/Dockerfile", "a\n");
  const value = browserImageInputs(dir, first);
  assert.match(value, /^browser=[0-9a-f]{40}$/);

  const other = commit("backend/a.txt", "b\n");
  assert.equal(browserImageInputs(dir, other), value);

  // 이미지에 들어가지 않는 문서만 바꾸면 이미지를 다시 만들지 않는다.
  const documented = commit("browser/docs/adr/INDEX.md", "d\n");
  assert.equal(browserImageInputs(dir, documented), value);

  const changed = commit("browser/service/a.ts", "c\n");
  assert.notEqual(browserImageInputs(dir, changed), value);
});

test("migration 은 sql/ 와 java/ 에 원본 파일 이름과 내용 그대로 들어가고 Java 폴더가 없으면 빈 자리로 둔다", (t) => {
  const out = temp(t);
  copyMigrations(ROOT, out);
  for (const [kind, source] of Object.entries(MIGRATION_SOURCES)) {
    const names = existsSync(join(ROOT, source))
      ? readdirSync(join(ROOT, source)).sort()
      : [];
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
