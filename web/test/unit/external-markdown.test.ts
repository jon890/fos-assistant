// 코드 규칙: rule-57. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { join } from "node:path";
import test from "node:test";
import { findInSources, WEB_ROOT } from "./source-scan.ts";

/** react-markdown 이 HTML 을 그리게 하거나 기본 주소 검사를 바꾸는 이름이다. */
const UNSAFE_MARKDOWN =
  /rehype-?raw|hast-util-raw|allowDangerous\w+|urlTransform|transform(?:Link|Image)Uri/gi;

/** 문자열을 HTML 로 해석해 화면에 넣는 이름이다. */
const RAW_HTML =
  /dangerouslySetInnerHTML|\b(?:inner|outer)HTML\b|insertAdjacentHTML|\bsrcDoc\b|createContextualFragment/g;

/** HTML 을 직접 넣어도 되는 파일과 까닭이다. */
const RAW_HTML_FILES: Record<string, string> = {
  "packages/shared/src/components/ui/mermaid-block.tsx":
    "mermaid 가 strict 로 정리한 SVG 만 그린다",
};

test("Markdown 렌더러가 HTML 을 그리거나 주소 검사를 바꾸는 설정을 쓰지 않는다", async () => {
  const found = await findInSources(UNSAFE_MARKDOWN);
  assert.deepEqual(found, [], `HTML 을 허용하는 설정: ${found.join(", ")}`);
});

test("HTML 을 허용하는 Markdown 패키지를 설치하지 않는다", async () => {
  for (const file of [
    "package.json",
    "packages/shared/package.json",
    "packages/admin/package.json",
  ]) {
    const source = await readFile(join(WEB_ROOT, file), "utf-8");
    assert.deepEqual(source.match(UNSAFE_MARKDOWN) ?? [], [], file);
  }
});

test("화면 코드가 정해진 파일 밖에서 HTML 문자열을 직접 넣지 않는다", async () => {
  const found = (await findInSources(RAW_HTML)).filter(
    (line) => !(line.slice(0, line.indexOf(":")) in RAW_HTML_FILES),
  );
  assert.deepEqual(found, [], `HTML 을 직접 넣는 곳: ${found.join(", ")}`);
});

test("mermaid 그림은 strict 로 정리한다", async () => {
  const levels = await findInSources(/securityLevel:\s*"?\w+"?/g);
  assert.ok(levels.length > 0, "securityLevel 설정이 없다");
  assert.deepEqual(
    levels.filter((line) => !line.endsWith('"strict"')),
    [],
  );
});

test("HTML 을 허용하는 설정과 직접 넣는 코드의 모양을 알아본다", () => {
  for (const source of [
    'import rehypeRaw from "rehype-raw";',
    "<ReactMarkdown urlTransform={(url) => url}>",
    "remarkRehypeOptions={{ allowDangerousHtml: true }}",
  ])
    assert.notEqual(source.match(UNSAFE_MARKDOWN), null, source);
  for (const source of [
    "<div dangerouslySetInnerHTML={{ __html: body }} />",
    "element.innerHTML = body;",
    "<iframe srcDoc={body} />",
  ])
    assert.notEqual(source.match(RAW_HTML), null, source);
  assert.equal(
    "rehypePlugins={[rehypeHeadingIds]}".match(UNSAFE_MARKDOWN),
    null,
  );
});
