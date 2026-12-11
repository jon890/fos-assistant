import assert from "node:assert/strict";
import test from "node:test";
import { systemLineLink } from "../../src/lib/system-line-link.ts";

test("알림 줄 끝의 아는 링크는 글과 단추로 나눈다", () => {
  assert.deepEqual(
    systemLineLink("검토할 지식 제안 2개가 있어요 [검토할 기억 열기](/memory)"),
    {
      text: "검토할 지식 제안 2개가 있어요",
      href: "/memory",
      label: "검토할 기억 열기",
    },
  );
});

test("브라우저를 꺼 둔 알림 줄은 새 끝맺음과 이미 저장된 옛 끝맺음 모두 연결 화면의 브라우저 칸으로 가는 「브라우저 설정」 단추가 된다", () => {
  for (const suffix of [
    "[브라우저 설정](/connections#browser)",
    "[내 브라우저 설정](/browser)",
  ])
    assert.deepEqual(
      systemLineLink(`비서가 내 브라우저를 쓰지 않게 꺼 두셨어요. ${suffix}`),
      {
        text: "비서가 내 브라우저를 쓰지 않게 꺼 두셨어요.",
        href: "/connections#browser",
        label: "브라우저 설정",
      },
      suffix,
    );
});

test("모르는 링크나 링크 없는 줄은 그대로 둔다", () => {
  assert.equal(systemLineLink("살펴보기를 멈췄어요"), null);
  assert.equal(systemLineLink("바깥 글 [열기](https://example.com)"), null);
});
