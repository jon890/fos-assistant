// 코드 규칙: rule-42. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { join } from "node:path";
import test from "node:test";
import {
  checkFileLengths,
  HELP,
} from "../../scripts/checks/check-file-length.ts";

test("저장소의 새 소스 파일은 500줄을 넘지 않고 이미 큰 파일은 기준보다 커지지 않는다", (t) => {
  const { errors, notices, checked } = checkFileLengths(
    join(import.meta.dirname, "../.."),
  );
  for (const notice of notices) t.diagnostic(`알림: ${notice}`);
  assert.ok(checked > 0, "검사할 소스 파일을 찾지 못했다");
  assert.deepEqual(errors, [], `${errors.join("\n")}\n${HELP}`);
});
