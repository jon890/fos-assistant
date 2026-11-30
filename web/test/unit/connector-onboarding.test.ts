import assert from "node:assert/strict";
import test from "node:test";
import type { AutoSpecialist, BoundAgent } from "../../src/lib/connection.ts";
import {
  boundReadiness,
  connectedNotice,
} from "../../src/lib/connector-onboarding.ts";

function bound(agentCode: string, overrides: Partial<BoundAgent> = {}): BoundAgent {
  return {
    agentCode,
    agentName: `${agentCode} 이름`,
    status: "READY",
    restartRequired: false,
    applyFailed: false,
    ...overrides,
  };
}

function auto(status: AutoSpecialist["status"], agentCode: string | null = null): AutoSpecialist {
  return { status, agentCode, agentName: agentCode, reason: status === "FAILED" ? "AGENT_LIMIT_REACHED" : null };
}

const READY = { status: "READY" as const, available: true, primaryCode: "chief", justConnected: false };

test("저절로 만들기가 실패했으면 다시 만들기를 보인다", () => {
  assert.deepEqual(
    connectedNotice({ ...READY, autoSpecialist: auto("FAILED"), bindings: [], justConnected: true }),
    { kind: "failed" },
  );
});

test("새로 붙였으면 그 에이전트를 붙였다고 알리고 사용 시점을 붙인다", () => {
  assert.deepEqual(
    connectedNotice({
      ...READY,
      autoSpecialist: auto("ATTACHED", "made"),
      bindings: [bound("made", { status: "PENDING" })],
      justConnected: true,
    }),
    { kind: "attached", agentName: "made 이름", readiness: "몇 분 안에 자동으로 반영돼요." },
  );
});

test("전문 에이전트가 없으면 막 연결하지 않았어도 만들기를 권한다(기본 비서에만 붙은 연결 포함)", () => {
  assert.deepEqual(connectedNotice({ ...READY, autoSpecialist: null, bindings: [] }), { kind: "offer" });
  assert.deepEqual(
    connectedNotice({ ...READY, autoSpecialist: auto("SKIPPED"), bindings: [bound("chief")] }),
    { kind: "offer" },
  );
});

test("막 연결했고 쓰는 전문 에이전트가 있으면 그 에이전트에서 쓴다고 알리고, 아니면 안내가 없다", () => {
  const bindings = [bound("chief"), bound("shop")];
  assert.deepEqual(
    connectedNotice({ ...READY, autoSpecialist: null, bindings, justConnected: true }),
    { kind: "using", agentName: "shop 이름", readiness: "바로 쓸 수 있어요." },
  );
  assert.equal(connectedNotice({ ...READY, autoSpecialist: null, bindings }), null);
});

test("준비되지 않았거나 목록에서 빠진 연결에는 안내가 없다", () => {
  assert.equal(connectedNotice({ ...READY, status: "PENDING", autoSpecialist: null, bindings: [] }), null);
  assert.equal(connectedNotice({ ...READY, available: false, autoSpecialist: null, bindings: [] }), null);
});

test("기본 비서를 읽지 못했으면 모든 바인딩을 전문 에이전트로 본다", () => {
  assert.equal(
    connectedNotice({ ...READY, primaryCode: null, autoSpecialist: null, bindings: [bound("chief")] }),
    null,
  );
});

test("붙인 직후 언제 쓸 수 있는지 알린다", () => {
  assert.equal(
    boundReadiness({ status: "READY", restartRequired: false }),
    "바로 쓸 수 있어요.",
  );
  assert.equal(
    boundReadiness({ status: "PENDING", restartRequired: false }),
    "몇 분 안에 자동으로 반영돼요.",
  );
  assert.equal(
    boundReadiness({ status: "PENDING", restartRequired: true }),
    "자동으로 반영하고 있어요. 대화가 없는 틈에 반영돼서 조금 걸릴 수 있어요.",
  );
  assert.equal(
    boundReadiness({
      status: "PENDING",
      restartRequired: true,
      applyFailed: true,
    }),
    "반영하지 못했어요. 관리자에게 알렸어요.",
  );
});
