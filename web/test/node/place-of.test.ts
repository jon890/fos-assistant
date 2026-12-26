import assert from "node:assert/strict";
import test from "node:test";
import { placeOf } from "../../src/components/shell/place-of.ts";

test("대화 주소는 「대화」 다", () => {
  assert.equal(placeOf("/"), "chat");
  assert.equal(placeOf("/chat/abc"), "chat");
});

test("메뉴에서 여는 화면은 주소가 전과 같아도 새 자리의 곳이다", () => {
  for (const [place, pathnames] of [
    [
      "todo",
      [
        "/todo",
        "/todo/x",
        "/tasks",
        "/tasks/new",
        "/tasks/1",
        "/settings/work-log",
      ],
    ],
    ["archive", ["/files", "/files/workspace", "/memory"]],
    [
      "connections",
      [
        "/connections",
        "/connections/12",
        "/agents",
        "/agents/browser/skills/new",
      ],
    ],
  ] as const)
    for (const pathname of pathnames)
      assert.equal(placeOf(pathname), place, pathname);
});

test("설정과 실행 상세, 없앤 화면은 어느 곳도 아니다", () => {
  for (const pathname of [
    "/settings",
    "/settings/notifications",
    "/privacy",
    "/executions/12",
    "/use-cases",
    "/todos",
    "/connectionsx",
  ])
    assert.equal(placeOf(pathname), null, pathname);
});
