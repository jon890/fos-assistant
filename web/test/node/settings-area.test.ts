import assert from "node:assert/strict";
import test from "node:test";
import {
  SETTINGS_GROUPS,
  isSettingsArea,
  selectedSettingsHref,
} from "../../src/components/shell/settings-area.ts";

test("설정 묶음에 작업 기록, 예약 작업, 기억이 들고 외부 서비스 연결, 없앤 「내 브라우저」, 관리자만 여는 「개발 문서」 는 들지 않는다", () => {
  const hrefs = SETTINGS_GROUPS.flatMap((group) =>
    group.links.map((link) => link.href),
  );
  for (const href of ["/settings/work-log", "/tasks", "/memory"])
    assert.ok(hrefs.includes(href), `${href} 가 설정 묶음에 없다`);
  for (const href of ["/connections", "/browser", "/dev-docs"])
    assert.ok(!hrefs.includes(href), `${href} 가 설정 묶음에 남았다`);
  assert.ok(SETTINGS_GROUPS.every((group) => group.label.trim().length > 0));
});

test("설정 화면만 설정 틀이며 실행 상세와 사용량 주소는 들지 않는다", () => {
  for (const pathname of [
    "/settings",
    "/settings/notifications",
    "/settings/history",
    "/agents",
    "/agents/browser/skills/new",
    "/files",
    "/files/workspace",
    "/tasks",
    "/tasks/1",
    "/memory",
  ])
    assert.equal(isSettingsArea(pathname, true), true, pathname);
  for (const pathname of [
    "/usage",
    "/usage/executions",
    "/executions/12",
    "/",
    "/chat/abc",
    "/connections",
    "/connections/x",
    "/browser",
    "/use-cases",
    "/admin/usage",
    "/dev-docs",
    "/dev-docs/docs/prd.md",
    "/agentsx",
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

test("설정 첫 줄은 에이전트이며 실행 상세는 설정 줄을 고르지 않는다", () => {
  assert.equal(selectedSettingsHref("/settings"), "/agents");
  assert.equal(
    selectedSettingsHref("/settings/notifications"),
    "/settings/notifications",
  );
  assert.equal(selectedSettingsHref("/executions/12"), null);
  assert.equal(selectedSettingsHref("/connections/abc"), null);
  assert.equal(selectedSettingsHref("/privacy"), "/privacy");
  assert.equal(selectedSettingsHref("/tasks/1"), "/tasks");
  assert.equal(selectedSettingsHref("/settings/history"), null);
  assert.equal(
    selectedSettingsHref("/settings/work-log"),
    "/settings/work-log",
  );
  assert.equal(selectedSettingsHref("/settings/profile"), "/settings/profile");
});
