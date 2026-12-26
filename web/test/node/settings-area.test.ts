import assert from "node:assert/strict";
import test from "node:test";
import {
  SETTINGS_GROUPS,
  isSettingsArea,
  selectedSettingsHref,
} from "../../src/components/shell/settings-area.ts";

test("설정 묶음에는 메뉴의 다른 곳에서 여는 화면과 없앤 화면, 관리자만 여는 화면이 들지 않는다", () => {
  const hrefs = SETTINGS_GROUPS.flatMap((group) =>
    group.links.map((link) => link.href),
  );
  for (const href of [
    "/settings/work-log",
    "/tasks",
    "/memory",
    "/files",
    "/agents",
    "/connections",
    "/browser",
    "/dev-docs",
  ])
    assert.ok(!hrefs.includes(href), `${href} 가 설정 묶음에 남았다`);
  assert.ok(SETTINGS_GROUPS.every((group) => group.label.trim().length > 0));
});

test("설정 줄의 화면만 설정 틀이며 작업 기록은 주소가 설정 아래여도 들지 않는다", () => {
  for (const pathname of [
    "/settings",
    "/settings/notifications",
    "/settings/profile",
  ])
    assert.equal(isSettingsArea(pathname, true), true, pathname);
  for (const pathname of [
    "/settings/work-log",
    "/agents",
    "/files",
    "/tasks/1",
    "/memory",
    "/usage",
    "/executions/12",
    "/",
    "/chat/abc",
    "/connections",
    "/admin/usage",
    "/settingsx",
  ])
    assert.equal(isSettingsArea(pathname, true), false, pathname);
});

test("데이터 보관 안내는 로그인했을 때만 설정 틀이다", () => {
  assert.equal(isSettingsArea("/privacy", true), true);
  assert.equal(isSettingsArea("/privacy", false), false);
});

test("「AI 구독」 줄은 목록이 있을 때만 그리는 조건부 줄이고 자기 주소를 고른다", () => {
  const links = SETTINGS_GROUPS.flatMap((group) => group.links);
  assert.deepEqual(
    links
      .filter((link) => link.when !== undefined)
      .map((link) => [link.href, link.when]),
    [["/settings/ai-subscription", "aiSubscription"]],
  );
  assert.equal(isSettingsArea("/settings/ai-subscription", true), true);
  assert.equal(
    selectedSettingsHref("/settings/ai-subscription"),
    "/settings/ai-subscription",
  );
});

test("설정 첫 화면은 고른 줄이 없고, 그 아래 주소는 자기 줄을 고른다", () => {
  assert.equal(selectedSettingsHref("/settings"), null);
  assert.equal(
    selectedSettingsHref("/settings/notifications"),
    "/settings/notifications",
  );
  assert.equal(selectedSettingsHref("/privacy"), "/privacy");
  assert.equal(selectedSettingsHref("/settings/profile"), "/settings/profile");
  assert.equal(selectedSettingsHref("/executions/12"), null);
});
