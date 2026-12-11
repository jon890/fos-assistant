#!/usr/bin/env node
// Control Plane 계약의 변경 조각 검사와 버전 적용이다.
// 설계는 docs/features/platform/api-contracts/design.md 의 버전과 변경 기록 절이 갖는다.
//
//   node scripts/contracts/changes.ts check --base <SHA> --head <SHA> [--head-ref <브랜치>] [--author <로그인>] [--bot <로그인>]
//   node scripts/contracts/changes.ts apply
//
// PR 은 계약(contracts/control-plane/)을 바꿀 때 조각 contracts/changes/<이름>.<major|minor|patch>.md 를 더한다.
// 버전 줄(info.version)과 기록 줄은 버전 PR 만 바꾼다. apply 는 조각을 들어온 순서대로 반영하고 지운다.
// unit job 이 의존을 설치하지 않고 돌리므로 Node 내장 모듈만 쓴다.
import { execFileSync } from "node:child_process";
import { rmSync, writeFileSync } from "node:fs";
import { pathToFileURL } from "node:url";

export const CONTRACT_PREFIX = "contracts/control-plane/";
export const CHANGES_PREFIX = "contracts/changes/";
export const ENTRY_FILE = `${CONTRACT_PREFIX}openapi.yaml`;
export const VERSION_BRANCH = "contract-version";
/** 플러그인 버전 PR 의 브랜치. scripts/checks/plugin-changes.ts 가 이 값을 쓴다. */
export const PLUGIN_VERSION_BRANCH = "plugin-version";

const CHANGE_NAME =
  /^contracts\/changes\/[a-z0-9._-]+\.(major|minor|patch)\.md$/;
const RECORD_LINE = /^ {4}\d+\.\d+\.\d+ 은 .+$/;
const DESCRIPTION_ANCHOR = "  description: |";

type Grade = "major" | "minor" | "patch";

/** 경로에서 내용으로 가는 표다. `contracts/` 아래 파일만 담는다. */
export type Tree = ReadonlyMap<string, string>;

export interface CheckInput {
  base: Tree;
  head: Tree;
  /** PR 의 head 브랜치 이름. 모르면 비운다. */
  headRef?: string;
  /** PR 을 연 계정. 모르면 비운다. */
  author?: string;
  /** 저장소 변수 CONTRACT_BOT_LOGIN. 비어 있으면 버전 브랜치는 통과하지 못한다. */
  bot?: string;
  /** 조각을 적용할 순서. 버전 PR 검사에 필요하다. */
  fragmentOrder?: readonly string[];
  /** base 와 head 사이에서 바뀐 저장소 전체 경로. 버전 PR 의 계약 밖 변경을 잡는다. */
  diffPaths?: readonly string[];
}

/** 진입 파일의 info.version 값. 없으면 null 이다. */
export function readVersion(entry: string): string | null {
  const lines = entry.split("\n");
  let inInfo = false;
  for (const line of lines) {
    if (/^info:\s*$/.test(line)) {
      inInfo = true;
    } else if (inInfo && /^\S/.test(line)) {
      return null;
    } else if (inInfo) {
      const match = /^ {2}version: (\S+)\s*$/.exec(line);
      if (match) return match[1];
    }
  }
  return null;
}

/** 진입 파일 info.description 의 기록 줄(`X.Y.Z 은 …`)을 위에서부터 모은다. */
export function readRecordLines(entry: string): string[] {
  return entry.split("\n").filter((line) => RECORD_LINE.test(line));
}

function changedPaths(base: Tree, head: Tree, prefix: string): string[] {
  const paths = new Set(
    [...base.keys(), ...head.keys()].filter((file) => file.startsWith(prefix)),
  );
  return [...paths].filter((file) => base.get(file) !== head.get(file)).sort();
}

function changeFiles(tree: Tree): string[] {
  return [...tree.keys()].filter((file) => CHANGE_NAME.test(file)).sort();
}

function gradeOf(file: string): Grade {
  const match = CHANGE_NAME.exec(file);
  if (!match) throw new Error(`조각 이름이 아니다: ${file}`);
  return match[1] as Grade;
}

