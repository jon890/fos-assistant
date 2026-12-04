#!/usr/bin/env node
// Control Plane 계약의 변경 조각 검사다. 설계는 docs/features/platform/api-contracts/design.md 의 「버전과 변경 기록」 이 갖는다.
//
//   node scripts/contracts/changes.ts check --base <SHA> --head <SHA> [--head-ref <브랜치>]
//
// PR 은 계약(contracts/control-plane/)을 바꿀 때 조각 contracts/changes/<이름>.<major|minor|patch>.md 를 더한다.
// 버전 줄(info.version)과 기록 줄은 버전 PR 만 바꾼다. 버전 PR 과 조각 적용(apply)은 후속 PR 이 더한다.
// unit job 이 의존을 설치하지 않고 돌리므로 Node 내장 모듈만 쓴다.
import { execFileSync } from "node:child_process";
import { pathToFileURL } from "node:url";

export const CONTRACT_PREFIX = "contracts/control-plane/";
export const CHANGES_PREFIX = "contracts/changes/";
export const ENTRY_FILE = `${CONTRACT_PREFIX}openapi.yaml`;
export const VERSION_BRANCH = "contract-version";

const CHANGE_NAME = /^contracts\/changes\/[a-z0-9._-]+\.(?:major|minor|patch)\.md$/;
const RECORD_LINE = /^ {4}\d+\.\d+\.\d+ 은 .+$/;

/** 경로에서 내용으로 가는 표다. `contracts/` 아래 파일만 담는다. */
export type Tree = ReadonlyMap<string, string>;

export interface CheckInput {
  base: Tree;
  head: Tree;
  /** PR 의 head 브랜치 이름. 모르면 비운다. */
  headRef?: string;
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
  const paths = new Set([...base.keys(), ...head.keys()].filter((path) => path.startsWith(prefix)));
  return [...paths].filter((path) => base.get(path) !== head.get(path)).sort();
}

/** 일반 PR 의 규칙을 검사해 실패 사유 목록을 돌려준다. 비면 통과다. */
export function check({ base, head, headRef }: CheckInput): string[] {
  const errors: string[] = [];
  if (headRef === VERSION_BRANCH) {
    errors.push(`${VERSION_BRANCH} 브랜치는 버전 봇의 것이다. 버전 PR 검사는 버전 봇을 더하는 PR 이 넣는다.`);
    return errors;
  }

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
  const changeFiles = changedPaths(base, head, CHANGES_PREFIX);

  for (const path of changeFiles) {
    if (base.has(path)) {
      errors.push(`기존 변경 조각은 지우거나 고칠 수 없다: ${path}`);
    } else if (!CHANGE_NAME.test(path)) {
      errors.push(`조각 이름은 contracts/changes/<이름>.<major|minor|patch>.md 여야 한다: ${path}`);
    } else if ((head.get(path) ?? "").trim() === "") {
      errors.push(`조각 본문이 비었다: ${path}`);
    }
  }
  const added = changeFiles.filter((path) => !base.has(path));
  if (contractChanged.length > 0 && added.length === 0) {
    errors.push(`계약을 바꿨으면 변경 조각을 더해야 한다. 바뀐 파일: ${contractChanged.join(", ")}`);
  }
  if (added.length > 0 && contractChanged.length === 0) {
    errors.push(`계약을 바꾸지 않았는데 변경 조각만 더했다: ${added.join(", ")}`);
  }
  if (readVersion(headEntry) !== readVersion(baseEntry)) {
    errors.push("info.version 은 버전 PR 만 바꾼다. 조각으로 변경을 남긴다.");
  }
  if (readRecordLines(headEntry).join("\n") !== readRecordLines(baseEntry).join("\n")) {
    errors.push("info.description 의 기록 줄은 버전 PR 만 바꾼다. 조각으로 변경을 남긴다.");
  }
  return errors;
}

function git(args: string[]): string {
  return execFileSync("git", args, { encoding: "utf8", maxBuffer: 256 * 1024 * 1024 });
}

/** 커밋 하나의 `contracts/` 아래 파일을 읽는다. */
export function readTree(rev: string): Tree {
  const names = git(["ls-tree", "-r", "--name-only", "-z", rev, "--", "contracts"])
    .split("\0")
    .filter((name) => name !== "");
  return new Map(names.map((name) => [name, git(["show", `${rev}:${name}`])]));
}

function option(args: string[], name: string): string | undefined {
  const index = args.indexOf(name);
  return index >= 0 ? args[index + 1] : undefined;
}

function main(args: string[]): number {
  const [command, ...rest] = args;
  if (command !== "check") {
    console.error("사용법: node scripts/contracts/changes.ts check --base <SHA> --head <SHA> [--head-ref <브랜치>]");
    return 2;
  }
  const base = option(rest, "--base");
  const head = option(rest, "--head");
  if (!base || !head) {
    console.error("--base 와 --head 가 필요하다.");
    return 2;
  }
  const errors = check({ base: readTree(base), head: readTree(head), headRef: option(rest, "--head-ref") });
  for (const error of errors) console.error(`계약 변경 조각 검사 실패: ${error}`);
  if (errors.length === 0) console.log("계약 변경 조각 검사 통과");
  return errors.length === 0 ? 0 : 1;
}

if (process.argv[1] && import.meta.url === pathToFileURL(process.argv[1]).href) {
  process.exitCode = main(process.argv.slice(2));
}
