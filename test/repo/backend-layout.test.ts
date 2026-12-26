import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import test from "node:test";

test("이전 backend/src 경로에는 추적 파일을 두지 않는다", () => {
  const tracked = execFileSync("git", ["ls-files", "-z", "--", "backend/src"], {
    cwd: new URL("../../", import.meta.url),
    encoding: "utf8",
  });
  const files = tracked.split("\0").filter(Boolean);
  assert.deepEqual(
    files,
    [],
    `Gradle 이 읽지 않는 파일을 backend 의 shared, user, core, quality, admin, app 모듈 중 소유 모듈로 옮긴다.\n${files.join("\n")}`,
  );
});
