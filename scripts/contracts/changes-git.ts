import { execFileSync } from "node:child_process";
import type { Tree } from "./changes.ts";
export function git(args: string[], cwd?: string): string {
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
