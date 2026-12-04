import assert from "node:assert/strict";
import test from "node:test";
import { hidesTabBar, placeOf } from "../../src/components/shell/place-of.ts";

test("기본 대화와 아직 목적을 모르는 대화는 「대화」 다", () => {
  assert.equal(placeOf("/", false), "chat");
  assert.equal(placeOf("/chat/abc", false), "chat");
  assert.equal(placeOf("/chat/abc", false), "chat");
});

test("할 일, 사용 사례, 연결은 그 아래 주소까지 자기 곳이다", () => {
  assert.equal(placeOf("/todo", false), "todo");
  assert.equal(placeOf("/todo/x", false), "todo");
  assert.equal(placeOf("/todos", false), null);
  assert.equal(placeOf("/use-cases", false), "use-cases");
  assert.equal(placeOf("/connections", false), "connections");
  assert.equal(placeOf("/connections/12", false), "connections");
  assert.equal(placeOf("/connectionsx", false), null);
});

test("설정 틀의 주소는 「설정」 이고 실행 상세는 어느 곳도 아니다", () => {
  assert.equal(placeOf("/tasks/1", true), "settings");
  assert.equal(placeOf("/settings/history", true), "settings");
  assert.equal(placeOf("/executions/12", false), null);
});

test("탭 바는 내 브라우저 화면에서만 주소로 숨는다", () => {
  assert.equal(hidesTabBar("/browser"), true);
  assert.equal(hidesTabBar("/browser/x"), true);
  assert.equal(hidesTabBar("/settings"), false);
});
