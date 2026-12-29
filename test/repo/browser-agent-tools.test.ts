import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import test from "node:test";
import {
  limits,
  readOnlyOperations,
  texts,
  tools,
} from "../../browser/service/tools/agent-tools.ts";
import { RETRYABLE } from "../../browser/service/server/protocol.ts";
import { render, RESOURCE } from "../../scripts/dev/generate-browser-tools.ts";

const java = (file: string) =>
  readFileSync(
    new URL(
      "../../backend/core/src/main/java/com/bifos/assistant/" + file,
      import.meta.url,
    ),
    "utf8",
  );

test("커밋한 비서 브라우저 도구 리소스가 원본에서 다시 만든 파일과 바이트까지 같다", () => {
  assert.deepEqual(
    readFileSync(RESOURCE),
    Buffer.from(render()),
    "node scripts/dev/generate-browser-tools.ts 로 다시 만든다",
  );
});

test("안전 표와 원본의 화면 도구 이름이 일치하고 읽기 도구는 화면을 바꾸지 않는 서비스 동작만 쓴다", () => {
  const table = java("mcp/domain/BrowserScreenTools.java");
  const toolNames = readFileSync(
    new URL(
      "../../backend/shared/src/main/java/com/bifos/assistant/shared/domain/type/McpToolName.java",
      import.meta.url,
    ),
    "utf8",
  );
  const wires = new Map(
    Array.from(
      toolNames.matchAll(/^\s+(\w+)\("([^"]+)"\)[,;]/gm),
      ([, constant, name]) => [constant, name],
    ),
  );
  const names = new Map(
    Array.from(
      table.matchAll(
        /static final String (\w+) = McpToolName\.(\w+)\.wire\(\);/g,
      ),
      ([, constant, value]) => [constant, wires.get(value)],
    ),
  );
  const rules = new Map(
    Array.from(
      table.matchAll(
        /(\w+), new Rule\(Kind\.(READ|CHANGE), (?:true|false), (?:true|false)\)/g,
      ),
      ([, constant, kind]) => {
        const name = names.get(constant);
        assert.ok(name, constant);
        return [name, kind];
      },
    ),
  );
  assert.deepEqual(
    [...rules.keys()].sort(),
    tools.map(({ name }) => name).sort(),
  );

  const operations = new Set(
    Array.from(
      java("browser/service/domain/ServiceOperation.java").matchAll(
        /^\s+[A-Z_]+\("([^"]+)", "(?:GET|POST)", (?:true|false)\)/gm,
      ),
      ([, name]) => name,
    ),
  );
  const reads = new Set<string>(readOnlyOperations);
  for (const operation of readOnlyOperations) {
    assert.equal(RETRYABLE[operation], true, operation);
  }
  for (const tool of tools) {
    assert.ok(tool.operations.length > 0, tool.name);
    for (const operation of tool.operations) {
      assert.ok(operations.has(operation), `${tool.name}: ${operation}`);
    }
    assert.equal(
      rules.get(tool.name) === "READ",
      tool.operations.every((operation) => reads.has(operation)),
      tool.name,
    );
  }
});

test("Java 에서 지키는 인자 상한과 결과 글 번호가 원본과 일치한다", () => {
  const parser = [
    "mcp/application/McpBrowserTabTools.java",
    "mcp/browser/application/dto/MoneyPress.java",
  ]
    .map(java)
    .join("\n");
  for (const [name, limit] of Object.entries(limits)) {
    const actual = parser.match(
      new RegExp(`int MAX_${name.toUpperCase()} = ([0-9_]+);`),
    )?.[1];
    assert.equal(Number(actual?.replaceAll("_", "")), limit, name);
  }
  const keys = Array.from(
    java("mcp/domain/BrowserToolText.java").matchAll(
      /^\s+[A-Z_]+\("([^"]+)"/gm,
    ),
    ([, key]) => key,
  );
  assert.deepEqual(keys.sort(), Object.keys(texts).sort());
});
