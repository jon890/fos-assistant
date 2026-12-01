import assert from "node:assert/strict";
import { test } from "node:test";
import {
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
