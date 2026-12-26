import { existsSync, lstatSync, realpathSync } from "node:fs";
import { basename, dirname, join, resolve } from "node:path";

/**
 * 개인 맥락이 저장소에 남지 않도록 쓰려는 경로가 어떤 git 저장소 안이든 거절한다.
 * cwd 와 무관하게 대상 경로 기준으로 판정하고, 확인한 실제 경로를 돌려준다.
 * 실행 공간 이미지에 git 이 없을 수 있어 명령을 부르지 않고 폴더로 본다.
 * `label` 은 오류 문구에서 어느 경로인지 알리는 이름이다.
 */
export function assertOutsideRepository(path: string, label = "--out"): string {
  const target = resolve(path);
  const parent = realpathSync(dirname(target));
  // 이미 있는 symlink 는 저장소 안을 가리킬 수 있어 부모 검사만으로는 알 수 없다.
  const stat = lstatSync(target, { throwIfNoEntry: false });
  if (stat?.isSymbolicLink() || insideRepository(parent))
    throw new Error(
      `${label} 은 저장소 밖 경로여야 한다. 개인 맥락을 저장소에 두지 않는다.`,
    );
  return join(parent, basename(target));
}

/** 이 폴더나 상위 폴더에 `.git` 이 있거나 그 폴더가 작업 트리 없는 저장소이면 참이다. */
function insideRepository(folder: string): boolean {
  for (let current = folder; ; current = dirname(current)) {
    // 워크트리와 서브모듈은 `.git` 이 파일이다. 끊긴 링크여도 저장소로 본다.
    if (lstatSync(join(current, ".git"), { throwIfNoEntry: false }))
      return true;
    if (
      ["HEAD", "objects", "refs"].every((name) =>
        existsSync(join(current, name)),
      )
    )
      return true;
    if (dirname(current) === current) return false;
  }
}
