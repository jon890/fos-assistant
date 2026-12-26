/**
 * `connectors/<id>/` 바로 아래 플러그인이 빌드와 묶음 검사 스크립트를 복사해 두지 않는지 본다.
 *
 * 플러그인 이름만 다른 복사본이 플러그인마다 있어 한 가지를 고치려면 모두 고쳐야 했다.
 * 지금은 공용 `connectors/core/bundle/plugin-build.ts` 와 `connectors/core/bundle/plugin-check-bundle.ts` 를 쓰고, 묶음 빌더(`connectors/core/bundle/package.ts`)도
 * `scripts/build.ts` 가 없으면 공용 빌더를 쓴다. 실행 파일을 여럿 만드는 플러그인만 파일마다의 빌드 함수를 `distBuilds` 로 내보내는 `scripts/build.ts` 를 둔다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const ROOT = join(import.meta.dirname, "../..");
const COPIES =
  /^connectors\/[^/]+\/scripts\/(build|check-bundle)\.(?:ts|js|mjs|cjs)$/;

const MULTI_OUTPUT = /^connectors\/[^/]+\/scripts\/build\.ts$/;

/**
 * 바로 아래 플러그인에 둔 복사본마다 공용 스크립트를 쓰라는 문구를 돌려준다.
 * 공용 빌더를 부르면서 `distBuilds` 를 내보내는 build.ts 는 복사본이 아니다.
 */
export function copiedBuildScripts(
  files: readonly string[],
  read: (file: string) => string,
): string[] {
  const multiOutput = (file: string) => {
    if (!MULTI_OUTPUT.test(file)) return false;
    const source = read(file);
    return (
      /^export const distBuilds\b/m.test(source) &&
      source.includes("core/bundle/plugin-build.ts")
    );
  };
  return files
    .filter((file) => COPIES.test(file) && !multiOutput(file))
    .map(
      (file) =>
        `${file}: 공용 connectors/core/bundle/plugin-build.ts 와 connectors/core/bundle/plugin-check-bundle.ts 를 package.json 의 build, check:bundle 에서 부른다`,
    );
}

test("바로 아래 플러그인에 빌드와 묶음 검사 스크립트의 복사본이 없다", () => {
  const problems = copiedBuildScripts(
    trackedWorktreeFiles(ROOT, ["connectors"]),
    (file) => readFileSync(join(ROOT, file), "utf8"),
  );
  assert.deepEqual(problems, [], `복사본이 있다:\n${problems.join("\n")}`);
});

test("복사본만 막고, 공용 빌더로 실행 파일을 여럿 만드는 빌드 스크립트와 다른 스크립트는 통과시킨다", () => {
  const sources: Record<string, string> = {
    "connectors/many/scripts/build.ts":
      'import { buildBundle } from "../../core/bundle/plugin-build.ts";\nexport const distBuilds = {};\n',
    // 공용 빌더를 쓰지 않으면 distBuilds 를 내보내도 복사본이다.
    "connectors/sample/scripts/build.ts": "export const distBuilds = {};\n",
  };
  assert.deepEqual(
    copiedBuildScripts(
      [
        "connectors/sample/scripts/build.ts",
        "connectors/sample/scripts/check-bundle.ts",
        "connectors/sample/scripts/test.ts",
        "connectors/sample/scripts/build.mjs",
        "connectors/many/scripts/build.ts",
        "connectors/core/bundle/plugin-build.ts",
      ],
      (file) => sources[file] ?? "",
    ),
    [
      "connectors/sample/scripts/build.ts: 공용 connectors/core/bundle/plugin-build.ts 와 connectors/core/bundle/plugin-check-bundle.ts 를 package.json 의 build, check:bundle 에서 부른다",
      "connectors/sample/scripts/check-bundle.ts: 공용 connectors/core/bundle/plugin-build.ts 와 connectors/core/bundle/plugin-check-bundle.ts 를 package.json 의 build, check:bundle 에서 부른다",
      "connectors/sample/scripts/build.mjs: 공용 connectors/core/bundle/plugin-build.ts 와 connectors/core/bundle/plugin-check-bundle.ts 를 package.json 의 build, check:bundle 에서 부른다",
    ],
  );
});