function bumpVersion(version: string, grade: Grade): string {
  const match = /^(\d+)\.(\d+)\.(\d+)$/.exec(version);
  if (!match) throw new Error(`버전 형식이 아니다: ${version}`);
  const major = Number(match[1]);
  const minor = Number(match[2]);
  const patch = Number(match[3]);
  if (grade === "major") return `${major + 1}.0.0`;
  if (grade === "minor") return `${major}.${minor + 1}.0`;
  return `${major}.${minor}.${patch + 1}`;
}

/** 조각 본문에서 기록 줄에 넣을 한 줄 문장을 꺼낸다. 비었거나 여러 줄이면 거절한다. */
export function fragmentSentence(body: string): string {
  const text = body.trim();
  if (text === "" || text.includes("\n"))
    throw new Error("조각 본문은 한 줄 문장이어야 한다.");
  return text;
}

function entryHasDescriptionAnchor(entry: string): boolean {
  return entry
    .split("\n")
    .some((line) => line.trimEnd() === DESCRIPTION_ANCHOR);
}

/** 진입 파일에 등급 하나와 기록 문장 하나를 반영한 새 내용을 돌려준다. */
export function applyEntry(
  entry: string,
  grade: Grade,
  sentence: string,
): string {
  const current = readVersion(entry);
  if (current === null) throw new Error("info.version 을 찾지 못했다.");
  const next = bumpVersion(current, grade);
  const text = fragmentSentence(sentence);
  const record = `    ${next} 은 ${text}`;
  if (!RECORD_LINE.test(record)) throw new Error("기록 줄 형식이 아니다.");

  const lines = entry.split("\n");
  let inInfo = false;
  let versionReplaced = false;
  let inserted = false;
  const out: string[] = [];
  for (const line of lines) {
    if (/^info:\s*$/.test(line)) inInfo = true;
    else if (inInfo && /^\S/.test(line)) inInfo = false;
    if (inInfo && !versionReplaced && /^ {2}version: \S+\s*$/.test(line)) {
      out.push(`  version: ${next}`);
      versionReplaced = true;
      continue;
    }
    if (inInfo && !inserted && line.trimEnd() === DESCRIPTION_ANCHOR) {
      out.push(line.trimEnd());
      out.push(record);
      inserted = true;
      continue;
    }
    out.push(line);
  }
  if (!versionReplaced || !inserted)
    throw new Error("버전 줄이나 기록 자리를 찾지 못했다.");
  return out.join("\n");
}

/**
 * 조각을 order 순서로 반영하고 트리에서 지운다.
 * 같은 커밋에 들어온 조각의 순서는 호출하는 쪽이 정한다. fragmentOrder 는 경로 이름 순으로 둔다.
 */
export function applyTree(tree: Tree, order: readonly string[]): Tree {
  const present = changeFiles(tree);
  const given = [...order];
  if (
    present.length !== given.length ||
    present.some((file) => !given.includes(file))
  ) {
    throw new Error("조각 순서가 트리의 조각과 다르다.");
  }
  const next = new Map(tree);
  let entry = next.get(ENTRY_FILE);
  if (entry === undefined) throw new Error(`${ENTRY_FILE} 가 없다.`);
  for (const file of given) {
    entry = applyEntry(entry, gradeOf(file), next.get(file) ?? "");
    next.delete(file);
  }
  next.set(ENTRY_FILE, entry);
  return next;
}

