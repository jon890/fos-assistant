/**
 * 선언하지 않은 예외가 모델에게는 `NAVER_SHOPPING_UNAVAILABLE` 로만 가고, 표준 오류에는 도구 이름과 예외 종류를 담은
 * `unknown` 단계 진단 줄이 남는지 본다. 선언한 오류는 지금처럼 줄을 더하지 않는다.
 */
import { afterEach, beforeEach, expect, test } from "bun:test";
import { guard, logStartFailure, ToolError } from "../src/errors.ts";

let written: string[] = [];
const originalWrite = process.stderr.write;

beforeEach(() => {
  written = [];
  process.stderr.write = ((chunk: unknown) => {
    written.push(String(chunk));
    return true;
  }) as typeof process.stderr.write;
});

afterEach(() => {
  process.stderr.write = originalWrite;
});

const SECRET = "https://smartstore.naver.com/secret-path";

function entries() {
  const lines = written
    .join("")
    .split("\n")
    .filter((line) => line.includes("naver_shopping_diagnostic"));
  for (const line of lines) expect(line).not.toContain(SECRET);
  return lines.map((line) => JSON.parse(line).naver_shopping_diagnostic);
}

test("모르는 예외는 NAVER_SHOPPING_UNAVAILABLE 로 접고 unknown 단계와 예외 종류를 남긴다", async () => {
  const result = await guard("search_products", async () => {
    throw new TypeError(SECRET);
  });
  expect(JSON.parse(result.content[0]!.text)).toEqual({
    error: { code: "NAVER_SHOPPING_UNAVAILABLE" },
  });
  expect(entries()).toEqual([
    {
      tool: "search_products",
      stage: "unknown",
      missing: [],
      code: "typeerror",
    },
  ]);
});

test("선언한 오류는 진단 줄을 더하지 않는다", async () => {
  const result = await guard("search_products", async () => {
    throw new ToolError("NAVER_SHOPPING_NOT_FOUND");
  });
  expect(JSON.parse(result.content[0]!.text)).toEqual({
    error: { code: "NAVER_SHOPPING_NOT_FOUND" },
  });
  expect(entries()).toEqual([]);
});

test("서버 시작 실패는 고정 코드 줄 뒤에 start 단계와 예외 종류만 남긴다", () => {
  logStartFailure(new TypeError(SECRET));
  expect(written[0]).toBe("NAVER_SHOPPING_MCP_START_FAILED\n");
  expect(entries()).toEqual([
    { tool: "server", stage: "start", missing: [], code: "typeerror" },
  ]);
});
