import { execFileSync } from "node:child_process";
import { existsSync } from "node:fs";
import { join } from "node:path";

/** 인덱스에서 추적 중이고 작업 트리에서 읽을 수 있는 파일을 고른다. */
export function trackedWorktreeFiles(
  root: string,
  paths: string[],
  skipSymlinks = false,
): string[] {
  const output = execFileSync(
    "git",
    ["ls-files", "-z", "--stage", "--", ...paths],
    {
      cwd: root,
      encoding: "utf8",
      maxBuffer: 64 * 1024 * 1024,
    },
  );
  const files = new Set<string>();
  for (const row of output.split("\0")) {
    const separator = row.indexOf("\t");
    if (separator < 0) continue;
    if (skipSymlinks && row.startsWith("120000 ")) continue;
    const file = row.slice(separator + 1);
    if (existsSync(join(root, file))) files.add(file);
  }
  return [...files];
}
