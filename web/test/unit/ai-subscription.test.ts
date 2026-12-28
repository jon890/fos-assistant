import assert from "node:assert/strict";
import { test } from "node:test";
import {
  subscriptionStatus,
  type AiSubscriptionState,
} from "../../src/lib/ai-subscription.ts";

const NOW = new Date("2026-12-28T03:00:00Z");

function row(
  state: AiSubscriptionState,
  { offered = true, savedAt = "2026-12-02T01:00:00Z" } = {},
) {
  return { offered, credential: { prefix: "good", savedAt, state } };
}

test("카드의 상태는 연결 여부와 넣은 날을 함께 알린다", () => {
  assert.deepEqual(
    subscriptionStatus({ offered: true, credential: null }, NOW),
    { tone: "off", text: "연결하지 않음" },
  );
  assert.deepEqual(subscriptionStatus(row("ACTIVE"), NOW), {
    tone: "on",
    text: "연결됨, 12월 2일에 넣음",
  });
  assert.deepEqual(subscriptionStatus(row("REJECTED"), NOW), {
    tone: "warning",
    text: "다시 넣어 주세요, 12월 2일에 넣음",
  });
  assert.deepEqual(subscriptionStatus(row("REMOVING"), NOW), {
    tone: "off",
    text: "지우는 중",
  });
});

test("관리자가 끈 구독은 토큰이 거절됐어도 다시 넣으라고 하지 않고, 지우는 중이면 그대로 알린다", () => {
  for (const state of ["ACTIVE", "REJECTED"] as const)
    assert.deepEqual(subscriptionStatus(row(state, { offered: false }), NOW), {
      tone: "off",
      text: "꺼져 있음, 12월 2일에 넣음",
    });
  assert.equal(
    subscriptionStatus(row("REMOVING", { offered: false }), NOW).text,
    "지우는 중",
  );
});

test("넣은 날은 서비스 시간대의 날짜이고 올해가 아니면 해를 붙인다", () => {
  assert.equal(
    subscriptionStatus(row("ACTIVE", { savedAt: "2026-12-27T16:00:00Z" }), NOW)
      .text,
    "연결됨, 12월 28일에 넣음",
  );
  assert.equal(
    subscriptionStatus(row("ACTIVE", { savedAt: "2025-12-31T14:00:00Z" }), NOW)
      .text,
    "연결됨, 2025년 12월 31일에 넣음",
  );
});
