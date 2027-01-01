// 로컬 산출물의 원본과 캐시 태그를 함께 정한다.
import { ROOT } from "./paths.ts";
import { sh } from "./process.ts";

export type SourceBuild = { sourceTag: string; sourceCommit: string };

/** 커밋하지 않은 변경이 있으면 빌드 원본을 한 커밋으로 나타낼 수 없다. */
export function cleanSourceCommit(root = ROOT): string {
  const commit = sh("git", ["rev-parse", "HEAD"], root);
  const changes = sh(
    "git",
    [
      "status",
      "--porcelain=v1",
      "--untracked-files=normal",
      "--ignore-submodules=none",
    ],
    root,
  );
  return changes === "" ? commit : "";
}

/** 내용이 같아도 다른 커밋의 산출물이나 전에 커밋 값을 넣지 않은 산출물을 다시 쓰지 않는다. */
export function sourceBuild(contentTag: string, root = ROOT): SourceBuild {
  const sourceCommit = cleanSourceCommit(root);
  return {
    sourceTag: `${contentTag}-${sourceCommit || "unknown"}`,
    sourceCommit,
  };
}
