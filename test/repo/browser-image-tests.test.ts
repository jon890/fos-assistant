import assert from "node:assert/strict";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

/** 실제 Chromium 으로 도는 브라우저 테스트는 CI 에서 browser-image.yml 만 돌린다. 목록에서 빠지면 아무 데서도 돌지 않는다. */
const ROOT = join(import.meta.dirname, "../..");
const TESTS = join(ROOT, "browser/tests");
const workflow = readFileSync(
  join(ROOT, ".github/workflows/browser-image.yml"),
  "utf8",
);

test("실제 Chromium 을 쓰는 브라우저 테스트가 browser-image.yml 의 목록에 모두 있고, 없는 파일을 적지 않는다", () => {
  const listed = [...workflow.matchAll(/probe\/tests\/(\S+\.test\.ts)/g)].map(
    ([, file]) => file,
  );
  const using = readdirSync(TESTS, { recursive: true, encoding: "utf8" })
    .filter((file) => file.endsWith(".test.ts"))
    .filter((file) =>
      readFileSync(join(TESTS, file), "utf8").includes("TEST_CHROMIUM"),
    );
  assert.deepEqual(
    using.filter((file) => !listed.includes(file)).sort(),
    [],
    "browser-image.yml 의 테스트 목록에 더한다",
  );
  assert.deepEqual(
    listed.filter((file) => !using.includes(file)).sort(),
    [],
    "browser-image.yml 의 테스트 목록에서 뺀다",
  );
});
