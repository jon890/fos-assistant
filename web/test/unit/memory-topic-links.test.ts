import assert from "node:assert/strict";
import test from "node:test";
import { topicLinks } from "../../src/components/memory/topic-links.ts";

test("같은 key 의 주제 문서가 두 영역에 있으면 서버처럼 번호가 작은 문서로 연결한다", () => {
  const links = topicLinks([
    { id: 7, key: "left-ankle", kind: "TOPIC", title: "건강 영역의 발목" },
    { id: 3, key: "left-ankle", kind: "TOPIC", title: "개인 지식의 발목" },
  ]);
  assert.deepEqual(links.get("left-ankle"), {
    id: 3,
    title: "개인 지식의 발목",
  });
});

test("주제 문서가 아닌 사람의 문서와 key 가 없는 기억은 링크 후보에서 뺀다", () => {
  const links = topicLinks([
    { id: 1, key: "left-ankle", kind: "DOCUMENT", title: "사람의 문서" },
    { id: 2, key: null, kind: "TOPIC", title: "key 없는 기억" },
    { id: 5, key: "left-ankle", kind: "TOPIC", title: "건강 영역의 발목" },
  ]);
  assert.deepEqual(
    [...links.entries()],
    [["left-ankle", { id: 5, title: "건강 영역의 발목" }]],
  );
});
