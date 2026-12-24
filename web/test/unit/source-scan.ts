import assert from "node:assert/strict";
import { readdir, readFile } from "node:fs/promises";
import { join, relative } from "node:path";

export const WEB_ROOT = join(import.meta.dirname, "../..");

/** 앱과 패키지의 TypeScript 파일이다. */
export async function sourceFiles(webRoot: string): Promise<string[]> {
  const packages = join(webRoot, "packages");
  const members = await readdir(packages, { withFileTypes: true });
  const roots = [
    join(webRoot, "src"),
    ...members
      .filter((entry) => entry.isDirectory())
      .map((entry) => join(packages, entry.name, "src")),
  ];
  return (
    await Promise.all(
      roots.map(async (root) => {
        const entries = await readdir(root, {
          recursive: true,
          withFileTypes: true,
        });
        const files = entries
          .filter((entry) => entry.isFile() && /\.tsx?$/.test(entry.name))
          .map((entry) => join(entry.parentPath, entry.name));
        assert.notEqual(
          files.length,
          0,
          `${relative(webRoot, root)} 에서 .ts 와 .tsx 파일을 찾지 못했다`,
        );
        return files;
      }),
    )
  ).flat();
}

/** 앱과 패키지의 TypeScript 소스를 줄 단위로 검사한다. `allowed` 는 걸린 낱말과 그 바로 윗줄을 받는다. */
export async function findInSources(
  pattern: RegExp,
  {
    allowed = () => false,
    webRoot = WEB_ROOT,
  }: {
    allowed?: (match: RegExpMatchArray, previousLine: string) => boolean;
    webRoot?: string;
  } = {},
): Promise<string[]> {
  const found: string[] = [];
  for (const file of await sourceFiles(webRoot)) {
    const lines = (await readFile(file, "utf-8")).split("\n");
    lines.forEach((line, index) => {
      for (const match of line.matchAll(pattern)) {
        if (!allowed(match, lines[index - 1] ?? ""))
          found.push(`${relative(webRoot, file)}:${index + 1} ${match[0]}`);
      }
    });
  }
  return found;
}
