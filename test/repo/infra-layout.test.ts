import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import test from "node:test";

/** infra/local 바로 아래에 둘 수 있는 파일이다. 새 파일은 용도에 맞는 하위 폴더에 둔다. */
const LOCAL_ROOT_FILES = [
  "README.md",
  "compose.yml",
  "hermes.Dockerfile",
  "local-stack.test.ts",
  "local-stack.ts",
  "startup.test.ts",
];

function trackedInfraFiles(): string[] {
  return execFileSync("git", ["ls-files", "-z", "--", "infra"], {
    cwd: new URL("../../", import.meta.url),
    encoding: "utf8",
  })
    .split("\0")
    .filter(Boolean);
}

test("infra 아래의 추적 파일은 모두 로컬 검증 스택 폴더 안에 둔다", () => {
  const outsideLocal = trackedInfraFiles().filter(
    (file) => !file.startsWith("infra/local/"),
  );
  assert.deepEqual(outsideLocal, [], "infra 아래에는 infra/local 만 둔다");
});

test("infra/local 바로 아래에는 진입점과 이미지 구성만 두고, 나머지는 용도별 폴더에 둔다", () => {
  const direct = trackedInfraFiles()
    .map((file) => file.slice("infra/local/".length))
    .filter((file) => !file.includes("/"));
  assert.deepEqual(
    direct.sort(),
    LOCAL_ROOT_FILES,
    "새 파일은 infra/local 의 용도별 폴더에 둔다. 폴더의 구분은 infra/local/README.md 의 「파일의 자리」 가 갖는다",
  );
});
