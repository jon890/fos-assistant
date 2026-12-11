#!/usr/bin/env node
// 열린 버전 PR 가운데 이 저장소의 contract-version 브랜치이면서 봇이 연 것만 고른다.
// 다른 저장소의 같은 이름 브랜치는 여기서 연 PR 로 세지 않는다.
import { readFileSync } from "node:fs";
import { pathToFileURL } from "node:url";

export interface ListedPull {
  number: number;
  author?: { login?: string };
  headRepositoryOwner?: { login?: string };
  isCrossRepository?: boolean;
}

/**
 * GitHub App 봇 작성자의 두 표기를 같은 봇으로 본다.
 * REST API 는 `<slug>[bot]` 로, `gh pr list --json author` 는 `app/<slug>` 로 돌려준다.
 */
export function isSameBot(actual: string | undefined, login: string): boolean {
  if (!actual) return false;
  if (actual === login) return true;
  const slug = login.endsWith("[bot]") ? login.slice(0, -"[bot]".length) : null;
  return slug !== null && slug !== "" && actual === `app/${slug}`;
}

/** 이 저장소 소유 브랜치와 봇 작성자가 함께 맞는 열린 PR 번호. 없으면 null. */
export function selectVersionPr(
  pulls: readonly ListedPull[],
  owner: string,
  login: string,
): number | null {
  for (const pull of pulls) {
    if (!isSameBot(pull.author?.login, login)) continue;
    if (pull.headRepositoryOwner?.login !== owner) continue;
    if (pull.isCrossRepository === true) continue;
    return pull.number;
  }
  return null;
}

function option(args: string[], name: string): string | undefined {
  const index = args.indexOf(name);
  if (index < 0) return undefined;
  const value = args[index + 1];
  if (!value || value.startsWith("--")) return undefined;
  return value;
}

function main(args: string[]): number {
  const owner = option(args, "--owner");
  const login = option(args, "--author");
  if (!owner || !login) {
    console.error(
      "사용법: node scripts/contracts/version-pr.ts --owner <소유자> --author <로그인>",
    );
    return 2;
  }
  try {
    const pulls = JSON.parse(readFileSync(0, "utf8")) as ListedPull[];
    const number = selectVersionPr(pulls, owner, login);
    if (number !== null) console.log(String(number));
    return 0;
  } catch (error) {
    console.error(error instanceof Error ? error.message : String(error));
    return 1;
  }
}

if (
  process.argv[1] &&
  import.meta.url === pathToFileURL(process.argv[1]).href
) {
  process.exitCode = main(process.argv.slice(2));
}
