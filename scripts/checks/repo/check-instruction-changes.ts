#!/usr/bin/env node
// 기준 브랜치에 있는 지시문 변경 파일을 PR 이 고치거나 지웠는지 본다.
// 이미 적용한 변경 파일이 달라지면 서버가 뜨지 않는다. 규칙의 원본은 backend/core/src/main/resources/db/instructions/README.md 의 「코드와 글을 함께 바꿀 때」 다.
//
//   node scripts/checks/repo/check-instruction-changes.ts [기준, 기본 origin/main]
//
// 새 파일을 더하는 것과, 사본의 모양 번호가 따라잡은 변경 파일을 지우는 것, 지시문 하나를 통째로 없애는 것은 통과한다.
// 기준이 비었거나 공통 조상을 찾지 못하면 견줄 수 없으므로 실패한다.
import { execFileSync } from "node:child_process";
import { existsSync, globSync, readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = "backend/core/src/main/resources/db/instructions";
const CHANGES_DIR = `${ROOT}/changes/`;
const OLD_CHANGES_DIR = "instructions/changes/";

function git(cwd: string, ...args: string[]): string {
  return execFileSync("git", args, {
    cwd,
    encoding: "utf8",
    stdio: ["ignore", "pipe", "pipe"],
  });
}

/** 기준과 작업 트리의 공통 조상이다. */
function basePoint(cwd: string, base: string): string {
  try {
    return git(cwd, "merge-base", base, "HEAD").trim();
  } catch (error) {
    const reason = String((error as { stderr?: unknown }).stderr ?? "").trim();
    throw new Error(
      `지시문 변경 파일을 견줄 기준을 찾지 못했다: ${base || "(빈 값)"}${reason && `\n${reason}`}`,
    );
  }
}

/** 지금 작업 트리에 있는 사본의 모양 번호다. 사본이 없으면 0 이다. */
function copyContract(cwd: string, key: string): number {
  const copy = join(cwd, `${ROOT}/${key}.md`);
  if (!existsSync(copy)) return 0;
  const head = /^---\n([^]*?)\n---\n/.exec(readFileSync(copy, "utf8"))?.[1];
  return Number(/^contract: *(\d+)$/m.exec(head ?? "")?.[1] ?? 0);
}

/** 그 지시문의 사본과 변경 파일이 하나도 남지 않았는지다. 선언이 남아 있으면 InstructionCopiesTest 가 잡는다. */
function isRetired(cwd: string, key: string): boolean {
  return (
    !existsSync(join(cwd, `${ROOT}/${key}.md`)) &&
    globSync(`${CHANGES_DIR}${key}/*.md`, { cwd }).length === 0
  );
}

/** 더는 쓰지 않는 변경 파일을 지운 것인지다. 사본이 따라잡았거나 지시문을 통째로 없앤 때다. */
function isUnused(cwd: string, path: string): boolean {
  const [, key, contract] =
    /^([^/]+)\/(\d+)\.md$/.exec(path.slice(CHANGES_DIR.length)) ?? [];
  return (
    key !== undefined &&
    !existsSync(join(cwd, path)) &&
    (copyContract(cwd, key) >= Number(contract) || isRetired(cwd, key))
  );
}

/** 실패 문구 목록이다. 비면 통과다. */
export function run(cwd: string, base: string): string[] {
  // 공통 조상이 이동 전이면 내용과 상대 경로가 모두 같은 이동만 인정한다.
  const fields = git(
    cwd,
    "diff",
    "--name-status",
    "--find-renames=100%",
    "--diff-filter=a",
    "-z",
    basePoint(cwd, base),
    "--",
    OLD_CHANGES_DIR,
    CHANGES_DIR,
  ).split("\0");
  const violations: string[] = [];
  for (let i = 0; i < fields.length - 1;) {
    const status = fields[i++];
    const source = fields[i++];
    const target = status.startsWith("R") ? fields[i++] : undefined;
    if (source.startsWith(OLD_CHANGES_DIR)) {
      const moved = CHANGES_DIR + source.slice(OLD_CHANGES_DIR.length);
      if (status !== "R100" || target !== moved) violations.push(moved);
    } else if (!isUnused(cwd, source)) {
      violations.push(source);
    }
  }
  return violations.map(
    (path) =>
      `이미 main 에 있는 지시문 변경 파일을 ${existsSync(join(cwd, path)) ? "고쳤다" : "지웠다"}. 그대로 배포하면 서버가 뜨지 않을 수 있다. ` +
      `파일을 되돌리고, 더 바꿀 글은 모양 번호를 하나 올린 새 파일로 적는다(${ROOT}/README.md): ${path}`,
  );
}

if (import.meta.main) {
  const base = process.argv[2] ?? "origin/main";
  try {
    const errors = run(process.cwd(), base);
    if (errors.length > 0) throw new Error(errors.join("\n"));
    console.log(`지시문 변경 파일 검사 통과 (기준: ${base})`);
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    process.exitCode = 1;
  }
}
