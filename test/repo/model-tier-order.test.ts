import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

/**
 * 커리어 실행기의 모델 단계 순서는 실행 기록 `ModelTier` enum 과 같다.
 * 이름만 바뀌고 단계가 같으면 더 높은 모델이 아니다.
 */
const ROOT = join(import.meta.dirname, "../..");

function enumNames(source: string): string[] {
  const body = source.slice(
    source.indexOf("enum ModelTier"),
    source.indexOf("}", source.indexOf("enum ModelTier")),
  );
  return [...body.matchAll(/^\s+([A-Z_]+),?$/gm)].map((match) => match[1]!);
}

function runnerOrder(source: string): string[] {
  const body = source.slice(
    source.indexOf("export const MODEL_TIER_ORDER"),
    source.indexOf("] as const"),
  );
  return [...body.matchAll(/"([A-Z_]+)"/g)].map((match) => match[1]!);
}

test("커리어 실행기의 모델 단계 순서는 ModelTier enum 과 같다", () => {
  const java = readFileSync(
    join(
      ROOT,
      "backend/core/src/main/java/com/bifos/assistant/model/domain/type/ModelTier.java",
    ),
    "utf8",
  );
  const runner = readFileSync(
    join(
      ROOT,
      "connectors/career/runner/lib/career-store/positions/model-tier.ts",
    ),
    "utf8",
  );
  const names = enumNames(java);
  assert.deepEqual(runnerOrder(runner), names);
  assert.ok(names.length >= 2);
});
