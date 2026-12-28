// 원격 서버라 띄울 코드가 없다. 우리가 여는 범위와 연결 방법, 스킬이 정한 대로인지만 본다.
// server-tools.json 은 로그인 없이 받은 공식 서버의 도구 목록(2026-12-28)에서 설명을 뺀 것이다. 실제 서버에는 접속하지 않는다.
import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(import.meta.dir, "..");
const json = (name: string) =>
  JSON.parse(readFileSync(join(ROOT, name), "utf8"));
const declared = json("assistant.json");

test("읽기 둘과 줄 추가만 열고 서버의 나머지 도구는 거절한다", () => {
  expect(Object.keys(declared.tools).sort()).toEqual([
    "append_values",
    "get_spreadsheet",
    "get_values",
  ]);
  expect(declared.default_tool_policy).toBe("deny");
  const closed = json("tests/server-tools.json")
    .tools.map((tool: { name: string }) => tool.name)
    .filter((name: string) => !(name in declared.tools));
  expect(closed).toEqual([
    "batch_clear_values",
    "copy_sheet_to_another_spreadsheet",
    "insert_dimension",
    "update_formulas",
    "update_spreadsheet",
    "update_values",
  ]);
});

test("줄 추가는 묻지 않는 쓰기이고 수식을 막으며 예약 작업에는 정한 시트에만 연다", () => {
  const { append_values: append, ...reads } = declared.tools;
  expect(append).toMatchObject({
    risk: "WRITE",
    outbound: false,
    formula_free: "values",
  });
  expect(append.scheduled_write).toEqual({
    items: "range",
    target: "spreadsheetId",
    target_link: "https://docs.google.com/spreadsheets/d/{target}/edit",
  });
  for (const tool of Object.values<{ risk: string }>(reads))
    expect(tool.risk).toBe("READ");
});

test("공식 서버에 단추로만 연결하고 시트 권한 하나만 받는다", () => {
  expect(json(".mcp.json").mcpServers["google-sheets"]).toEqual({
    type: "http",
    url: "https://sheetsmcp.googleapis.com/mcp/v1",
  });
  expect(declared.oauth).toEqual({
    provider: "google-agent",
    scopes: ["https://www.googleapis.com/auth/spreadsheets"],
  });
  expect(declared.fields).toEqual([]);
  // docs.google.com 은 문서와 설문도 함께 써서 맡는 사이트로 적으면 그 화면까지 열리지 않는다.
  for (const key of ["verify", "headers", "owned_sites"])
    expect(declared).not.toHaveProperty(key);
});
