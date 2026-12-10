// 지식 문서 본문의 [[key]] 를 마크다운 링크로 바꾸기 전에 코드 안은 그대로 두는지 본다.
import assert from "node:assert/strict";
import test from "node:test";
import { linkTopicKeys, type TopicTarget } from "../../src/lib/topic-links.ts";

const topics = new Map<string, TopicTarget>([
  ["budget", { id: 12, title: "이사 예산" }],
  ["odd-title", { id: 4, title: "a](https://evil.example) b" }],
]);

test("있는 key 는 주제 문서 링크가 되고 없는 key 는 없는 문서로 남는다", () => {
  const linked = linkTopicKeys("[[budget]] 와 [[unknown]]", topics);
  assert.equal(
    linked,
    "[이사 예산](/memory?memory=12) 와 unknown (없는 문서)",
  );
});

test("제목의 대괄호는 링크 문법을 끊지 않는다", () => {
  const linked = linkTopicKeys("[[odd-title]]", topics);
  assert.equal(
    linked,
    "[a\\](https://evil.example) b](/memory?memory=4)",
  );
});

test("코드 울타리와 인라인 코드 안의 key 는 그대로 둔다", () => {
  const source = [
    "앞 [[budget]]",
    "```",
    "[[budget]]",
    "```",
    "뒤 `[[budget]]` 끝",
  ].join("\n");
  const linked = linkTopicKeys(source, topics);
  assert.match(linked, /^앞 \[이사 예산\]\(\/memory\?memory=12\)/);
  assert.match(linked, /```\n\[\[budget\]\]\n```/);
  assert.match(linked, /뒤 `\[\[budget\]\]` 끝/);
});

test("굵은 글 안의 key 도 링크로 바꾼다", () => {
  assert.equal(
    linkTopicKeys("**[[budget]]**", topics),
    "**[이사 예산](/memory?memory=12)**",
  );
});

test("대문자가 섞인 괄호는 key 로 보지 않는다", () => {
  assert.equal(linkTopicKeys("[[Budget]]", topics), "[[Budget]]");
});
