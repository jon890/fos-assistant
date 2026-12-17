import assert from "node:assert/strict";
import test from "node:test";
import { topicHref } from "../../src/lib/topic-links.ts";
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

test("합친 문서의 옛 key 를 풀고 현재 key 가 겹치면 현재 문서를 연다", () => {
  const links = topicLinks([
    {
      id: 1,
      key: "supplies",
      kind: "TOPIC",
      title: "보관한 준비물",
    },
    { id: 2, key: "current", kind: "TOPIC", title: "지금 쓰는 목록" },
    {
      id: 4,
      key: "new",
      kind: "TOPIC",
      title: "합친 목록",
      merge: { replacedKeys: ["supplies", "current", "with-no-row"] },
    },
  ]);
  assert.equal(links.get("supplies")?.id, 1);
  assert.equal(links.get("current")?.id, 2);
  const target = links.get("with-no-row");
  assert.deepEqual(target, { id: 4, title: "합친 목록", replaced: true });
  assert.equal(topicHref(target), "/memory?memory=4&merged=1");
});
