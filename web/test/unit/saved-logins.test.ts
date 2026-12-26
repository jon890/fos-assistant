import assert from "node:assert/strict";
import { test } from "node:test";
import {
  providerMethod,
  savedLoginHistoryText,
  savedLoginStatusView,
  withGuide,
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
    enabled: true,
    history: [],
    method: null,
    ...extra,
  };
}

test("저장한 값이 유효한지에 따라 상태를 표시한다", () => {
  assert.equal(savedLoginStatusView(item({})).label, "로그인 저장됨");
  assert.equal(
    savedLoginStatusView(item({ status: "RECHECK" })).label,
    "다시 확인 필요",
  );
});

test("그 값으로 로그인한 적이 없는 줄은 확인 안 됨으로 경고 색을 보인다", () => {
  const view = savedLoginStatusView(item({ status: "UNVERIFIED" }));
  assert.equal(view.label, "확인 안 됨");
  assert.equal(view.variant, "warning");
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
    savedLoginHistoryText({
      ...base,
      kind: "SAVED",
      result: "method",
      count: 1,
    }),
    "로그인 방식을 기억했어요",
  );
  assert.equal(
    savedLoginHistoryText({
      ...base,
      kind: "DELETED",
      result: "method",
      count: 2,
    }),
    "로그인 방식을 지웠어요 2번",
  );
  assert.equal(
    savedLoginHistoryText({
      ...base,
      kind: "FAILED",
      result: "method_missing",
      count: 1,
    }),
    "다시 로그인하지 못했어요(같은 로그인 단추를 찾지 못함)",
  );
  assert.equal(
    savedLoginHistoryText({
      ...base,
      kind: "FAILED",
      result: "judged_not_login",
      count: 1,
    }),
    "다시 로그인하지 못했어요(로그인 화면이 아니라고 판단함)",
  );
  assert.equal(
    savedLoginHistoryText({
      ...base,
      kind: "FAILED",
      result: "site_rejected",
      count: 1,
    }),
    "다시 로그인하지 못했어요(사이트가 로그인을 받지 않음)",
  );
  assert.equal(
    savedLoginHistoryText({
      ...base,
      kind: "FAILED",
      result: "silent_return",
      count: 1,
    }),
    "다시 로그인하지 못했어요(안내 없이 로그인 화면으로 돌아옴)",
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
    providerMethod(
      item({ method: { kind: "SITE", label: null, name: null, options: [] } }),
    ),
    null,
  );
  assert.equal(providerMethod(item({})), null);
});

test("펼친 줄의 설명만 바꾸고 다른 줄과 다른 칸은 그대로 둔다", () => {
  const guide = { abilities: [], notices: [], safety: [] };
  const fresh = {
    abilities: [{ name: null, text: "새 글" }],
    notices: [],
    safety: [],
  };
  const login = item({ guide, enabled: false });
  const other = item({ site: "shop.example", guide });
  const next = withGuide(
    { available: true, items: [login, other], deleted: [] },
    login.site,
    fresh,
  );
  assert.deepEqual(next.items[0], { ...login, guide: fresh });
  assert.equal(next.items[1], other);
});
