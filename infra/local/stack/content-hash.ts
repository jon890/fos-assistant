// 저장소 경로나 폴더의 지금 내용을 짧은 값으로 만든다. 이미지 태그와, 컨테이너를 다시 만들지 정하는 값으로 쓴다.
import { createHash } from "node:crypto";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

import { ROOT } from "./paths.ts";
import { sh } from "./process.ts";

/**
 * 저장소 경로의 지금 내용을 나타내는 짧은 값이다. 커밋한 tree 와 커밋하지 않은 변경을 함께 본다. 이미지 태그로 쓴다.
 * 바로 아래 `docs/` 는 이미지에 들어가지 않는 저장소 문서라 뺀다.
 */
export function contentHash(dirs: string[]): string {
  const hash = createHash("sha256");
  for (const dir of dirs) {
    const paths = [dir, `:(exclude)${dir}/docs`];
    hash.update(
      sh("git", ["ls-tree", `HEAD:${dir}`])
        .split("\n")
        .filter((line) => !line.endsWith("\tdocs"))
        .join("\n"),
    );
    hash.update(sh("git", ["diff", "HEAD", "--", ...paths]));
    for (const file of sh("git", [
      "ls-files",
      "--others",
      "--exclude-standard",
      "--",
      ...paths,
    ])
      .split("\n")
      .filter(Boolean)) {
      hash.update(file);
      hash.update(readFileSync(join(ROOT, file)));
    }
  }
  return hash.digest("hex").slice(0, 12);
}

/** 폴더 안 파일의 이름과 내용으로 만든 짧은 값이다. 바뀌면 그 폴더를 읽는 컨테이너를 다시 만든다. */
export function treeHash(dir: string): string {
  const hash = createHash("sha256");
  const files = readdirSync(dir, { recursive: true, withFileTypes: true })
    .filter((e) => e.isFile())
    .map((e) => join(e.parentPath, e.name))
    .sort();
  for (const file of files) {
    hash.update(file.slice(dir.length));
    hash.update(readFileSync(file));
  }
  return hash.digest("hex").slice(0, 16);
}
