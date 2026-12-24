import assert from "node:assert/strict";
import test from "node:test";
import type {
  AutoSpecialist,
  BoundAgent,
} from "../../packages/shared/src/lib/connection.ts";
import { bindingStateLabel } from "../../packages/shared/src/lib/connection.ts";
import {
  NO_SHELL_MESSAGE,
  boundReadiness,
  connectedNotice,
  specialistLimits,
  startReady,
} from "../../packages/shared/src/lib/connector-onboarding.ts";

function bound(
  agentCode: string,
  overrides: Partial<BoundAgent> = {},
): BoundAgent {
  return {
    agentCode,
    agentName: `${agentCode} 이름`,
    status: "READY",
    restartRequired: false,
    applyFailed: false,
    removed: false,
    skippedSkills: [],
    installStalled: false,
    ...overrides,
  };
}

function auto(
  status: AutoSpecialist["status"],
  agentCode: string | null = null,
): AutoSpecialist {
  return {
    status,
    agentCode,
    agentName: agentCode,
    reason: status === "FAILED" ? "AGENT_LIMIT_REACHED" : null,
  };
}

const READY = {
  status: "READY" as const,
  available: true,
  primaryCode: "chief",
  justConnected: false,
};

test("저절로 만들기가 실패했으면 다시 만들기를 보인다", () => {
  assert.deepEqual(
    connectedNotice({
      ...READY,
      autoSpecialist: auto("FAILED"),
      bindings: [],
      justConnected: true,
    }),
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
    {
      kind: "attached",
      agentName: "made 이름",
      readiness: "몇 분 안에 자동으로 반영돼요.",
      binding: bound("made", { status: "PENDING" }),
    },
  );
});

test("전문 에이전트가 없으면 막 연결하지 않았어도 만들기를 권한다(기본 비서에만 붙은 연결 포함)", () => {
  assert.deepEqual(
    connectedNotice({ ...READY, autoSpecialist: null, bindings: [] }),
    { kind: "offer" },
  );
  assert.deepEqual(
    connectedNotice({
      ...READY,
      autoSpecialist: auto("SKIPPED"),
      bindings: [bound("chief")],
    }),
    { kind: "offer" },
  );
});

test("막 연결했고 쓰는 전문 에이전트가 있으면 그 에이전트에서 쓴다고 알리고, 아니면 안내가 없다", () => {
  const bindings = [bound("chief"), bound("shop")];
  assert.deepEqual(
    connectedNotice({
      ...READY,
      autoSpecialist: null,
      bindings,
      justConnected: true,
    }),
    {
      kind: "using",
      agentName: "shop 이름",
      readiness: "바로 쓸 수 있어요.",
      binding: bound("shop"),
    },
  );
  assert.equal(
    connectedNotice({ ...READY, autoSpecialist: null, bindings }),
    null,
  );
});

test("준비되지 않았거나 목록에서 빠진 연결에는 안내가 없다", () => {
  assert.equal(
    connectedNotice({
      ...READY,
      status: "PENDING",
      autoSpecialist: null,
      bindings: [],
    }),
    null,
  );
  assert.equal(
    connectedNotice({
      ...READY,
      available: false,
      autoSpecialist: null,
      bindings: [],
    }),
    null,
  );
});

test("기본 비서를 읽지 못했으면 모든 바인딩을 전문 에이전트로 본다", () => {
  assert.equal(
    connectedNotice({
      ...READY,
      primaryCode: null,
      autoSpecialist: null,
      bindings: [bound("chief")],
    }),
    null,
  );
});

test("붙인 직후 언제 쓸 수 있는지 알린다", () => {
  assert.equal(
    boundReadiness({
      status: "READY",
      restartRequired: false,
      applyFailed: false,
    }),
    "바로 쓸 수 있어요.",
  );
  assert.equal(
    boundReadiness({
      status: "PENDING",
      restartRequired: false,
      applyFailed: false,
    }),
    "몇 분 안에 자동으로 반영돼요.",
  );
  assert.equal(
    boundReadiness({
      status: "PENDING",
      restartRequired: true,
      applyFailed: false,
    }),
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

test("없앤 플러그인은 반영에 실패했거나 붙어 있어도 쓸 수 없다고만 알린다", () => {
  for (const view of [
    {
      status: "PENDING" as const,
      restartRequired: true,
      applyFailed: true,
      skippedSkills: [],
    },
    {
      status: "READY" as const,
      restartRequired: false,
      applyFailed: false,
      skippedSkills: [],
    },
  ]) {
    assert.equal(
      boundReadiness({ ...view, removed: true }),
      "지금은 쓸 수 없어요.",
    );
    assert.equal(bindingStateLabel({ ...view, removed: true }), "쓸 수 없음");
    assert.equal(startReady({ ...view, removed: true }), false);
  }
});

test("시작 단추는 바로 쓸 수 있고 실행 공간 까닭으로 빠진 스킬이 없을 때만 누를 수 있다", () => {
  const ready = {
    status: "READY" as const,
    restartRequired: false,
    applyFailed: false,
    removed: false,
    skippedSkills: [],
  };
  assert.equal(startReady(ready), true);
  assert.equal(startReady({ ...ready, status: "PENDING" }), false);
  assert.equal(startReady({ ...ready, status: null }), false);
  assert.equal(startReady({ ...ready, restartRequired: true }), false);
  assert.equal(startReady({ ...ready, applyFailed: true }), false);
  for (const reason of [
    "terminal_off",
    "sandbox_unregistered",
    "sandbox_env_missing",
  ])
    assert.equal(
      startReady({
        ...ready,
        skippedSkills: [{ name: "a", reasons: [reason] }],
      }),
      false,
      reason,
    );
  // 이름 겹침만으로 빠진 스킬은 실행 공간 까닭이 아니다.
  assert.equal(
    startReady({
      ...ready,
      skippedSkills: [{ name: "a", reasons: ["name_taken"] }],
    }),
    true,
  );
});

test("셸이 켜졌으면 경고를, 꺼졌는데 스킬이 빠졌으면 셸 없음 안내를, 켜졌는데 빠졌으면 빠진 스킬 문구를 보인다", () => {
  const missing = [
    { name: "a", reasons: ["sandbox_env_missing"] },
    { name: "b", reasons: ["sandbox_env_missing"] },
  ];
  assert.deepEqual(specialistLimits({ skipped: [], terminalOn: true }), {
    shellWarning: true,
    messages: [],
  });
  assert.deepEqual(specialistLimits({ skipped: [], terminalOn: false }), {
    shellWarning: false,
    messages: [],
  });
  assert.deepEqual(specialistLimits({ skipped: missing, terminalOn: false }), {
    shellWarning: false,
    messages: [NO_SHELL_MESSAGE],
  });
  const on = specialistLimits({ skipped: missing, terminalOn: true });
  assert.equal(on.shellWarning, true);
  assert.equal(on.messages.length, 1, "같은 문구는 한 번만 보인다");
  assert.notEqual(on.messages[0], NO_SHELL_MESSAGE);
  // 도구 상태를 읽지 못했으면 셸을 짐작하지 않고 빠진 스킬 문구만 보인다.
  assert.deepEqual(specialistLimits({ skipped: missing, terminalOn: null }), {
    shellWarning: false,
    messages: on.messages,
  });
});
