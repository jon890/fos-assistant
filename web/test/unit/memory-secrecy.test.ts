// 코드 규칙: rule-48. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { readdirSync, readFileSync, statSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

const WEB_SRC = join(import.meta.dirname, "../../src");
const MEMORY_API = join(import.meta.dirname, "../../packages/shared/src/lib/memory-api.ts");

/** 문서 본문을 다루는 파일이다. 새 파일이 생기면 여기에 더한다. */
const SECRET_FILES = [
  "app/api/memory-documents/route.ts",
  "app/api/memory-documents/[id]/route.ts",
  "app/api/memory-collections/route.ts",
  "lib/memory-document.ts",
];

function sourcesUnder(directory: string): string[] {
  return readdirSync(directory).flatMap((name) => {
    const path = join(directory, name);
    return statSync(path).isDirectory() ? sourcesUnder(path) : [path];
  });
}

const SECRET_SOURCES = [
  MEMORY_API,
  ...SECRET_FILES.map((file) => join(WEB_SRC, file)),
  ...sourcesUnder(join(WEB_SRC, "components/memory")),
];

test("문서 본문을 다루는 파일은 콘솔에 아무것도 남기지 않는다", () => {
  for (const file of SECRET_SOURCES) {
    assert.doesNotMatch(readFileSync(file, "utf-8"), /console\.|logger\./, file);
  }
});

test("문서 본문을 브라우저 저장소와 쿠키에 두지 않는다", () => {
  for (const file of SECRET_SOURCES) {
    assert.doesNotMatch(readFileSync(file, "utf-8"), /localStorage|sessionStorage|indexedDB|document\.cookie|history\.(push|replace)State/, file);
  }
});

test("브라우저 코드는 Control Plane 을 직접 부르지 않고 서버 라우트만 부른다", () => {
  const files = [...sourcesUnder(join(WEB_SRC, "components/memory")), MEMORY_API, join(WEB_SRC, "lib/memory-document.ts")];
  for (const file of files) {
    const source = readFileSync(file, "utf-8");
    assert.doesNotMatch(source, /CONTROL_PLANE|\/api\/v1\//, file);
    for (const [, path] of source.matchAll(/["'`](\/api\/[^"'`]*)["'`]/g)) {
      assert.match(path, /^\/api\/memor/, `${file} 이 서버 라우트가 아닌 주소를 부른다: ${path}`);
    }
  }
});

test("문서 목록 읽기는 본문 칸을 요구하지 않고 본문은 문서 하나를 열 때만 받는다", () => {
  const api = readFileSync(join(WEB_SRC, "lib/memory-document.ts"), "utf-8");
  const listBody = api.slice(api.indexOf("export function listDocuments"), api.indexOf("export function openDocument"));
  assert.match(listBody, /\/api\/memory-documents"/);
  assert.doesNotMatch(listBody, /content/);
  const section = readFileSync(join(WEB_SRC, "components/memory/document-section.tsx"), "utf-8");
  assert.doesNotMatch(section, /content/);
});
