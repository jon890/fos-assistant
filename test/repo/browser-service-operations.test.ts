import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import {
  OPERATIONS,
  RETRYABLE,
} from "../../browser/service/server/protocol.ts";

/**
 * 브라우저 서비스의 동작 이름과 메서드, 다시 보내도 되는지의 원본은 이미지의 `browser/service/server/protocol.ts` 다.
 * Control Plane 의 `ServiceOperation` 은 그 목록 안의 동작만 같은 값으로 갖는다.
 * 이미지에 없는 동작을 부르거나 다시 보내면 안 되는 동작을 다시 보내는 일을 머지 전에 막는다.
 */
const ROOT = join(import.meta.dirname, "../..");
const ENUM_FILE =
  "backend/core/src/main/java/com/bifos/assistant/browser/service/domain/ServiceOperation.java";

function javaOperations(): Array<{
  name: string;
  method: string;
  retryable: boolean;
}> {
  const source = readFileSync(join(ROOT, ENUM_FILE), "utf8");
  return [
    ...source.matchAll(
      /^\s+[A-Z_]+\("([^"]+)",\s*"([A-Z]+)",\s*(true|false)\)/gm,
    ),
  ].map(([, name, method, retryable]) => ({
    name,
    method,
    retryable: retryable === "true",
  }));
}

test("Control Plane 이 부르는 브라우저 서비스 동작은 이미지가 가진 동작이고 메서드와 다시 보내기가 같다", () => {
  const operations = javaOperations();
  assert.ok(
    operations.length > 0,
    `${ENUM_FILE} 에서 동작을 읽지 못했다. enum 상수의 모양이 바뀌었는지 본다`,
  );
  for (const operation of operations) {
    const name = operation.name as keyof typeof OPERATIONS;
    assert.ok(
      name in OPERATIONS,
      `${operation.name} 은 이미지의 protocol.ts 에 없는 동작이다`,
    );
    assert.equal(
      operation.method,
      OPERATIONS[name],
      `${operation.name} 의 메서드가 이미지와 다르다`,
    );
    assert.equal(
      operation.retryable,
      RETRYABLE[name],
      `${operation.name} 의 다시 보내기가 이미지와 다르다`,
    );
  }
});
