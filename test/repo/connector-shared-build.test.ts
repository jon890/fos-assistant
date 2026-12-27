/**
 * `connectors/<id>/` 바로 아래 플러그인이 빌드와 묶음 검사 스크립트를 복사해 두지 않는지 본다.
 *
 * 플러그인 이름만 다른 복사본이 플러그인마다 있어 한 가지를 고치려면 모두 고쳐야 했다.
 * 지금은 공용 `connectors/core/bundle/plugin-build.ts` 와 `connectors/core/bundle/plugin-check-bundle.ts` 를 쓰고, 묶음 빌더(`connectors/core/bundle/package.ts`)도
 * 같은 빌더를 쓴다. 실행 파일을 더 만드는 플러그인도 스크립트를 두지 않고 `package.json` 의 `extraBundles` 에 이름과 시작 위치, 의존성 폴더만 적는다.
 */
import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const COPIES =
  /^connectors\/[^/]+\/scripts\/(build|check-bundle)\.(?:ts|js|mjs|cjs)$/;

/** 바로 아래 플러그인에 둔 복사본마다 공용 스크립트를 쓰라는 문구를 돌려준다. */
export function copiedBuildScripts(files: readonly string[]): string[] {
  return files
    .filter((file) => COPIES.test(file))
    .map(
      (file) =>
        `${file}: 공용 connectors/core/bundle/plugin-build.ts 와 connectors/core/bundle/plugin-check-bundle.ts 를 package.json 의 build, check:bundle 에서 부른다`,
    );
}

test("바로 아래 플러그인에 빌드와 묶음 검사 스크립트의 복사본이 없다", () => {
  const problems = copiedBuildScripts(
    trackedWorktreeFiles(ROOT, ["connectors"]),
  );
  assert.deepEqual(problems, [], `복사본이 있다:\n${problems.join("\n")}`);
});

test("플러그인의 빌드와 묶음 검사 스크립트를 막고 다른 스크립트와 공용 빌더는 통과시킨다", () => {
  assert.deepEqual(
    copiedBuildScripts([
      "connectors/sample/scripts/build.ts",
      "connectors/sample/scripts/check-bundle.ts",
      "connectors/sample/scripts/test.ts",
      "connectors/sample/scripts/build.mjs",
      "connectors/core/bundle/plugin-build.ts",
    ]).map((problem) => problem.split(":")[0]),
    [
      "connectors/sample/scripts/build.ts",
      "connectors/sample/scripts/check-bundle.ts",
      "connectors/sample/scripts/build.mjs",
    ],
  );
});
