import assert from "node:assert/strict";
import test from "node:test";
import { systemLineLink } from "../../src/lib/system-line-link.ts";

test("알림 줄 끝의 아는 링크는 글과 단추로 나눈다", () => {
  assert.deepEqual(systemLineLink("검토할 지식 제안 2개가 있어요 [검토할 기억 열기](/memory)"), {
    text: "검토할 지식 제안 2개가 있어요",
    href: "/memory",
    label: "검토할 기억 열기",
  });
  assert.deepEqual(systemLineLink("로그인이 막혔어요 [내 브라우저 설정](/browser)"), {
    text: "로그인이 막혔어요",
    href: "/browser",
    label: "내 브라우저 설정",
  });
});

test("모르는 링크나 링크 없는 줄은 그대로 둔다", () => {
  assert.equal(systemLineLink("살펴보기를 멈췄어요"), null);
  assert.equal(systemLineLink("바깥 글 [열기](https://example.com)"), null);
});
