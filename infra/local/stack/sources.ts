// Hermes 연동의 고정 버전을 읽고 그 commit 의 원본을 데이터 자리에 받는다.
import { existsSync, mkdirSync, readFileSync } from "node:fs";
import { join } from "node:path";

import { PATHS, ROOT } from "./paths.ts";
import { StackError, log, sh } from "./process.ts";

/** Hermes 연동 기준 버전이다. hermes/tests/hermes_contract.py 가 원본이다. */
export function hermesPins(): {
  version: string;
  commit: string;
  providerRepo: string;
  providerCommit: string;
} {
  const text = readFileSync(
    join(ROOT, "hermes/tests/hermes_contract.py"),
    "utf-8",
  );
  const pick = (name: string) => {
    const match = text.match(new RegExp(`^${name} = "([^"]+)"`, "m"));
    if (!match)
      throw new StackError(`hermes_contract.py 에서 ${name} 를 읽지 못했다`);
    return match[1];
  };
  return {
    version: pick("HERMES_VERSION"),
    commit: pick("HERMES_COMMIT"),
    providerRepo: pick("PROVIDER_PLUGIN_REPOSITORY"),
    providerCommit: pick("PROVIDER_PLUGIN_COMMIT"),
  };
}

/** 고정 commit 의 원본을 데이터 자리에 받는다. 이미 그 commit 이면 그대로 둔다. */
export function checkout(name: string, repo: string, commit: string): void {
  const dir = join(PATHS.src, name);
  if (
    existsSync(join(dir, ".git")) &&
    sh("git", ["-C", dir, "rev-parse", "HEAD"]) === commit
  )
    return;
  mkdirSync(dir, { recursive: true });
  if (!existsSync(join(dir, ".git"))) sh("git", ["init", "-q", dir]);
  log(`${name} 원본을 ${commit.slice(0, 12)} 로 받는다`);
  sh("git", ["-C", dir, "fetch", "-q", "--depth", "1", repo, commit]);
  sh("git", ["-C", dir, "checkout", "-q", "--detach", "FETCH_HEAD"]);
}
