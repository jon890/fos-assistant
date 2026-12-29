#!/usr/bin/env node
// 배포 묶음 이미지(fos-assistant-bundle)에 넣을 디렉터리를 채운다. publish-images workflow 가 부른다.
//
//   node scripts/ci/release/release-bundle.ts --out <디렉터리> --commit <40자리 SHA> \
//     --backend-digest sha256:<64자리> --web-digest sha256:<64자리>
//
// <out>/bundle/ 은 workflow 가 커넥터 묶음 빌드(connectors/Dockerfile 의 bundle 단계)로 먼저 채운다.
// 이 스크립트는 그 묶음이 같은 commit 으로 만들어졌는지 확인하고 나머지 자리를 채운다.
//
//   /hermes-bundle/            hermes/bundle.sh --keep-placeholder 의 결과. MCP 주소는 배포할 때 채운다
//   /migrations/sql/           backend/core/src/main/resources/db/migration 의 파일 그대로
//   /migrations/java/          backend/core/src/main/java/db/migration 의 파일 그대로. 폴더가 없으면 빈 자리로 둔다
//   /schema/data-schema.md     backend/docs/data-schema.md
//   /release.json              commit, backend_digest, web_digest, gateway_inputs, browser_image_inputs,
//                              connector_runtime, hermes_version, provider_plugin_commit, hermes_toolsets
//
// 배치와 키는 운영 저장소가 상수로 읽는 계약이다. 근거는 docs/adr/ADR-20261201-publish-images.md 가 갖는다.
// 운영 값(주소, 경로, 계정)은 받지 않는다. 공개 CI 에서 돈다.
import { execFileSync } from "node:child_process";
import {
  cpSync,
  existsSync,
  mkdirSync,
  readdirSync,
  readFileSync,
  realpathSync,
  statSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import { fileURLToPath, pathToFileURL } from "node:url";

const ROOT = fileURLToPath(new URL("../../../", import.meta.url));

// gateway 를 다시 띄워야 하는 변경의 입력이다. Hermes 가 읽는 plugin,
// 플러그인, Control Plane 의 MCP 도구가 여기에 든다.
// 옛 운영 배포가 경로 패턴으로 하던 판정을 옮겨 왔고, 이 목록이 그 판정의 원본이다.
// 저장소에 없는 경로는 건너뛴다. Hermes plugin 의 테스트 폴더, 플러그인의 문서 폴더와 바뀐 점 조각은 설치 묶음에 들지 않아 값에서 뺀다(installedTree).
export const GATEWAY_INPUT_PATHS = [
  "hermes/plugins",
  "connectors",
  "backend/core/src/main/java/com/bifos/assistant/mcp",
];

// 사용자 브라우저 이미지의 입력이다. 운영 저장소가 지난 배포의 값과 다를 때 그 commit 으로 이미지를 빌드한다.
// gateway 입력과 같은 `경로=tree id` 모양이고 항목은 하나다. 경로가 없으면 게시를 실패로 둔다.
export const BROWSER_IMAGE_INPUT_PATH = "browser";

export const MIGRATION_SOURCES = {
  sql: "backend/core/src/main/resources/db/migration",
  java: "backend/core/src/main/java/db/migration",
};
export const SCHEMA_DOC = "backend/docs/data-schema.md";
// Java 의 ToolsetGroups 가 읽는 toolset 묶음의 원본이다. release.json 의 hermes_toolsets 는 이 파일을 그대로 옮긴다.
export const TOOLSET_GROUPS =
  "backend/core/src/main/resources/agent/toolset-groups.json";
// 연동 기준 Hermes 버전과 provider 플러그인 commit 의 원본이다.
export const HERMES_CONTRACT_DIR = "hermes/tests";
// 커넥터 묶음 안에서 커넥터마다 놓이는 자리다(connectors/core/bundle/package.ts 의 BUNDLE_DIR).
const CONNECTOR_BUNDLE_DIR = "hermes/connectors";

const COMMIT = /^[0-9a-f]{40}$/;
const DIGEST = /^sha256:[0-9a-f]{64}$/;
const HERMES_TAG = /^v\d+\.\d+\.\d+$/;
const NAME = /^[a-z][a-z0-9_-]*$/;
const ENV_NAME = /^[A-Z][A-Z0-9_]*$/;

export type ConnectorRuntime = Record<
  string,
  { command: string; operator_env: string[] }
>;
export type HermesToolsets = {
  sandboxed: string[];
  unattended_blocked: string[];
};

export type Release = {
  commit: string;
  backend_digest: string;
  web_digest: string;
  gateway_inputs: string;
  browser_image_inputs: string;
  connector_runtime: ConnectorRuntime;
  hermes_version: string;
  provider_plugin_commit: string;
  hermes_toolsets: HermesToolsets;
};

function git(root: string, args: string[]) {
  return execFileSync("git", args, {
    cwd: root,
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
  }).trim();
}

/** 묶음과 이미지에 들지 않는 폴더를 빼고 셀 입력이다. 바로 아래 폴더 하나가 plugin 이나 플러그인 하나다. */
const PLUGINS_PATH = "hermes/plugins";
const PLUGIN_TESTS_DIR = "tests";
const CONNECTORS_PATH = "connectors";
const DOCS_DIR = "docs";
// connectors/ 바로 아래에서 설치본에 없는 폴더다. 묶음 빌더와 같은 목록을 읽는다.
const CONNECTORS_REPOSITORY_ONLY: string[] = JSON.parse(
  readFileSync(join(ROOT, "connectors/core/reserved-dirs.json"), "utf8"),
).repository_only;

/** `git ls-tree` 와 `git mktree` 가 함께 쓰는 줄(`<mode> <type> <id>\t<이름>`)을 읽는다. */
function treeEntries(root: string, tree: string) {
  return git(root, ["ls-tree", "-z", tree])
    .split("\0")
    .filter(Boolean)
    .map((row) => {
      const [meta, name] = row.split("\t") as [string, string];
      const [mode, type, id] = meta.split(" ") as [string, string, string];
      return { mode, type, id, name };
    });
}

function makeTree(root: string, entries: ReturnType<typeof treeEntries>) {
  return execFileSync("git", ["mktree", "-z"], {
    cwd: root,
    encoding: "utf8",
    input: entries
      .map(({ mode, type, id, name }) => `${mode} ${type} ${id}\t${name}\0`)
      .join(""),
    stdio: ["pipe", "pipe", "pipe"],
  }).trim();
}

/** 바로 아래의 `name` 폴더를 뺀 항목이다. */
function entriesWithout(root: string, tree: string, name: string) {
  return treeEntries(root, tree).filter((entry) => entry.name !== name);
}

/**
 * 항목 가운데 폴더마다 바로 아래의 `name` 폴더를 뺀 tree 를 다시 만들어 그 id 를 낸다.
 * git 이 만든 tree id 라서 뺄 폴더가 없으면 원래 tree id 와 같다. 뺄 폴더만 든 폴더는 없는 것으로 본다.
 */
function treeWithoutNested(
  root: string,
  entries: ReturnType<typeof treeEntries>,
  name: string,
): string {
  const kept = entries.flatMap((entry) => {
    if (entry.type !== "tree") return [entry];
    const inner = entriesWithout(root, entry.id, name);
    return inner.length > 0 ? [{ ...entry, id: makeTree(root, inner) }] : [];
  });
  return makeTree(root, kept);
}

/**
 * gateway 입력에서 설치되지 않는 폴더를 뺀 tree id 다. 테스트나 문서만 고친 변경이 운영 gateway 를 다시 띄우지 않게 한다.
 * `hermes/plugins` 는 plugin 마다의 `tests/` 를, `connectors` 는 바로 아래의 `changes/` 와 `docs/`, 플러그인마다의 `docs/` 를 뺀다.
 */
function installedTree(root: string, path: string, tree: string): string {
  if (path === PLUGINS_PATH)
    return treeWithoutNested(root, treeEntries(root, tree), PLUGIN_TESTS_DIR);
  if (path === CONNECTORS_PATH)
    return treeWithoutNested(
      root,
      treeEntries(root, tree).filter(
        (entry) => !CONNECTORS_REPOSITORY_ONLY.includes(entry.name),
      ),
      DOCS_DIR,
    );
  return tree;
}

/**
 * commit 의 gateway 입력 경로마다 git tree id 를 `경로=tree id` 로 이어 붙인다.
 * 설치되지 않는 폴더는 뺀 tree id 다(installedTree).
 * 작업 트리가 아니라 commit 의 내용을 읽어 같은 commit 이면 언제나 같은 값이다.
 * 배포 시 지난 배포의 값과 다를 때만 gateway 를 다시 띄운다.
 */
export function gatewayInputs(root: string, commit: string): string {
  if (!COMMIT.test(commit))
    throw new Error(`commit 이 40자리 SHA 가 아니다: ${commit}`);
  const parts: string[] = [];
  for (const entry of GATEWAY_INPUT_PATHS) {
    let tree: string;
    try {
      tree = git(root, [
        "rev-parse",
        "--verify",
        "--quiet",
        `${commit}:${entry}`,
      ]);
    } catch {
      continue;
    }
    if (git(root, ["cat-file", "-t", tree]) !== "tree")
      throw new Error(`gateway 입력이 디렉터리가 아니다: ${entry}`);
    parts.push(`${entry}=${installedTree(root, entry, tree)}`);
  }
  if (parts.length === 0) throw new Error("gateway 입력 경로가 하나도 없다");
  return parts.join(";");
}

/**
 * commit 의 브라우저 이미지 경로를 `browser=<tree id>` 로 낸다. 경로가 없거나 디렉터리가 아니면 던진다.
 * 이미지에 들어가지 않는 `docs/` 를 뺀 tree id 다. 문서만 고친 변경이 이미지를 다시 만들지 않게 한다.
 * 같은 commit 이면 언제나 같은 값이다.
 */
export function browserImageInputs(root: string, commit: string): string {
  if (!COMMIT.test(commit))
    throw new Error(`commit 이 40자리 SHA 가 아니다: ${commit}`);
  let tree: string;
  try {
    tree = git(root, [
      "rev-parse",
      "--verify",
      "--quiet",
      `${commit}:${BROWSER_IMAGE_INPUT_PATH}`,
    ]);
  } catch {
    throw new Error(`브라우저 이미지 경로가 없다: ${BROWSER_IMAGE_INPUT_PATH}`);
  }
  if (git(root, ["cat-file", "-t", tree]) !== "tree")
    throw new Error(
      `브라우저 이미지 입력이 디렉터리가 아니다: ${BROWSER_IMAGE_INPUT_PATH}`,
    );
  const built = entriesWithout(root, tree, DOCS_DIR);
  return `${BROWSER_IMAGE_INPUT_PATH}=${makeTree(root, built)}`;
}

const BROWSER_IMAGE_INPUTS = new RegExp(
  `^${BROWSER_IMAGE_INPUT_PATH}=[0-9a-f]{40}$`,
);

/** 이름 목록이 비지 않고, 겹치지 않고, 모양이 맞는지 보고 이름순으로 낸다. */
function sortedNames(
  value: unknown,
  pattern: RegExp,
  label: string,
  allowEmpty = false,
): string[] {
  if (!Array.isArray(value) || (!allowEmpty && value.length === 0))
    throw new Error(`${label} 가 이름 배열이 아니다`);
  for (const name of value)
    if (typeof name !== "string" || !pattern.test(name))
      throw new Error(`${label} 의 이름이 맞지 않다: ${name}`);
  if (new Set(value).size !== value.length)
    throw new Error(`${label} 에 같은 이름이 두 번 있다`);
  return [...(value as string[])].sort();
}

function sameKeys(value: object, keys: string[], label: string) {
  const actual = Object.keys(value).sort().join(",");
  if (actual !== [...keys].sort().join(","))
    throw new Error(`${label} 의 키가 ${keys.join(", ")} 가 아니다: ${actual}`);
}

/**
 * 커넥터 묶음(<out>/bundle)의 커넥터마다 실행 파일 이름과 운영 env 이름을 모은다.
 * 원격 플러그인은 띄울 실행 파일이 없어 뺀다. 그 주소는 운영 목록이 갖는다.
 * 키는 manifest 의 커넥터 id 이고 묶음의 `hermes/connectors/<id>/` 디렉터리 이름과 같다.
 */
export function connectorRuntime(bundle: string): ConnectorRuntime {
  const manifest = JSON.parse(
    readFileSync(join(bundle, "manifest.json"), "utf8"),
  );
  const ids = Object.keys(manifest.connectors ?? {}).sort();
  if (ids.length === 0) throw new Error("커넥터 묶음에 커넥터가 없다");
  const runtime: ConnectorRuntime = {};
  for (const id of ids) {
    if (!NAME.test(id)) throw new Error(`커넥터 id 가 맞지 않다: ${id}`);
    const dir = join(bundle, CONNECTOR_BUNDLE_DIR, id);
    const declaration = JSON.parse(
      readFileSync(join(dir, "assistant.json"), "utf8"),
    );
    const servers = Object.values(
      JSON.parse(readFileSync(join(dir, ".mcp.json"), "utf8")).mcpServers ?? {},
    ) as { type?: unknown; command?: unknown }[];
    if (servers.length !== 1)
      throw new Error(`${id} 의 .mcp.json 에 서버가 하나가 아니다`);
    if (servers[0].type === "http") continue;
    const command = servers[0].command;
    if (typeof command !== "string" || command === "")
      throw new Error(`${id} 의 MCP 서버 command 가 없다`);
    runtime[id] = {
      command,
      operator_env: sortedNames(
        declaration.operator_env ?? [],
        ENV_NAME,
        `${id} 의 operator_env`,
        true,
      ),
    };
  }
  return runtime;
}

/** toolset 묶음 원본 파일을 읽어 확인하고 목록을 이름순으로 낸다. */
export function hermesToolsets(root: string): HermesToolsets {
  const groups = JSON.parse(readFileSync(join(root, TOOLSET_GROUPS), "utf8"));
  sameKeys(groups, ["sandboxed", "unattended_blocked"], TOOLSET_GROUPS);
  return {
    sandboxed: sortedNames(groups.sandboxed, NAME, "sandboxed"),
    unattended_blocked: sortedNames(
      groups.unattended_blocked,
      NAME,
      "unattended_blocked",
      true,
    ),
  };
}

/** hermes_contract.py 의 상수 하나를 읽는다. 원본을 두 벌로 두지 않으려고 Python 으로 그 모듈을 그대로 읽는다. */
export function hermesContract(root: string, name: string): string {
  return execFileSync(
    "python3",
    [
      "-I",
      "-c",
      "import sys; sys.path.insert(0, sys.argv[1]); import hermes_contract as c; print(getattr(c, sys.argv[2]))",
      join(root, HERMES_CONTRACT_DIR),
      name,
    ],
    { encoding: "utf8", stdio: ["ignore", "pipe", "pipe"] },
  ).trim();
}

export function releaseJson(release: Release): string {
  if (!COMMIT.test(release.commit))
    throw new Error(`commit 이 40자리 SHA 가 아니다: ${release.commit}`);
  for (const key of ["backend_digest", "web_digest"] as const) {
    if (!DIGEST.test(release[key]))
      throw new Error(`${key} 가 sha256:<64자리> 가 아니다: ${release[key]}`);
  }
  if (!release.gateway_inputs) throw new Error("gateway_inputs 가 비었다");
  if (!BROWSER_IMAGE_INPUTS.test(release.browser_image_inputs ?? ""))
    throw new Error(
      `browser_image_inputs 가 ${BROWSER_IMAGE_INPUT_PATH}=<40자리 tree id> 가 아니다: ${release.browser_image_inputs}`,
    );
  if (!HERMES_TAG.test(release.hermes_version ?? ""))
    throw new Error(
      `hermes_version 이 v<숫자>.<숫자>.<숫자> 가 아니다: ${release.hermes_version}`,
    );
  if (!COMMIT.test(release.provider_plugin_commit ?? ""))
    throw new Error(
      `provider_plugin_commit 이 40자리 SHA 가 아니다: ${release.provider_plugin_commit}`,
    );
  const runtime = release.connector_runtime ?? {};
  const ids = Object.keys(runtime).sort();
  if (ids.length === 0) throw new Error("connector_runtime 이 비었다");
  const connector_runtime: ConnectorRuntime = {};
  for (const id of ids) {
    if (!NAME.test(id))
      throw new Error(`connector_runtime 의 id 가 맞지 않다: ${id}`);
    sameKeys(
      runtime[id],
      ["command", "operator_env"],
      `connector_runtime.${id}`,
    );
    if (typeof runtime[id].command !== "string" || runtime[id].command === "")
      throw new Error(`connector_runtime.${id}.command 가 없다`);
    connector_runtime[id] = {
      command: runtime[id].command,
      operator_env: sortedNames(
        runtime[id].operator_env,
        ENV_NAME,
        `connector_runtime.${id}.operator_env`,
        true,
      ),
    };
  }
  const toolsets = release.hermes_toolsets ?? {};
  sameKeys(toolsets, ["sandboxed", "unattended_blocked"], "hermes_toolsets");
  const hermes_toolsets: HermesToolsets = {
    sandboxed: sortedNames(
      toolsets.sandboxed,
      NAME,
      "hermes_toolsets.sandboxed",
    ),
    unattended_blocked: sortedNames(
      toolsets.unattended_blocked,
      NAME,
      "hermes_toolsets.unattended_blocked",
      true,
    ),
  };
  const {
    commit,
    backend_digest,
    web_digest,
    gateway_inputs,
    browser_image_inputs,
    hermes_version,
    provider_plugin_commit,
  } = release;
  return `${JSON.stringify(
    {
      commit,
      backend_digest,
      web_digest,
      gateway_inputs,
      browser_image_inputs,
      connector_runtime,
      hermes_version,
      provider_plugin_commit,
      hermes_toolsets,
    },
    null,
    2,
  )}\n`;
}

/**
 * migration 디렉터리의 파일을 이름과 내용 그대로 옮긴다. 하위 디렉터리는 운영의 판정이 받지 않아 실패한다.
 * 옛 Java 마이그레이션은 기준 스냅샷으로 합쳐 Java 폴더가 없을 수 있다. 그때도 묶음 안 자리는 빈 폴더로 둔다.
 */
export function copyMigrations(root: string, out: string) {
  for (const [kind, source] of Object.entries(MIGRATION_SOURCES)) {
    const from = join(root, source);
    const to = join(out, "migrations", kind);
    mkdirSync(to, { recursive: true });
    if (kind === "java" && !existsSync(from)) continue;
    const names = readdirSync(from).sort();
    if (names.length === 0) throw new Error(`${source} 가 비었다`);
    for (const name of names) {
      if (!statSync(join(from, name)).isFile())
        throw new Error(`${source}/${name} 이 파일이 아니다`);
      cpSync(join(from, name), join(to, name));
    }
  }
}

/** 커넥터 묶음이 이 commit 으로 만들어졌는지 본다. 다른 commit 의 묶음이 섞이면 배포 기록과 내용이 어긋난다. */
export function checkConnectorBundle(out: string, commit: string) {
  const manifest = join(out, "bundle", "manifest.json");
  if (!existsSync(manifest))
    throw new Error(`${manifest} 가 없다. 커넥터 묶음을 먼저 꺼낸다`);
  const sourceCommit = JSON.parse(readFileSync(manifest, "utf8")).source_commit;
  if (sourceCommit !== commit)
    throw new Error(
      `커넥터 묶음의 commit(${sourceCommit})이 ${commit} 와 다르다`,
    );
}

function stage(options: {
  out: string;
  commit: string;
  backendDigest: string;
  webDigest: string;
}) {
  const { out, commit } = options;
  const head = git(ROOT, ["rev-parse", "HEAD"]);
  // migration 과 묶음은 작업 트리에서 읽으므로 checkout 이 release.json 의 commit 과 같아야 한다.
  if (head !== commit)
    throw new Error(`checkout(${head})이 --commit(${commit})과 다르다`);
  if (git(ROOT, ["status", "--porcelain", "--untracked-files=no"]) !== "")
    throw new Error("추적 파일에 커밋하지 않은 변경이 있다");
  const extra = readdirSync(out).filter((name) => name !== "bundle");
  if (extra.length > 0)
    throw new Error(
      `${out} 에 커넥터 묶음 밖의 것이 이미 있다: ${extra.join(", ")}`,
    );
  checkConnectorBundle(out, commit);

  execFileSync(
    join(ROOT, "hermes/bundle.sh"),
    ["--out", join(out, "hermes-bundle"), "--keep-placeholder"],
    { stdio: "inherit" },
  );
  copyMigrations(ROOT, out);
  mkdirSync(join(out, "schema"));
  cpSync(join(ROOT, SCHEMA_DOC), join(out, "schema", "data-schema.md"));
  const release = releaseJson({
    commit,
    backend_digest: options.backendDigest,
    web_digest: options.webDigest,
    gateway_inputs: gatewayInputs(ROOT, commit),
    browser_image_inputs: browserImageInputs(ROOT, commit),
    connector_runtime: connectorRuntime(join(out, "bundle")),
    hermes_version: hermesContract(ROOT, "HERMES_VERSION"),
    provider_plugin_commit: hermesContract(ROOT, "PROVIDER_PLUGIN_COMMIT"),
    hermes_toolsets: hermesToolsets(ROOT),
  });
  writeFileSync(join(out, "release.json"), release);
  console.log(release.trimEnd());
}

function main() {
  const args = process.argv.slice(2);
  const value = (name: string) => {
    const index = args.indexOf(name);
    const found = index >= 0 ? args[index + 1] : undefined;
    if (!found) {
      console.error(
        "사용법: node scripts/ci/release/release-bundle.ts --out <디렉터리> --commit <SHA> --backend-digest <digest> --web-digest <digest>",
      );
      process.exit(2);
    }
    return found;
  };
  try {
    stage({
      out: value("--out"),
      commit: value("--commit"),
      backendDigest: value("--backend-digest"),
      webDigest: value("--web-digest"),
    });
  } catch (error) {
    console.error(`release-bundle: ${(error as Error).message}`);
    process.exit(1);
  }
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(realpathSync(process.argv[1])).href
)
  main();
