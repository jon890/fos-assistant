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
  isAwaitingAttach,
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
    // 반영을 기다리는 줄은 서버가 이어 가는 줄이다. 멈춘 줄은 테스트가 거짓으로 준다.
    preparing:
      overrides.status === "PENDING" &&
      !overrides.applyFailed &&
      !overrides.installStalled,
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
  needsShell: false,
};

test("붙이지 못했으면 까닭과 함께 알리고, 독립 기능이면 제목이 다르다", () => {
  const failed = {
    ...READY,
    autoSpecialist: auto("FAILED"),
    // 옛 담당에 붙어 있어도 비서에 붙이지 못한 것을 알린다.
    bindings: [bound("old")],
  };
  assert.deepEqual(connectedNotice(failed), {
    kind: "failed",
    title: "비서에 붙이지 못했어요",
    reason: "AGENT_LIMIT_REACHED",
  });
  assert.deepEqual(connectedNotice({ ...failed, needsShell: true }), {
    kind: "failed",
    title: "이 서비스를 쓸 에이전트를 준비하지 못했어요",
    reason: "AGENT_LIMIT_REACHED",
  });
});

test("비서에 붙었으면 비서가 바로 쓴다고 알리고 사용 시점을 붙인다", () => {
  const chief = bound("chief", { status: "PENDING" });
  assert.deepEqual(
    connectedNotice({
      ...READY,
      autoSpecialist: auto("ATTACHED", "chief"),
      bindings: [bound("old"), chief],
      justConnected: true,
    }),
    {
      kind: "connected",
      text: "연결한 서비스는 비서가 직접 써요. 몇 분 안에 자동으로 반영돼요.",
      binding: chief,
    },
  );
});

test("독립 기능의 에이전트에 붙었으면 그 에이전트에게 맡긴다고 알린다", () => {
  assert.deepEqual(
    connectedNotice({
      ...READY,
      needsShell: true,
      autoSpecialist: auto("ATTACHED", "career"),
      bindings: [bound("career")],
      justConnected: true,
    }),
    {
      kind: "connected",
      text: "「career 이름」에서 이 서비스를 써요. 비서에게 부탁하면 이 에이전트에게 맡겨요. 바로 쓸 수 있어요.",
      binding: bound("career"),
    },
  );
});

test("붙은 곳이 없으면 곧 붙는다고 알리고, 저절로 붙이지 않는 독립 기능이면 안내가 없다", () => {
  const empty = { ...READY, autoSpecialist: null, bindings: [] };
  assert.deepEqual(connectedNotice(empty), {
    kind: "waiting",
    text: "아직 비서에 붙지 않았어요. 몇 분 안에 자동으로 붙어요.",
    binding: null,
  });
  assert.equal(connectedNotice({ ...empty, needsShell: true }), null);
});

test("붙은 곳이 없어 저절로 붙기를 기다릴 때만 다시 읽는다", () => {
  const empty = { ...READY, autoSpecialist: null, bindings: [] };
  assert.equal(isAwaitingAttach(empty), true);
  assert.equal(isAwaitingAttach({ ...empty, needsShell: true }), false);
  assert.equal(isAwaitingAttach({ ...empty, status: "PENDING" }), false);
  assert.equal(isAwaitingAttach({ ...empty, available: false }), false);
  assert.equal(
    isAwaitingAttach({ ...empty, autoSpecialist: auto("FAILED") }),
    false,
  );
  assert.equal(
    isAwaitingAttach({ ...empty, bindings: [bound("chief")] }),
    false,
  );
});

