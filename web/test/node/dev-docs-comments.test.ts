// 개발 문서 본문에서 HTML 주석이 글자로 보이지 않는지 본다. react-markdown 은 HTML 을 글자로 바꿔 보인다.
import assert from "node:assert/strict";
import test from "node:test";
import { createElement } from "../../node_modules/react/index.js";
import { renderToStaticMarkup } from "../../node_modules/react-dom/server.js";
import ReactMarkdown from "../../node_modules/react-markdown/index.js";
import { MARKDOWN_SYNTAX_PLUGINS } from "../../packages/shared/src/lib/markdown-syntax.ts";
import { remarkDropComments } from "../../src/lib/dev-docs/comments.ts";
import { extractRoadmap } from "../../src/lib/dev-docs/read.ts";

function render(text: string): string {
  return renderToStaticMarkup(
    createElement(
      ReactMarkdown,
      { remarkPlugins: [...MARKDOWN_SYNTAX_PLUGINS, remarkDropComments] },
      text,
    ),
  );
}

test("로드맵이 마지막 절이고 그 뒤에 문서 양식 주석이 있어도 표만 보인다", () => {
  const roadmap = extractRoadmap(
    [
      "# 무엇을 만드는가",
      "",
      "## 로드맵",
      "",
      "| 단계 | 무엇 |",
      "| --- | --- |",
      "| 지금 | 견본 항목 |",
      "",
      "<!-- 문서 양식: prd -->",
      "",
    ].join("\n"),
  );
  assert.ok(roadmap);
  const html = render(roadmap);
  assert.match(html, /견본 항목/);
  assert.doesNotMatch(html, /문서 양식|--/);
});

test("여러 줄 주석과 문장 안 주석을 빼고 앞뒤 글은 남긴다", () => {
  const html = render(
    "앞 글<!-- 안쪽 --> 뒤 글\n\n<!-- 문서 양식: data-schema\n남은 절:\n\n- 견본 > 절\n-->\n\n끝 글",
  );
  assert.equal(html, "<p>앞 글 뒤 글</p>\n<p>끝 글</p>");
});

test("코드 블록과 인라인 코드 안의 주석은 그대로 보인다", () => {
  const html = render("```html\n<!-- 블록 -->\n```\n\n`<!-- 인라인 -->`");
  assert.match(html, /&lt;!-- 블록 --&gt;/);
  assert.match(html, /<code>&lt;!-- 인라인 --&gt;<\/code>/);
});

test("주석이 아닌 HTML 은 지금처럼 글자로 보인다", () => {
  assert.match(render("<script>x</script>"), /&lt;script&gt;/);
});