function checkRegular({ base, head }: CheckInput): string[] {
  const errors: string[] = [];
  const baseEntry = base.get(ENTRY_FILE);
  const headEntry = head.get(ENTRY_FILE);
  // 첫 계약은 base 에 계약이 없을 때만 조각 없이 들어올 수 있다.
  if (baseEntry === undefined) {
    if (headEntry !== undefined && readVersion(headEntry) !== "1.0.0") {
      errors.push("첫 계약의 info.version 은 1.0.0 이어야 한다.");
    }
    return errors;
  }
  if (headEntry === undefined) {
    return [`${ENTRY_FILE} 를 지울 수 없다.`];
  }

  const contractChanged = changedPaths(base, head, CONTRACT_PREFIX);
  const changeFilesChanged = changedPaths(base, head, CHANGES_PREFIX);

  for (const file of changeFilesChanged) {
    if (base.has(file)) {
      errors.push(`기존 변경 조각은 지우거나 고칠 수 없다: ${file}`);
    } else if (!CHANGE_NAME.test(file)) {
      errors.push(
        `조각 이름은 contracts/changes/<이름>.<major|minor|patch>.md 여야 한다: ${file}`,
      );
    } else {
      try {
        fragmentSentence(head.get(file) ?? "");
      } catch (error) {
        const message = error instanceof Error ? error.message : String(error);
        errors.push(`${message}: ${file}`);
      }
    }
  }
  if (!entryHasDescriptionAnchor(headEntry)) {
    errors.push("진입 파일의 description 자리는 `description: |` 여야 한다.");
  }
  const added = changeFilesChanged.filter((file) => !base.has(file));
  if (contractChanged.length > 0 && added.length === 0) {
    errors.push(
      `계약을 바꿨으면 변경 조각을 더해야 한다. 바뀐 파일: ${contractChanged.join(", ")}`,
    );
  }
  if (added.length > 0 && contractChanged.length === 0) {
    errors.push(
      `계약을 바꾸지 않았는데 변경 조각만 더했다: ${added.join(", ")}`,
    );
  }
  if (readVersion(headEntry) !== readVersion(baseEntry)) {
    errors.push("info.version 은 버전 PR 만 바꾼다. 조각으로 변경을 남긴다.");
  }
  if (
    readRecordLines(headEntry).join("\n") !==
    readRecordLines(baseEntry).join("\n")
  ) {
    errors.push(
      "info.description 의 기록 줄은 버전 PR 만 바꾼다. 조각으로 변경을 남긴다.",
    );
  }
  return errors;
}

function treeDiff(before: Tree, after: Tree): Set<string> {
  const names = new Set([...before.keys(), ...after.keys()]);
  const changed = new Set<string>();
  for (const file of names) {
    if (before.get(file) !== after.get(file)) changed.add(file);
  }
  return changed;
}

function checkVersionPr(input: CheckInput): string[] {
  if (!input.fragmentOrder) return ["버전 PR 검사는 조각 순서가 필요하다."];
  let expected: Tree;
  try {
    expected = applyTree(input.base, input.fragmentOrder);
  } catch (error) {
    return [error instanceof Error ? error.message : String(error)];
  }
  const errors: string[] = [];
  const names = new Set([...expected.keys(), ...input.head.keys()]);
  for (const file of [...names].sort()) {
    if (expected.get(file) !== input.head.get(file)) {
      errors.push(
        `버전 PR 의 변경이 같은 base 의 apply 결과와 다르다: ${file}`,
      );
    }
  }
  if (input.diffPaths) {
    const expectedDiff = treeDiff(input.base, expected);
    const unexpected = input.diffPaths.filter(
      (file) => !expectedDiff.has(file),
    );
    const missing = [...expectedDiff].filter(
      (file) => !input.diffPaths?.includes(file),
    );
    if (unexpected.length > 0 || missing.length > 0) {
      errors.push(
        `버전 PR 은 apply 결과만 담아야 한다: ${[...unexpected, ...missing].sort().join(", ")}`,
      );
    }
  }
  return errors;
}

/** 일반 PR 과 버전 PR 의 규칙을 검사해 실패 사유 목록을 돌려준다. 비면 통과다. */
export function check(input: CheckInput): string[] {
  const versionBranch = input.headRef === VERSION_BRANCH;
  const botAuthor = !!input.bot && input.author === input.bot;
  // 같은 봇이 플러그인 버전 PR 도 연다. 그 PR 은 계약을 바꾸지 않으므로 일반 PR 규칙으로 본다.
  if (botAuthor && input.headRef === PLUGIN_VERSION_BRANCH)
    return checkRegular(input);
  if (versionBranch !== botAuthor) {
    if (versionBranch) return [`${VERSION_BRANCH} 브랜치는 버전 봇만 쓴다.`];
    return [`버전 봇은 ${VERSION_BRANCH} 브랜치로만 PR 을 연다.`];
  }
  if (versionBranch) return checkVersionPr(input);
  return checkRegular(input);
}

function git(args: string[], cwd?: string): string {
  return execFileSync("git", args, {
    cwd,
    encoding: "utf8",
    maxBuffer: 256 * 1024 * 1024,
  });
}

