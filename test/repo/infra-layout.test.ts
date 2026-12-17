import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import test from "node:test";

test("infra 아래의 추적 파일은 모두 로컬 검증 스택 폴더 안에 둔다", () => {
  const tracked = execFileSync("git", ["ls-files", "-z", "--", "infra"], {
    cwd: new URL("../../", import.meta.url),
    encoding: "utf8",
  });
  const outsideLocal = tracked
    .split("\0")
    .filter((file) => file && !file.startsWith("infra/local/"));
  assert.deepEqual(outsideLocal, [], "infra 아래에는 infra/local 만 둔다");
});