test("결과 없이 막 연결했으면 비서를 먼저 알리고, 막 연결하지 않았으면 안내가 없다", () => {
  const input = {
    ...READY,
    autoSpecialist: null,
    bindings: [bound("shop"), bound("chief")],
  };
  assert.deepEqual(connectedNotice({ ...input, justConnected: true }), {
    kind: "connected",
    text: "연결한 서비스는 비서가 직접 써요. 바로 쓸 수 있어요.",
    binding: bound("chief"),
  });
  assert.equal(connectedNotice(input), null);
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

test("기본 비서를 읽지 못했으면 맡긴다는 말 없이 에이전트 이름으로만 알린다", () => {
  assert.deepEqual(
    connectedNotice({
      ...READY,
      primaryCode: null,
      autoSpecialist: null,
      bindings: [bound("chief")],
      justConnected: true,
    }),
    {
      kind: "connected",
      text: "「chief 이름」에서 이 서비스를 써요. 바로 쓸 수 있어요.",
      binding: bound("chief"),
    },
  );
});

test("붙인 직후 언제 쓸 수 있는지 알린다", () => {
  assert.equal(
    boundReadiness({
      status: "READY",
      restartRequired: false,
      applyFailed: false,
      installStalled: false,
      preparing: false,
    }),
    "바로 쓸 수 있어요.",
  );
  assert.equal(
    boundReadiness({
      status: "PENDING",
      restartRequired: false,
      applyFailed: false,
      installStalled: false,
      preparing: true,
    }),
    "몇 분 안에 자동으로 반영돼요.",
  );
  assert.equal(
    boundReadiness({
      status: "PENDING",
      restartRequired: true,
      applyFailed: false,
      installStalled: false,
      preparing: true,
    }),
    "자동으로 반영하고 있어요. 대화가 없는 틈에 반영돼서 조금 걸릴 수 있어요.",
  );
  assert.equal(
    boundReadiness({
      status: "PENDING",
      restartRequired: true,
      applyFailed: true,
      installStalled: false,
      preparing: false,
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
      installStalled: false,
      preparing: false,
      skippedSkills: [],
    },
    {
      status: "READY" as const,
      restartRequired: false,
      applyFailed: false,
      installStalled: false,
      preparing: false,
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

test("첫 설치가 실패해 멈춘 바인딩은 배지와 안내 모두 붙이지 못했다고 알린다", () => {
  const stalled = {
    status: "PENDING" as const,
    restartRequired: false,
    applyFailed: false,
    installStalled: true,
    preparing: false,
  };
  assert.equal(bindingStateLabel(stalled), "붙이지 못함");
  assert.equal(
    boundReadiness(stalled),
    "붙이지 못했어요. 「연결 다시 확인」 을 눌러 주세요.",
  );
  assert.equal(
    bindingStateLabel({ ...stalled, installStalled: false, preparing: true }),
    "붙이는 중",
  );
  assert.equal(
    bindingStateLabel({ ...stalled, applyFailed: true }),
    "반영 실패",
  );
  assert.equal(bindingStateLabel({ ...stalled, removed: true }), "쓸 수 없음");
});

test("설치는 됐지만 쓸 수 있는지 확인하지 못한 채 멈춘 바인딩은 배지와 안내 모두 기다리라고 하지 않는다", () => {
  const unconfirmed = bound("chief", { status: "PENDING", preparing: false });
  assert.equal(bindingStateLabel(unconfirmed), "확인하지 못함");
  assert.equal(
    boundReadiness(unconfirmed),
    "쓸 수 있는지 확인하지 못했어요. 「연결 다시 확인」 을 눌러 주세요.",
  );
  assert.equal(
    bindingStateLabel({ ...unconfirmed, preparing: true }),
    "붙이는 중",
  );
});

test("막 연결했어도 반영이 실패했거나 설치가 멈췄으면 비서가 쓴다는 말 없이 실패만 알린다", () => {
  for (const [change, text] of [
    [{ applyFailed: true }, "반영하지 못했어요. 관리자에게 알렸어요."],
    [
      { installStalled: true },
      "붙이지 못했어요. 「연결 다시 확인」 을 눌러 주세요.",
    ],
    [
      { preparing: false },
      "쓸 수 있는지 확인하지 못했어요. 「연결 다시 확인」 을 눌러 주세요.",
    ],
  ] as const) {
    const bindings = [bound("chief", { status: "PENDING", ...change })];
    assert.deepEqual(
      connectedNotice({
        ...READY,
        autoSpecialist: null,
        bindings,
        justConnected: true,
      }),
      { kind: "stopped", text },
    );
    assert.deepEqual(
      connectedNotice({
        ...READY,
        needsShell: true,
        autoSpecialist: auto("ATTACHED", "chief"),
        bindings,
      }),
      { kind: "stopped", text },
    );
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