/** 커밋 하나의 `contracts/` 아래 파일을 읽는다. */
export function readTree(rev: string, cwd?: string): Tree {
  const names = git(
    ["ls-tree", "-r", "--name-only", "-z", rev, "--", "contracts"],
    cwd,
  )
    .split("\0")
    .filter((name) => name !== "");
  return new Map(
    names.map((name) => [name, git(["show", `${rev}:${name}`], cwd)]),
  );
}

/**
 * 조각이 main 의 첫 부모 이력에 들어온 순서다. 오래된 커밋이 앞이다.
 * 같은 경로가 지워진 뒤 다시 더해지면 가장 최근 추가 커밋을 쓴다.
 * 같은 커밋에 들어온 조각은 경로 이름 순이다.
 */
export function fragmentOrder(
  rev: string,
  files: readonly string[],
  cwd?: string,
): string[] {
  if (files.length === 0) return [];
  const history = git(["rev-list", "--first-parent", rev], cwd)
    .split("\n")
    .filter((sha) => sha !== "");
  const index = new Map(history.map((sha, at) => [sha, at]));
  const placed = files.map((file) => {
    const log = git(
      [
        "log",
        "--first-parent",
        "-1",
        "--diff-filter=A",
        "--format=%H",
        rev,
        "--",
        file,
      ],
      cwd,
    ).trim();
    const sha = log.split("\n").find((line) => line !== "");
    const at = sha ? index.get(sha) : undefined;
    if (at === undefined)
      throw new Error(`조각이 첫 부모 이력에 없다: ${file}`);
    return { file, at };
  });
  // rev-list 는 새 커밋이 앞이라 인덱스가 작다. 먼저 들어온 조각이 앞에 오게 뒤집는다.
  placed.sort(
    (left, right) => right.at - left.at || left.file.localeCompare(right.file),
  );
  return placed.map((item) => item.file);
}

function option(args: string[], name: string): string | undefined {
  const index = args.indexOf(name);
  if (index < 0) return undefined;
  const value = args[index + 1];
  if (!value || value.startsWith("--")) return undefined;
  return value;
}

function diffNames(base: string, head: string): string[] {
  return git(["diff", "--name-only", "--no-renames", base, head])
    .split("\n")
    .filter((file) => file !== "");
}

function runCheck(rest: string[]): number {
  const base = option(rest, "--base");
  const head = option(rest, "--head");
  if (!base || !head) {
    console.error("--base 와 --head 가 필요하다.");
    return 2;
  }
  const headRef = option(rest, "--head-ref");
  const author = option(rest, "--author");
  const bot = option(rest, "--bot");
  const baseTree = readTree(base);
  const headTree = readTree(head);
  const versionPr = headRef === VERSION_BRANCH && !!bot && author === bot;
  const errors = check({
    base: baseTree,
    head: headTree,
    headRef,
    author,
    bot,
    fragmentOrder: versionPr
      ? fragmentOrder(base, changeFiles(baseTree))
      : undefined,
    diffPaths: versionPr ? diffNames(base, head) : undefined,
  });
  for (const error of errors)
    console.error(`계약 변경 조각 검사 실패: ${error}`);
  if (errors.length === 0) console.log("계약 변경 조각 검사 통과");
  return errors.length === 0 ? 0 : 1;
}

function runApply(): number {
  const tree = readTree("HEAD");
  const fragments = changeFiles(tree);
  if (fragments.length === 0) {
    console.log("적용할 변경 조각이 없다");
    return 0;
  }
  const next = applyTree(tree, fragmentOrder("HEAD", fragments));
  const entry = next.get(ENTRY_FILE);
  if (entry === undefined) throw new Error(`${ENTRY_FILE} 가 없다.`);
  writeFileSync(ENTRY_FILE, entry);
  for (const file of fragments) rmSync(file);
  console.log(`계약 버전을 ${readVersion(entry)} 으로 올렸다.`);
  return 0;
}

function main(args: string[]): number {
  const [command, ...rest] = args;
  try {
    if (command === "check") return runCheck(rest);
    if (command === "apply") return runApply();
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    return 1;
  }
  console.error(
    "사용법: node scripts/contracts/changes.ts check --base <SHA> --head <SHA> [--head-ref <브랜치>] [--author <로그인>] [--bot <로그인>]",
  );
  console.error("       node scripts/contracts/changes.ts apply");
  return 2;
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  process.exitCode = main(process.argv.slice(2));
}
