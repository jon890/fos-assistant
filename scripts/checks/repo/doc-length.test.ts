import assert from "node:assert/strict";
import { mkdtempSync, mkdirSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import test from "node:test";
import { checkDocLengths, limitFor, lineCount } from "./check-doc-length.mjs";

function fixture(t: test.TestContext) {
  const root = mkdtempSync(join(tmpdir(), "doc-length-"));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  return {
    root,
    put(file: string, lines: number) {
      mkdirSync(join(root, file, ".."), { recursive: true });
      writeFileSync(join(root, file), "줄\n".repeat(lines));
    },
  };
}

test("전체 줄 수는 빈 줄을 포함하고 마지막 개행을 중복하지 않는다", () => {
  assert.equal(lineCount(""), 0);
  assert.equal(lineCount("# 제목\n\n본문\n"), 3);
  assert.equal(lineCount("# 제목\r\n\r\n본문"), 3);
  assert.equal(lineCount("\n"), 1);
});

test("루트와 모듈의 docs 바로 아래 문서는 1000줄이고 ADR 과 그 밖의 Markdown 은 보지 않는다", () => {
  for (const file of [
    "docs/prd.md",
    "backend/docs/data-schema.md",
    "web/docs/code-architecture.md",
    "hermes/docs/contract/runs-api.md",
  ])
    assert.equal(limitFor(file), 1000, file);
  for (const file of [
    "docs/adr/ADR-001-x.md",
    "backend/docs/adr/INDEX.md",
    "hermes/README.md",
    "README.md",
    "docs/images/a.md",
  ])
    assert.equal(limitFor(file), null, file);
});

test("기능 문서는 기능 폴더의 README 만 500줄이고 스펙과 설계는 보지 않는다", () => {
  assert.equal(limitFor("docs/features/chat/chat/README.md"), 500);
  for (const file of [
    "docs/features/README.md",
    "docs/features/chat/README.md",
    "docs/features/chat/chat/spec.md",
    "backend/docs/features/chat/chat/README.md",
  ])
    assert.equal(limitFor(file), null, file);
});

test("코드 파일은 줄 수와 상관없이 보지 않는다", (t) => {
  const f = fixture(t);
  f.put("backend/core/src/main/java/A.java", 3000);
  f.put("web/src/a.tsx", 3000);
  assert.equal(limitFor("backend/core/src/main/java/A.java"), null);
  assert.deepEqual(checkDocLengths(f.root), { notices: [], checked: 0 });
});

test("기능 문서는 500줄까지 조용하고 넘으면 알림 하나를 낸다", (t) => {
  const f = fixture(t);
  f.put("docs/features/chat/chat/README.md", 500);
  assert.deepEqual(checkDocLengths(f.root), { notices: [], checked: 1 });
  f.put("docs/features/chat/chat/README.md", 501);
  const result = checkDocLengths(f.root);
  assert.equal(result.notices.length, 1);
  assert.match(
    result.notices[0],
    /docs\/features\/chat\/chat\/README\.md: 501줄 > 500줄/,
  );
});

test("모듈 문서는 1000줄을 넘으면 알림을 낸다", (t) => {
  const f = fixture(t);
  f.put("backend/docs/data-schema.md", 1001);
  const result = checkDocLengths(f.root);
  assert.equal(result.notices.length, 1);
  assert.match(
    result.notices[0],
    /backend\/docs\/data-schema\.md: 1001줄 > 1000줄/,
  );
});
