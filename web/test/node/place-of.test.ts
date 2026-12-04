import assert from "node:assert/strict";
import test from "node:test";
import { hidesTabBar, placeOf } from "../../src/components/shell/place-of.ts";

test("기본 대화와 아직 목적을 모르는 대화는 「대화」 다", () => {
  assert.equal(placeOf("/", false, null), "chat");
  assert.equal(placeOf("/chat/abc", false, null), "chat");
  assert.equal(placeOf("/chat/abc", false, "ROOM"), "chat");
});

test("보관함 대화는 「설정」 이다", () => {
  assert.equal(placeOf("/chat/abc", false, "CHAT"), "settings");
  assert.equal(placeOf("/chat/abc", false, "CHECK"), "settings");
});

test("할 일, 사용 사례, 연결은 그 아래 주소까지 자기 곳이다", () => {
  assert.equal(placeOf("/todo", false, null), "todo");
  assert.equal(placeOf("/todo/x", false, null), "todo");
  assert.equal(placeOf("/todos", false, null), null);
  assert.equal(placeOf("/use-cases", false, null), "use-cases");
  assert.equal(placeOf("/connections", false, null), "connections");
  assert.equal(placeOf("/connections/12", false, null), "connections");
  assert.equal(placeOf("/connectionsx", false, null), null);
});

test("설정 틀의 주소는 「설정」 이고 실행 상세는 어느 곳도 아니다", () => {
  assert.equal(placeOf("/tasks/1", true, null), "settings");
  assert.equal(placeOf("/settings/history", true, null), "settings");
  assert.equal(placeOf("/executions/12", false, null), null);
});

test("탭 바는 내 브라우저 화면에서만 주소로 숨는다", () => {
  assert.equal(hidesTabBar("/browser"), true);
  assert.equal(hidesTabBar("/browser/x"), true);
  assert.equal(hidesTabBar("/settings"), false);
});
