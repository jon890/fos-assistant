#!/usr/bin/env node
// 저장소 플러그인의 바뀐 점 조각을 읽고, 조각을 버전과 CHANGELOG.md 항목으로 반영한다.
// 규칙의 원본은 connectors/README.md 의 「버전과 바뀐 점」 이다. PR 검사는 check-plugin-versions.ts 가 한다.
//
//   node scripts/checks/plugins/plugin-changes.ts apply [--date YYYY-MM-DD]
//
// 플러그인 PR 은 버전과 CHANGELOG.md 를 고치지 않고 조각 plugin-changes/<폴더>/<이름>.<major|minor|patch>.md 만 더한다.
// 조각 자리는 connectors/ 밖이다. connectors/ 바로 아래 폴더는 docs/ 와 core/ 를 빼고 묶음 빌더(connectors/core/bundle/package.ts)가 모두 플러그인으로 읽는다.
// apply 는 main 에 들어온 순서대로 조각마다 버전을 한 칸 올리고 CHANGELOG.md 맨 위에 항목을 쓴 뒤 조각을 지운다.
// 버전 봇 workflow(version-plugin.yml)가 부른다. CI 의 quality job 이 의존을 설치하지 않고도 돌리므로 Node 내장 모듈만 쓴다.
import { execFileSync } from "node:child_process";
import {
  existsSync,
  readdirSync,
  readFileSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";
import { pathToFileURL } from "node:url";
// 조각이 main 의 첫 부모 이력에 들어온 순서는 계약 조각과 같은 규칙으로 정한다.
import {
  fragmentOrder,
  PLUGIN_VERSION_BRANCH,
} from "../../contracts/changes.ts";

export const CHANGES_DIR = "plugin-changes/";
export { PLUGIN_VERSION_BRANCH };
export const MANIFEST = ".claude-plugin/plugin.json";
/**
 * 플러그인 버전과 CHANGELOG.md 항목을 담는 연결 카탈로그 계약 자료다. 버전 PR 이 함께 다시 만든다(plugin-version-apply.ts).
 * 내용은 Python producer 가 정해 이 검사가 재현하지 못하고, hermes-python 의 producer 대조 테스트가 본다.
 */
export const CATALOG_FIXTURE = "test/resources/connector-argument-catalog.json";
/** 주 정의 파일과 같은 버전이면 함께 올리는 파일이다. 커리어의 package.json 이 여기 든다. */
const SYNCED_JSON = [
  ".codex-plugin/plugin.json",
  "plugin.json",
  "package.json",
];
/** 커리어처럼 MCP 서버가 정의 파일과 같은 버전을 알리는 자리다. 값이 같을 때만 함께 올린다. */
const SERVER_FILE = "src/server.ts";
const SERVER_VERSION =
  /(new McpServer\(\{[^}]*?\bversion:\s*")(\d+\.\d+\.\d+)(")/;

const FRAGMENT =
  /^plugin-changes\/([a-z0-9-]+)\/([a-z0-9._-]+)\.(major|minor|patch)\.md$/;
const VERSION = /^(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)$/;
const DATE = /^\d{4}-\d{2}-\d{2}$/;
const MAX_LINES = 10;
const MAX_LINE_LENGTH = 300;
// connector_release.py 의 _CONTROL_RE 와 같은 범위다. C1 제어 문자와 줄 구분 문자도 든다.
const CONTROL = /[\u0000-\u001f\u007f-\u009f\u2028\u2029]/;
// 플러그인 root 에 바로 둔 문서와 .gitignore 다. 사람이 읽는 글이라 비서가 쓰는 동작을 바꾸지 않는다.
const ROOT_EXCLUDED = /^(?:[^/]+\.md|\.gitignore)$/;
// 플러그인 root 의 docs/ 는 묶음 빌더(connectors/core/bundle/package.ts 의 DOCS_DIR)가 설치본에 넣지 않는다.
const ROOT_EXCLUDED_DIR = "docs/";

export type Grade = "major" | "minor" | "patch";

export type Plugin = {
  /** 정의 파일의 이름. 실패 문구에 쓴다. */
  name: string;
  /** 플러그인 root. 저장소 기준이고 `/` 로 끝나지 않는다. */
  root: string;
  /** `connectors/` 바로 아래 폴더 이름. 조각 폴더 이름이다. */
  key: string;
  /** root 밖이지만 설치본에 묶이는 범위. 커리어의 로컬 실행기 입력이 여기 든다. */
  extra?: { dir: string; skip: string };
};

/** 경로의 내용을 읽는다. 없으면 null 이다. */
export type Read = (path: string) => string | null;

export type Fragment = { path: string; key: string; grade: Grade };

export function parseFragmentPath(path: string): Fragment | null {
  const match = FRAGMENT.exec(path);
  return match ? { path, key: match[1], grade: match[3] as Grade } : null;
}

/** 조각 본문을 CHANGELOG.md 항목 줄로 읽는다. 꼴이 틀리면 까닭을 담아 던진다. */
export function fragmentLines(body: string): string[] {
  const lines = body
    .split("\n")
    .map((line) => line.trimEnd())
    .filter((line) => line !== "");
  if (lines.length === 0) throw new Error("조각 본문이 비었다");
  if (lines.length > MAX_LINES)
    throw new Error(`조각 본문은 ${MAX_LINES}줄 이하여야 한다`);
  for (const line of lines) {
    if (!line.startsWith("- ") || line.slice(2).trim() === "")
      throw new Error("조각의 줄은 모두 `- ` 로 시작하는 목록 줄이어야 한다");
    // 글자 수와 제어 문자는 대시보드 plugin 의 판독기(connector_release.py)와 같게 센다. `- ` 뒤 글을 코드 포인트로 센다.
    if ([...line.slice(2)].length > MAX_LINE_LENGTH)
      throw new Error(`조각의 한 줄은 ${MAX_LINE_LENGTH}자 이하여야 한다`);
    // 제어 문자가 있으면 화면이 바뀐 점 절 전체를 비운다.
    if (CONTROL.test(line)) throw new Error("조각에 제어 문자가 있다");
  }
  return lines;
}

export function bumpVersion(version: string, grade: Grade): string {
  const match = VERSION.exec(version);
  if (!match) throw new Error(`버전 형식이 아니다: ${version}`);
  const [major, minor, patch] = match.slice(1).map(Number);
  if (grade === "major") return `${major + 1}.0.0`;
  if (grade === "minor") return `${major}.${minor + 1}.0`;
  return `${major}.${minor}.${patch + 1}`;
}

/** 정의 파일 글의 version 값. 없거나 꼴이 틀리면 null 이다. */
export function manifestVersion(text: string | null): string | null {
  if (text === null) return null;
  try {
    const value = JSON.parse(text).version;
    return typeof value === "string" && VERSION.test(value) ? value : null;
  } catch {
    return null;
  }
}

function isTest(relative: string): boolean {
  return (
    relative.startsWith("tests/") ||
    relative.includes("/tests/") ||
    relative.endsWith(".test.ts")
  );
}

/** 바뀐 파일이 그 플러그인의 설치되는 파일인가. 목록에 없는 파일은 설치되는 쪽이 기본이다. */
export function isInstalled(plugin: Plugin, path: string): boolean {
  if (path.startsWith(plugin.root + "/")) {
    const relative = path.slice(plugin.root.length + 1);
    return (
      !isTest(relative) &&
      !ROOT_EXCLUDED.test(relative) &&
      !relative.startsWith(ROOT_EXCLUDED_DIR)
    );
  }
  const extra = plugin.extra;
  if (
    extra &&
    path.startsWith(extra.dir + "/") &&
    !path.startsWith(extra.skip + "/")
  ) {
    const relative = path.slice(extra.dir.length + 1);
    return !isTest(relative) && !relative.endsWith(".md");
  }
  return false;
}

/** 저장소의 플러그인이다. `connectors/*` 와 커리어 모듈이다. */
export function repositoryPlugins(cwd: string): Plugin[] {
  const plugins: Plugin[] = [];
  for (const entry of readdirSync(join(cwd, "connectors"), {
    withFileTypes: true,
  })) {
    if (!entry.isDirectory()) continue;
    for (const root of [
      `connectors/${entry.name}`,
      `connectors/${entry.name}/plugin`,
    ]) {
      if (!existsSync(join(cwd, root, MANIFEST))) continue;
      const name = JSON.parse(
        readFileSync(join(cwd, root, MANIFEST), "utf8"),
      ).name;
      const plugin: Plugin = {
        name: typeof name === "string" ? name : root,
        root,
        key: entry.name,
      };
      if (root.endsWith("/plugin"))
        plugin.extra = { dir: `connectors/${entry.name}`, skip: root };
      plugins.push(plugin);
      break;
    }
  }
  return plugins;
}

function replaceJsonVersion(text: string, from: string, to: string): string {
  return text.replace(
    new RegExp(`("version"\\s*:\\s*")${from.replaceAll(".", "\\.")}(")`),
    `$1${to}$2`,
  );
}

/** CHANGELOG.md 의 첫 항목 앞에 새 항목을 넣는다. 항목이 없으면 머리 뒤에 둔다. */
export function insertEntry(
  changelog: string,
  version: string,
  date: string,
  lines: readonly string[],
): string {
  const entry = `## ${version} - ${date}\n\n${lines.join("\n")}\n`;
  const at = changelog.search(/^## /m);
  if (at < 0) return `${changelog.trimEnd()}\n\n${entry}`;
  return `${changelog.slice(0, at)}${entry}\n${changelog.slice(at)}`;
}

/**
 * 조각을 order 순서로 반영한 결과다. 값이 null 인 경로는 지운다.
 * 조각마다 버전을 한 칸 올리고 항목 하나를 쓴다. 한 항목이 10줄을 넘지 않고, 순서가 섞이지 않는다.
 */
export function applyFragments(
  plugins: readonly Plugin[],
  read: Read,
  order: readonly string[],
  date: string,
): Map<string, string | null> {
  if (!DATE.test(date)) throw new Error(`날짜 형식이 아니다: ${date}`);
  const out = new Map<string, string | null>();
  const current = (path: string) =>
    out.has(path) ? (out.get(path) ?? null) : read(path);
  for (const path of order) {
    const fragment = parseFragmentPath(path);
    if (!fragment) throw new Error(`조각 이름이 아니다: ${path}`);
    const plugin = plugins.find((item) => item.key === fragment.key);
    if (!plugin) throw new Error(`조각 폴더에 맞는 플러그인이 없다: ${path}`);
    const body = current(path);
    if (body === null) throw new Error(`조각이 없다: ${path}`);
    const lines = fragmentLines(body);
    const manifestPath = `${plugin.root}/${MANIFEST}`;
    const manifest = current(manifestPath);
    const before = manifestVersion(manifest);
    if (manifest === null || before === null)
      throw new Error(`${plugin.name} 의 ${MANIFEST} 에 버전이 없다`);
    const next = bumpVersion(before, fragment.grade);
    out.set(manifestPath, replaceJsonVersion(manifest, before, next));
    for (const file of SYNCED_JSON.map((name) => `${plugin.root}/${name}`)) {
      const text = current(file);
      if (text !== null && manifestVersion(text) === before)
        out.set(file, replaceJsonVersion(text, before, next));
    }
    const server = current(`${plugin.root}/${SERVER_FILE}`);
    if (server !== null && SERVER_VERSION.exec(server)?.[2] === before) {
      out.set(
        `${plugin.root}/${SERVER_FILE}`,
        server.replace(SERVER_VERSION, `$1${next}$3`),
      );
    }
    const changelogPath = `${plugin.root}/CHANGELOG.md`;
    out.set(
      changelogPath,
      insertEntry(current(changelogPath) ?? "# 바뀐 점\n", next, date, lines),
    );
    out.set(path, null);
  }
  return out;
}

function git(cwd: string, args: string[]): string {
  return execFileSync("git", args, {
    cwd,
    encoding: "utf8",
    maxBuffer: 64 * 1024 * 1024,
  });
}

/** 커밋 하나에 있는 조각 경로다. */
export function fragmentsAt(cwd: string, rev: string): string[] {
  return git(cwd, [
    "ls-tree",
    "-r",
    "--name-only",
    "-z",
    rev,
    "--",
    CHANGES_DIR,
  ])
    .split("\0")
    .filter((name) => name.startsWith(CHANGES_DIR) && name.endsWith(".md"))
    .sort();
}

function today(): string {
  return new Date().toISOString().slice(0, 10);
}

function runApply(cwd: string, date: string): number {
  const fragments = fragmentsAt(cwd, "HEAD");
  if (fragments.length === 0) {
    console.log("적용할 플러그인 조각이 없다");
    return 0;
  }
  const read: Read = (path) =>
    existsSync(join(cwd, path)) ? readFileSync(join(cwd, path), "utf8") : null;
  const result = applyFragments(
    repositoryPlugins(cwd),
    read,
    fragmentOrder("HEAD", fragments, cwd),
    date,
  );
  for (const [path, text] of result) {
    if (text === null) rmSync(join(cwd, path));
    else writeFileSync(join(cwd, path), text);
  }
  console.log(`플러그인 조각 ${fragments.length}개를 버전에 반영했다`);
  return 0;
}

function main(args: string[]): number {
  const [command, ...rest] = args;
  const at = rest.indexOf("--date");
  const date = at >= 0 ? (rest[at + 1] ?? "") : today();
  try {
    if (command === "apply") return runApply(process.cwd(), date);
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    return 1;
  }
  console.error(
    "사용법: node scripts/checks/plugins/plugin-changes.ts apply [--date YYYY-MM-DD]",
  );
  return 2;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  process.exitCode = main(process.argv.slice(2));
}
