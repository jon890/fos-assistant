import assert from "node:assert/strict";
import test from "node:test";
import {
  closedLoginLines,
  closedLoginText,
  safeExpiredLogin,
} from "../../src/lib/closed-login.ts";
import type { Handoff } from "../../src/lib/handoff.ts";

const closed = (patch: Partial<Handoff>): Handoff => ({
  handoffId: "0190f5b4-0000-7000-8000-000000000001",
  connectorId: "fos-assistant",
  connectorTitle: "에이전트의 브라우저 조작",
  need: "LOGIN",
  originExecutionId: 7,
  tab: null,
  createdAt: "2026-12-21T00:00:00Z",
  finalAmountKrw: null,
  expectedTotalKrw: null,
  guide: null,
  siteName: "네이버",
  closedReason: "DONE",
  ...patch,
});

test("마친 로그인은 줄을 남기지 않고 그만둠과 시간 지남만 사이트 이름이 든 한 줄로 쓴다", () => {
  assert.equal(closedLoginText(closed({})), null);
  assert.equal(
    closedLoginText(closed({ closedReason: "STOPPED" })),
    "네이버 로그인을 그만뒀어요.",
  );
  assert.equal(
    closedLoginText(closed({ closedReason: "LOGIN_EXPIRED" })),
    "네이버 로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.",
  );
  assert.equal(closedLoginText(closed({ closedReason: null })), null);
});

test("사이트 이름이 없으면 플러그인 이름을 쓰고, 비서가 띄운 로그인이면 이름 없이 쓴다", () => {
  assert.equal(
    closedLoginText(
      closed({
        closedReason: "STOPPED",
        siteName: null,
        connectorId: "coupang",
        connectorTitle: "쿠팡",
      }),
    ),
    "쿠팡 로그인을 그만뒀어요.",
  );
  assert.equal(
    closedLoginText(closed({ siteName: null, closedReason: "STOPPED" })),
    "로그인을 그만뒀어요.",
  );
  assert.equal(
    closedLoginText(closed({ siteName: null, closedReason: "LOGIN_EXPIRED" })),
    "로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.",
  );
});

test("그 답의 닫힌 로그인 가운데 마침을 뺀 것을 오래된 것부터 남기고 같은 글은 한 번만 보인다", () => {
  const lines = closedLoginLines(
    [
      closed({ handoffId: "d", siteName: "카카오", closedReason: "STOPPED" }),
      closed({ handoffId: "done" }),
      closed({ handoffId: "c", closedReason: "STOPPED" }),
      closed({ handoffId: "b", closedReason: "STOPPED" }),
      closed({ handoffId: "a", closedReason: "INVALID" }),
      closed({ handoffId: "other", originExecutionId: 8 }),
    ],
    7,
  );
  assert.deepEqual(
    lines.map((line) => line.handoffId),
    ["a", "c", "d"],
  );
});

test("시간이 지난 로그인은 서버의 다시 열기 상태마다 글이 다르고, 상태가 없으면 대화에서 다시 요청하라고 한다", () => {
  const text = (reopen: Handoff["reopen"]) =>
    closedLoginText(closed({ closedReason: "LOGIN_EXPIRED", reopen }));
  assert.equal(text("AVAILABLE"), "네이버 로그인 시간이 지났어요.");
  assert.equal(text("OPENING"), "네이버 로그인을 다시 여는 중이에요.");
  assert.equal(text("REOPENED"), "네이버 로그인을 다시 열었어요.");
  assert.equal(
    text("BLOCKED"),
    "네이버 사이트가 로그인을 막아 다시 열지 않아요.",
  );
  assert.equal(
    text(null),
    "네이버 로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.",
  );
});

test("다시 열 수 있는 로그인은 글이 같아도 카드마다 남기고, 다시 연 뒤에는 한 줄로 합친다", () => {
  const rows = (reopen: Handoff["reopen"]) =>
    closedLoginLines(
      ["b", "a"].map((handoffId) =>
        closed({ handoffId, closedReason: "LOGIN_EXPIRED", reopen }),
      ),
      7,
    ).length;
  assert.equal(rows("AVAILABLE"), 2);
  assert.equal(rows("REOPENED"), 1);
});

test("맡긴 일 줄의 만료된 로그인은 카드 번호가 있어야 읽고, 모르는 상태는 단추 없는 것으로 본다", () => {
  assert.equal(safeExpiredLogin(null), null);
  assert.equal(safeExpiredLogin({ siteName: "네이버" }), null);
  assert.deepEqual(
    safeExpiredLogin({ handoffId: "a", siteName: "네이버", reopen: "LATER" }),
    { handoffId: "a", siteName: "네이버", reopen: null },
  );
  assert.deepEqual(
    safeExpiredLogin({ handoffId: "a", siteName: null, reopen: "AVAILABLE" }),
    { handoffId: "a", siteName: null, reopen: "AVAILABLE" },
  );
});

test("새 부탁이 거둔 로그인 카드는 새 요청이 있어 닫았다고 알린다", () => {
  assert.equal(
    closedLoginText(closed({ closedReason: "REPLACED" })),
    "새 요청이 있어 앞선 네이버 로그인 카드를 닫았어요.",
  );
});
