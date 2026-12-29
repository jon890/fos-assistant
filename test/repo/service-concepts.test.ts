// 서비스 개념 목록이 가리키는 화면 주소와 도구 이름이 실제로 있는지 본다(스펙 docs/features/agent/service-concepts/spec.md DECISION18, REQ2).
// 화면 이름이나 주소, 도구 이름을 바꾸는 PR 은 이 검사에 걸려 목록을 함께 고친다.
import assert from "node:assert/strict";
import { existsSync, readdirSync, readFileSync, statSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

const REPO_ROOT = join(import.meta.dirname, "../../");
/** 새 DB 를 처음 채우는 글의 변경 파일이다. 관리자가 화면에서 고친 글은 DB 에만 있어 여기서 보지 못한다. */
const CONCEPTS =
  "backend/core/src/main/resources/db/instructions/changes/service-concepts";
const APP = "web/src/app";
const MCP_TOOL_NAMES = "backend/core/src/test/resources/mcp/tool-names.txt";

function read(relative: string): string {
  return readFileSync(join(REPO_ROOT, relative), "utf8");
}

/**
 * 변경 파일을 차례로 적용한 글이다. 첫 파일은 전체 글이고, 다음 파일은 앞 문장과 뒤 문장의 짝이다.
 * 꼴은 `backend/core/src/main/resources/db/instructions/README.md` 가 갖고, 서버에서는 `InstructionChange` 가 같은 규칙으로 적용한다.
 */
export function applyChanges(sources: string[]): string {
  const [first, ...later] = sources.map((source) => {
    const body = /^---\n[\s\S]*?\n---\n([\s\S]+)$/.exec(source)?.[1];
    assert.ok(body, "변경 파일의 머리를 읽지 못했다");
    return body.trim();
  });
  assert.ok(first, "변경 파일이 없다");
  return later.reduce((text, change) => {
    const pair =
      /<<< 앞(?: guard\nkeeps: [^\n]+)?\n([\s\S]*?)\n=== 뒤\n(?:([\s\S]*?)\n)??>>>(?:\n+|$)/g;
    const rest = change.replace(pair, (_, before: string, after = "") => {
      const parts = text.split(before);
      assert.equal(parts.length, 2, "바꿀 문장이 앞 글에 꼭 한 번 나와야 한다");
      text = parts.join(after);
      return "";
    });
    assert.equal(rest, "", "변경 파일의 짝을 읽지 못했다");
    return text;
  }, first);
}

/** 새 DB 를 처음 채우는 개념 목록의 지금 글이다. */
function concepts(): string {
  const files = readdirSync(join(REPO_ROOT, CONCEPTS)).sort(
    (a, b) => parseInt(a, 10) - parseInt(b, 10),
  );
  return applyChanges(files.map((file) => read(`${CONCEPTS}/${file}`)));
}

/** 개념 목록 글 안의 서비스 안 주소다. 질의 문자열은 뗀다. */
export function conceptPaths(source: string): string[] {
  const found = new Set<string>();
  for (const match of source.matchAll(
    /(?<![\w/.])(\/[a-z][a-z0-9/_\-{}<>]*)(?:\?[^\s,.]*)?/g,
  ))
    found.add(match[1].replace(/\/$/, ""));
  return [...found];
}

/** 주소 하나가 `web/src/app` 의 경로와 맞는가. `{id}` 나 `<code>` 같은 틀 자리는 동적 경로 폴더(`[id]`)와 맞춘다. */
export function routeExists(appRoot: string, path: string): boolean {
  let dir = appRoot;
  for (const segment of path.split("/").filter(Boolean)) {
    const exact = join(dir, segment);
    if (
      !/^[{<].*[}>]$/.test(segment) &&
      existsSync(exact) &&
      statSync(exact).isDirectory()
    ) {
      dir = exact;
      continue;
    }
    const dynamic = readdirSync(dir).find(
      (name) =>
        /^\[[^\]]+\]$/.test(name) && statSync(join(dir, name)).isDirectory(),
    );
    if (!dynamic) return false;
    dir = join(dir, dynamic);
  }
  return existsSync(join(dir, "page.tsx"));
}

/** 비서가 받는 Control Plane 도구 이름이다. 이 기준값이 실제 목록과 같은지는 backend 의 `McpToolListTest` 가 본다. */
function mcpToolNames(): Set<string> {
  return new Set(read(MCP_TOOL_NAMES).trim().split("\n"));
}

test("개념 목록의 화면 주소는 모두 web/src/app 의 화면이다", () => {
  const paths = conceptPaths(concepts());
  assert.ok(paths.length > 0, "주소를 찾지 못했다");
  for (const path of paths)
    assert.ok(routeExists(join(REPO_ROOT, APP), path), `${path} 화면이 없다`);
});

test("개념 목록이 이름으로 부르는 Control Plane 도구는 모두 도구 목록에 있다", () => {
  const block = concepts();
  const named = [
    ...new Set(
      [
        ...block.matchAll(
          /\b([a-z]+(?:_[a-z]+)*_(?:list|propose|put|remember|delegate|create|delete|done|forget|attach))\b/g,
        ),
      ].map((match) => match[1]),
    ),
  ];
  const tools = mcpToolNames();
  assert.ok(named.length > 0, "도구 이름을 찾지 못했다");
  for (const name of named) assert.ok(tools.has(name), `${name} 도구가 없다`);
});

test("개념 목록에 사용량이 없고, 모델 단계나 에이전트를 바꾸는 도구가 없다", () => {
  assert.ok(!concepts().includes("사용량"));
  assert.ok(!concepts().includes("/usage"));
  const changing = [...mcpToolNames()].filter((name) =>
    /tier|model/.test(name),
  );
  assert.deepEqual(changing, []);
});

test("주소 맞추기는 질의 문자열을 떼고 틀 자리를 동적 경로와 맞춘다", () => {
  assert.deepEqual(
    conceptPaths(
      "/new?agent=<code> 와 /tasks/new, /connections/{id}.\n11/20 은 아니다",
    ),
    ["/new", "/tasks/new", "/connections/{id}"],
  );
  const app = join(REPO_ROOT, APP);
  assert.ok(routeExists(app, "/connections/{id}"));
  assert.ok(!routeExists(app, "/no-such-screen"));
});

test("변경 파일은 번호 순서로 적용돼 나중 파일이 적은 주소와 도구 이름도 검사를 받는다", () => {
  const first = "---\nkey: a\ncontract: 1\n---\n/files 를 연다.\n끝";
  const second =
    "---\nkey: a\ncontract: 2\n---\n<<< 앞\n/files 를 연다.\n=== 뒤\n/no-such-screen 을 연다.\n>>>\n";
  const text = applyChanges([first, second]);

  assert.equal(text, "/no-such-screen 을 연다.\n끝");
  assert.deepEqual(conceptPaths(text), ["/no-such-screen"]);
  assert.throws(() => applyChanges([first, second, second]), /꼭 한 번/);
});
