import assert from "node:assert/strict";
import test from "node:test";
import {
  SETTINGS_GROUPS,
  isSettingsArea,
  selectedSettingsHref,
} from "../../src/components/shell/settings-area.ts";

test("설정 묶음에 작업 기록, 예약 작업, 기억이 들고 외부 서비스 연결과 없앤 「내 브라우저」 는 들지 않는다", () => {
  assert.deepEqual(
    SETTINGS_GROUPS.map((group) => [
      group.label,
      group.links.map((link) => link.href),
    ]),
    [
      ["비서", ["/settings/profile", "/agents", "/settings/ai-subscription"]],
      ["대화", ["/settings/work-log", "/tasks", "/memory"]],
      ["알림", ["/settings/notifications", "/settings/briefing"]],
      ["내 데이터", ["/files"]],
      ["도움말", ["/dev-docs", "/privacy"]],
    ],
  );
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
    "/dev-docs/docs/prd.md",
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
