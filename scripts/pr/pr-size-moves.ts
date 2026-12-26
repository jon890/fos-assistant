// 옮기기만 한 파일을 고른다. PR 크기를 재는 pr-size.mjs 가 이 파일을 줄과 파일 수에서 뺀다.
import { readDiff } from "./review-range.ts";

// 파일 종류마다 옮길 때 따라 바뀌는 줄. 한 줄에 다른 문장이 붙으면 맞지 않는다.
const IMPORT_LINES: [RegExp, RegExp][] = [
  [/\.(java|kts?)$/, /^(package|import)\s+[\w.*\s]+;?$/],
  [
    /\.[cm]?[jt]sx?$/,
    /^((import\s[^;]*|\}\s*)from\s+(["'])[^"']+\3|import\s+(["'])[^"']+\4);?$/,
  ],
  [/\.py$/, /^(from\s+[\w.]+\s+)?import\s+[\w.,*()\s]+$/],
];

function importOnly(path: string, lines: string[]): boolean {
  const pattern = IMPORT_LINES.find(([file]) => file.test(path))?.[1];
  const written = lines.map((line) => line.trim()).filter(Boolean);
  return (
    pattern !== undefined &&
    written.length > 0 &&
    written.every((line) => pattern.test(line))
  );
}

/**
 * 옮기기만 한 파일의 새 경로. 내용이 그대로이거나 package 와 import 줄만 바뀐 이동이다.
 * 이동이 있으면 옮긴 것을 부르느라 import 줄만 바뀐 파일도 같은 이동으로 본다.
 * status 는 새 경로마다의 `git diff --name-status` 표시다.
 */
export function movedFiles(
  from: string,
  head: string,
  status: Map<string, string>,
  cwd = ".",
): Set<string> {
  const renamed = [...status].filter(([, mark]) => mark.startsWith("R"));
  const moved = new Set(
    renamed.filter(([, mark]) => mark === "R100").map(([path]) => path),
  );
  if (renamed.length === 0) return moved;
  for (const { path, hunks } of readDiff(cwd, from, head)) {
    if (!/^[RM]/.test(status.get(path) ?? "")) continue;
    const changed = hunks.flat().filter(({ kind }) => kind !== " ");
    if (
      importOnly(
        path,
        changed.map(({ text }) => text),
      )
    )
      moved.add(path);
  }
  return moved;
}
