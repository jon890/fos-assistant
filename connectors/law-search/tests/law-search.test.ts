// 원격 서버라 띄울 코드가 없다. 우리가 여는 범위와 연결 방법이 정한 대로인지만 본다. 실제 서버에는 접속하지 않는다.
import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(import.meta.dir, "..");
const json = (name: string) =>
  JSON.parse(readFileSync(join(ROOT, name), "utf8"));
const declared = json("assistant.json");

test("정한 열두 도구만 열고 나머지는 거절한다", () => {
  expect(Object.keys(declared.tools).sort()).toEqual([
    "explain_legal_term",
    "get_article",
    "get_article_list",
    "get_attached_form",
    "get_law_info",
    "get_penalties",
    "get_precedent",
    "search_articles_in_law",
    "search_law_name",
    "search_precedent",
    "search_situation",
    "verify_citations",
  ]);
  expect(declared.default_tool_policy).toBe("deny");
});

test("서버가 읽기 표시를 주지 않아 도구마다 읽기라고 적는다", () => {
  for (const tool of Object.values(declared.tools))
    expect(tool).toMatchObject({ risk: "READ", unmarked_read: true });
  for (const tool of json("tests/server-tools.json").tools)
    expect(tool).not.toHaveProperty("annotations");
});

test("법제처 공식 서버에 칸과 단추, 확인 도구 없이 붙는다", () => {
  expect(json(".mcp.json").mcpServers["law-search"]).toEqual({
    type: "http",
    url: "https://www.law.go.kr/lawmcp",
  });
  expect(declared.fields).toEqual([]);
  expect(declared.login).toBe("none");
  for (const key of ["verify", "oauth", "headers"])
    expect(declared).not.toHaveProperty(key);
});
