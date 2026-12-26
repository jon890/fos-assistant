import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import { trackedWorktreeFiles } from "./worktree-files.ts";

const root = join(import.meta.dirname, "../..");
const serverConfig = "backend/core/src/main/resources/application.yml";
const webConfig = "web/packages/shared/src/lib/service-time.ts";

test("서비스 시간대를 서버 설정과 화면 공통 모듈에서만 정한다", () => {
  const read = (file: string) => readFileSync(join(root, file), "utf8");
  const serverZone = /service-time:\s*zone:\s*(\S+)/.exec(
    read(serverConfig),
  )?.[1];
  const webZone = /SERVICE_TIME_ZONE = "([^"]+)"/.exec(read(webConfig))?.[1];
  assert.ok(serverZone);
  assert.equal(webZone, serverZone);

  const files = trackedWorktreeFiles(root, [
    "backend/shared/src/main/java",
    "backend/user/src/main/java",
    "backend/core/src/main/java",
    "backend/quality/src/main/java",
    "backend/admin/src/main/java",
    "backend/app/src/main/java",
    "backend/core/src/main/resources",
    "backend/quality/src/main/resources",
    "backend/admin/src/main/resources",
    "backend/app/src/main/resources",
    "web/src",
    "web/packages",
  ]).filter(
    (file) =>
      !/\/db\/(?:migration|comments)\/|\.(?:test|spec)\.[^.]+$/.test(file),
  );
  assert.ok(files.includes(serverConfig) && files.includes(webConfig));

  const violations = files.filter((file) => {
    let contents = read(file);
    if (file === serverConfig)
      contents = contents.replace(`zone: ${serverZone}`, "");
    if (file === webConfig)
      contents = contents.replace(`SERVICE_TIME_ZONE = "${webZone}"`, "");
    return (
      contents.includes(serverZone) ||
      /Asia\/Seoul|\bKST\b|\b9\s+hours?\b|\b9\s*\*\s*60\b|\+09:00|\b(?:ofHours|plusHours|minusHours)\(\s*9\s*\)/.test(
        contents,
      )
    );
  });

  assert.deepEqual(violations, []);
});
