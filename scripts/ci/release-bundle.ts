#!/usr/bin/env node
// 배포 묶음 이미지(fos-assistant-bundle)에 넣을 디렉터리를 채운다. publish-images workflow 가 부른다.
//
//   node scripts/ci/release-bundle.ts --out <디렉터리> --commit <40자리 SHA> \
//     --backend-digest sha256:<64자리> --web-digest sha256:<64자리>
//
// <out>/bundle/ 은 workflow 가 커넥터 묶음 빌드(connectors/Dockerfile 의 bundle 단계)로 먼저 채운다.
// 이 스크립트는 그 묶음이 같은 commit 으로 만들어졌는지 확인하고 나머지 자리를 채운다.
//
//   /hermes-bundle/            hermes/bundle.sh --keep-placeholder 의 결과. MCP 주소는 홈서버가 채운다
//   /migrations/sql/           backend/core/src/main/resources/db/migration 의 파일 그대로
//   /migrations/java/          backend/core/src/main/java/db/migration 의 파일 그대로
//   /schema/data-schema.md     backend/docs/data-schema.md
//   /release.json              commit, backend_digest, web_digest, gateway_inputs, browser_image_inputs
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

const ROOT = fileURLToPath(new URL("../../", import.meta.url));

// gateway 를 다시 띄워야 하는 변경의 입력이다. Hermes 가 읽는 plugin,
// 플러그인, Control Plane 의 MCP 도구가 여기에 든다.
// 옛 운영 배포가 경로 패턴으로 하던 판정을 옮겨 왔고, 이 목록이 그 판정의 원본이다.
// 저장소에 없는 경로는 건너뛴다.
export const GATEWAY_INPUT_PATHS = [
  "hermes/plugins",
  "connectors",
  "backend/core/src/main/java/com/bifos/assistant/mcp",
];

// 사용자 브라우저 이미지의 입력이다. 운영 저장소가 지난 배포의 값과 다를 때 그 commit 으로 이미지를 빌드한다.
// gateway 입력과 같은 `경로=tree id` 모양이고 항목은 하나다. 경로가 없으면 게시를 실패로 둔다.
export const BROWSER_IMAGE_INPUT_PATH = "browser-image";

export const MIGRATION_SOURCES = {
  sql: "backend/core/src/main/resources/db/migration",
  java: "backend/core/src/main/java/db/migration",
};
export const SCHEMA_DOC = "backend/docs/data-schema.md";

const COMMIT = /^[0-9a-f]{40}$/;
const DIGEST = /^sha256:[0-9a-f]{64}$/;

export type Release = {
  commit: string;
  backend_digest: string;
  web_digest: string;
  gateway_inputs: string;
  browser_image_inputs: string;
};

function git(root: string, args: string[]) {
  return execFileSync("git", args, {
    cwd: root,
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
  }).trim();
}

/**
 * commit 의 gateway 입력 경로마다 git tree id 를 `경로=tree id` 로 이어 붙인다.
 * 작업 트리가 아니라 commit 의 내용을 읽어 같은 commit 이면 언제나 같은 값이다.
 * 홈서버는 지난 배포의 값과 다를 때만 gateway 를 다시 띄운다.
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
    parts.push(`${entry}=${tree}`);
  }
  if (parts.length === 0) throw new Error("gateway 입력 경로가 하나도 없다");
  return parts.join(";");
}

/**
 * commit 의 브라우저 이미지 경로를 `browser-image=<tree id>` 로 낸다. 경로가 없거나 디렉터리가 아니면 던진다.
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
  return `${BROWSER_IMAGE_INPUT_PATH}=${tree}`;
}

const BROWSER_IMAGE_INPUTS = new RegExp(
  `^${BROWSER_IMAGE_INPUT_PATH}=[0-9a-f]{40}$`,
);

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
  const {
    commit,
    backend_digest,
    web_digest,
    gateway_inputs,
    browser_image_inputs,
  } = release;
  return `${JSON.stringify({ commit, backend_digest, web_digest, gateway_inputs, browser_image_inputs }, null, 2)}\n`;
}

/** migration 디렉터리의 파일을 이름과 내용 그대로 옮긴다. 하위 디렉터리는 운영의 판정이 받지 않아 실패한다. */
export function copyMigrations(root: string, out: string) {
  for (const [kind, source] of Object.entries(MIGRATION_SOURCES)) {
    const from = join(root, source);
    const to = join(out, "migrations", kind);
    mkdirSync(to, { recursive: true });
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
        "사용법: node scripts/ci/release-bundle.ts --out <디렉터리> --commit <SHA> --backend-digest <digest> --web-digest <digest>",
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
