// 저장소 경로나 폴더의 지금 내용을 짧은 값으로 만든다. 이미지 태그와, 컨테이너를 다시 만들지 정하는 값으로 쓴다.
import { createHash } from "node:crypto";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";

import { ROOT } from "./paths.ts";
import { sh } from "./process.ts";

// connectors/ 바로 아래에서 이미지에 들어가지 않는 폴더다. 묶음 빌더와 같은 목록을 읽는다.
const CONNECTORS_SKIPPED: string[] = JSON.parse(
  readFileSync(
    join(import.meta.dirname, "../../../connectors/core/reserved-dirs.json"),
    "utf8",
  ),
).repository_only;

/**
 * 저장소 경로(폴더나 파일)의 지금 내용을 나타내는 짧은 값이다. 커밋한 내용과 커밋하지 않은 변경을 함께 본다. 이미지 태그로 쓴다.
 * 폴더 바로 아래의 `docs/` 는 이미지에 들어가지 않는 저장소 문서라 뺀다. `connectors` 는 바뀐 점 조각 `changes/` 도 뺀다.
 */
export function contentHash(entries: string[], root = ROOT): string {
  const git = (...args: string[]) => sh("git", args, root);
  const hash = createHash("sha256");
  for (const entry of entries) {
    const skipped = entry === "connectors" ? CONNECTORS_SKIPPED : ["docs"];
    const paths = [
      entry,
      ...skipped.map((name) => `:(exclude)${entry}/${name}`),
    ];
    const committed = `HEAD:${entry}`;
    // `ls-tree` 는 폴더만 받는다. 파일은 blob id 를 쓴다
    hash.update(
      git("cat-file", "-t", committed) === "tree"
        ? git("ls-tree", committed)
            .split("\n")
            .filter((line) => !skipped.includes(line.split("\t")[1]))
            .join("\n")
        : git("rev-parse", committed),
    );
    hash.update(git("diff", "HEAD", "--", ...paths));
    for (const file of git(
      "ls-files",
      "--others",
      "--exclude-standard",
      "--",
      ...paths,
    )
      .split("\n")
      .filter(Boolean)) {
      hash.update(file);
      hash.update(readFileSync(join(root, file)));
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
