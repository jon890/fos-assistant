import assert from "node:assert/strict";
import { test } from "node:test";
import {
  providerMethod,
  savedLoginHistoryText,
  savedLoginStatusView,
  type SavedLoginItem,
} from "../../src/lib/saved-logins.ts";

function item(extra: Partial<SavedLoginItem>): SavedLoginItem {
  return {
    site: "naver.com",
    siteName: "네이버",
    username: "id",
    savedAt: "2026-12-01T00:00:00Z",
    lastUsedAt: null,
    status: "READY",
    blocked: false,
    enabled: true,
    history: [],
    method: null,
    ...extra,
  };
}

test("막힌 사이트는 다시 확인 필요보다 먼저 보인다", () => {
  assert.equal(savedLoginStatusView(item({})).label, "쓸 수 있음");
  assert.equal(
    savedLoginStatusView(item({ status: "RECHECK" })).label,
    "다시 확인 필요",
  );
  assert.equal(
    savedLoginStatusView(item({ status: "RECHECK", blocked: true })).label,
    "막힌 사이트",
  );
});

test("기록 문구는 종류와 까닭, 횟수를 보이고 모르는 코드는 그대로 내지 않는다", () => {
  const base = { day: "2026-12-01", lastAt: "2026-12-01T00:00:00Z" };
  assert.equal(
    savedLoginHistoryText({ ...base, kind: "SAVED", result: null, count: 1 }),
    "저장했어요",
  );
  assert.equal(
    savedLoginHistoryText({
      ...base,
      kind: "BLOCKED",
      result: "unrelated_run",
      count: 3,
    }),
    "꺼내려는 것을 막았어요(상관없는 대화) 3번",
  );
  assert.equal(
    savedLoginHistoryText({
      ...base,
      kind: "NEW_KIND",
      result: "new_reason",
      count: 1,
    }),
    "기록",
  );
});

test("예전에 사이트 차단으로 막은 로그인은 당시 사유와 횟수를 표시한다", () => {
  assert.equal(
    savedLoginHistoryText({
      day: "2026-12-01",
      lastAt: "2026-12-01T10:00:00Z",
      kind: "BLOCKED",
      result: "site_blocked",
      count: 2,
    }),
    "꺼내려는 것을 막았어요(막힌 사이트) 2번",
  );
});

test("로그인 방식의 기록은 방식 문구로, 단추를 못 찾은 다시 로그인은 그 까닭으로 보인다", () => {
  const base = { day: "2026-12-03", lastAt: "2026-12-03T00:00:00Z" };
  assert.equal(
    savedLoginHistoryText({ ...base, kind: "SAVED", result: "method", count: 1 }),
    "로그인 방식을 기억했어요",
  );
  assert.equal(
    savedLoginHistoryText({ ...base, kind: "DELETED", result: "method", count: 2 }),
    "로그인 방식을 지웠어요 2번",
  );
  assert.equal(
    savedLoginHistoryText({ ...base, kind: "FAILED", result: "method_missing", count: 1 }),
    "다시 로그인하지 못했어요(같은 로그인 단추를 찾지 못함)",
  );
  assert.equal(
    savedLoginHistoryText({ ...base, kind: "FAILED", result: "judged_not_login", count: 1 }),
    "다시 로그인하지 못했어요(로그인 화면이 아니라고 판단함)",
  );
});

test("간편 로그인 방식만 화면의 방식 줄로 보이고 사이트 아이디 방식은 보이지 않는다", () => {
  const kakao = {
    kind: "PROVIDER" as const,
    label: "카카오로 로그인",
    name: "카카오",
    options: [{ name: "카카오", label: "카카오로 로그인" }],
  };
  assert.deepEqual(providerMethod(item({ method: kakao })), kakao);
  assert.equal(
    providerMethod(item({ method: { kind: "SITE", label: null, name: null, options: [] } })),
    null,
  );
  assert.equal(providerMethod(item({})), null);
});
