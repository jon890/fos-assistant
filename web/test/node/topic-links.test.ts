// 지식 문서의 [[key]] 는 코드가 아닌 글에서만 주제 링크가 되는지 본다.
import assert from "node:assert/strict";
import test from "node:test";
import { createElement } from "react";
import { renderToStaticMarkup } from "react-dom/server";
import ReactMarkdown from "react-markdown";
import remarkGfm from "remark-gfm";
import {
  remarkTopicLinks,
  type TopicTarget,
} from "../../src/lib/topic-links.ts";

const topics = new Map<string, TopicTarget>([
  ["budget", { id: 12, title: "이사 예산" }],
  ["odd-title", { id: 4, title: "a](https://evil.example) b" }],
]);

function html(source: string): string {
  return renderToStaticMarkup(
    createElement(ReactMarkdown, {
      remarkPlugins: [[remarkTopicLinks, topics]],
      children: source,
    }),
  );
}

function hrefs(markup: string): string[] {
  return [...markup.matchAll(/href="([^"]*)"/g)].map((match) => match[1] ?? "");
}

test("있는 key 는 주제 문서 링크가 되고 없는 key 는 없는 문서로 남는다", () => {
  const markup = html("[[budget]] 와 [[unknown]]");
  assert.deepEqual(hrefs(markup), ["/memory?memory=12"]);
  assert.match(markup, />이사 예산</);
  assert.match(markup, /unknown \(없는 문서\)/);
});

test("제목의 대괄호는 링크 주소를 바꾸지 않는다", () => {
  const markup = html("[[odd-title]]");
  assert.deepEqual(hrefs(markup), ["/memory?memory=4"]);
  assert.match(markup, /a\]\(https:\/\/evil\.example\) b/);
});

test("코드 울타리와 인라인 코드 안의 key 는 그대로 둔다", () => {
  const markup = html(
    "앞 [[budget]]\n\n```\n[[budget]]\n```\n\n뒤 `[[budget]]` 끝",
  );
  assert.deepEqual(hrefs(markup), ["/memory?memory=12"]);
  assert.match(markup, /<code>\[\[budget\]\]\n<\/code>/);
  assert.match(markup, /<code>\[\[budget\]\]<\/code>/);
});

test("인용문과 목록의 코드 울타리, 들여쓴 코드 블록은 원문으로 둔다", () => {
  const quoted = html("> ```\n> [[budget]]\n> ```\n");
  const listed = html("- ```\n  [[budget]]\n  ```\n");
  const indented = html("앞\n\n    [[budget]]\n");
  for (const markup of [quoted, listed, indented]) {
    assert.deepEqual(hrefs(markup), []);
    assert.match(markup, /\[\[budget\]\]/);
  }
});

test("굵은 글 안의 key 도 링크로 바꾼다", () => {
  const markup = html("**[[budget]]**");
  assert.match(
    markup,
    /<strong><a href="\/memory\?memory=12">이사 예산<\/a><\/strong>/,
  );
});

test("대문자가 섞인 괄호는 key 로 보지 않는다", () => {
  assert.equal(html("[[Budget]]"), "<p>[[Budget]]</p>");
});

test("표 안 제목의 세로줄은 칸을 나누지 않는다", () => {
  const titled = new Map<string, TopicTarget>([
    ["budget", { id: 12, title: "수입 | 지출" }],
  ]);
  const markup = renderToStaticMarkup(
    createElement(ReactMarkdown, {
      remarkPlugins: [remarkGfm, [remarkTopicLinks, titled]],
      children: "| [[budget]] | 확인 |\n| --- | --- |\n",
    }),
  );
  assert.equal(
    markup,
    '<table><thead><tr><th><a href="/memory?memory=12">수입 | 지출</a></th><th>확인</th></tr></thead></table>',
  );
});
