import assert from "node:assert/strict";
import test from "node:test";
import type {
  BoundAgent,
  ConnectorTool,
} from "../../packages/shared/src/lib/connection.ts";
import {
  abilities,
  actionSentence,
  examplesSentence,
  secretSentence,
  toolGroups,
} from "../../packages/shared/src/lib/connection-explain.ts";

function tool(
  name: string,
  risk: ConnectorTool["risk"],
  guarded = false,
): ConnectorTool {
  return {
    name,
    title: null,
    risk,
    approval: "NONE",
    grant: false,
    summary: null,
    guarded,
  };
}

function bound(change: Partial<BoundAgent> = {}): BoundAgent {
  return {
    agentCode: "assistant",
    agentName: "비서",
    status: "READY",
    restartRequired: false,
    applyFailed: false,
    removed: false,
    skippedSkills: [],
    installStalled: false,
    // 반영을 기다리는 줄은 서버가 이어 가는 줄이다. 멈춘 줄은 테스트가 거짓으로 준다.
    preparing:
      change.status === "PENDING" &&
      !change.applyFailed &&
      !change.installStalled,
    ...change,
  };
}

/** 비서에 붙어 쓸 수 있는 연결에서 바꾼 칸만 다른 상태의 머리 글과 까닭이다. */
function view(change: Partial<Parameters<typeof abilities>[0]> = {}) {
  const result = abilities({
    available: true,
    status: "READY",
    reconnectRequired: false,
    bindings: [bound()],
    autoSpecialist: null,
    needsShell: false,
    ...change,
  });
  return result && [result.state, result.heading, result.reason];
}

const autoFailed = {
  status: "FAILED",
  agentCode: null,
  agentName: null,
  reason: null,
} as const;

test("할 수 있는 일의 머리 글은 연결의 지금 상태를 따른다", () => {
  assert.deepEqual(view(), ["READY", "할 수 있는 일", null]);
  assert.deepEqual(view({ status: "DISCONNECTED", bindings: [] }), [
    "DISCONNECTED",
    "연결하면 할 수 있는 일",
    null,
  ]);
  const waiting = ["WAITING", "곧 할 수 있는 일", "몇 분 안에 쓸 수 있어요."];
  assert.deepEqual(view({ bindings: [] }), waiting);
  assert.deepEqual(view({ bindings: [bound({ status: "PENDING" })] }), waiting);
  assert.deepEqual(
    view({ bindings: [bound({ restartRequired: true })] }),
    waiting,
  );
  const reconnect = ["RECONNECT", "다시 연결하면 할 수 있는 일", null];
  assert.deepEqual(view({ reconnectRequired: true }), reconnect);
  assert.deepEqual(view({ status: "PENDING" }), reconnect);
});

test("붙이지 못했거나 반영에 실패하면 지금은 할 수 없는 일과 까닭을 보인다", () => {
  const heading = "지금은 할 수 없는 일";
  assert.deepEqual(view({ bindings: [], autoSpecialist: autoFailed }), [
    "FAILED",
    heading,
    "비서에 붙이지 못했어요.",
  ]);
  assert.deepEqual(
    view({ bindings: [bound({ status: "PENDING", applyFailed: true })] }),
    ["FAILED", heading, "반영하지 못했어요. 관리자에게 알렸어요."],
  );
});

test("독립 기능은 그 기능의 에이전트에 붙은 상태를 따르고, 붙은 곳이 없으면 기다리라고 하지 않는다", () => {
  assert.equal(view({ needsShell: true })?.[0], "READY");
  assert.deepEqual(view({ needsShell: true, bindings: [] }), [
    "FAILED",
    "지금은 할 수 없는 일",
    "이 서비스를 쓰는 에이전트가 없어요. 에이전트에 붙여 주세요.",
  ]);
  assert.equal(
    view({ needsShell: true, bindings: [], autoSpecialist: autoFailed })?.[2],
    "이 서비스를 쓸 에이전트를 준비하지 못했어요.",
  );
});

test("붙이기가 실패했으면 반영을 기다리는 바인딩이 함께 와도 기다리라고 하지 않는다", () => {
  const pending = [bound({ status: "PENDING" })];
  assert.deepEqual(
    view({ needsShell: true, bindings: pending, autoSpecialist: autoFailed }),
    [
      "FAILED",
      "지금은 할 수 없는 일",
      "이 서비스를 쓸 에이전트를 준비하지 못했어요.",
    ],
  );
  assert.equal(
    view({ bindings: pending, autoSpecialist: autoFailed })?.[2],
    "비서에 붙이지 못했어요.",
  );
  assert.equal(view({ autoSpecialist: autoFailed })?.[0], "READY");
});

test("실패 기록이 없어도 멈춘 설치면 기다리라고 하지 않고, 다른 곳이 반영 중이면 기다린다", () => {
  const stalled = bound({ status: "PENDING", installStalled: true });
  assert.deepEqual(view({ needsShell: true, bindings: [stalled] }), [
    "FAILED",
    "지금은 할 수 없는 일",
    "붙이지 못했어요. 「연결 다시 확인」 을 눌러 주세요.",
  ]);
  assert.equal(
    view({ bindings: [stalled, bound({ status: "PENDING" })] })?.[0],
    "WAITING",
  );
});

test("설치는 됐지만 확인만 실패해 멈춘 바인딩이면 기다리라고 하지 않는다", () => {
  assert.deepEqual(
    view({ bindings: [bound({ status: "PENDING", preparing: false })] }),
    [
      "FAILED",
      "지금은 할 수 없는 일",
      "쓸 수 있는지 확인하지 못했어요. 「연결 다시 확인」 을 눌러 주세요.",
    ],
  );
});

test("쓸 수 있는 에이전트가 하나라도 있으면 다른 곳의 실패와 상관없이 할 수 있는 일이다", () => {
  assert.equal(
    view({
      bindings: [bound({ applyFailed: true }), bound({ agentCode: "other" })],
    })?.[0],
    "READY",
  );
});

test("운영 목록에서 빠진 플러그인은 할 수 있는 일을 그리지 않는다", () => {
  assert.equal(view({ available: false }), null);
});

test("도구는 하는 방식으로 묶고 돈 도구는 보호 선언이 연 것만 승인 묶음에 든다", () => {
  const { groups, blocked } = toolGroups([
    tool("remove", "DESTRUCTIVE"),
    tool("order", "FINANCIAL", true),
    tool("list", "READ"),
    tool("read", "SENSITIVE"),
    tool("write", "WRITE"),
    tool("buy", "PURCHASE"),
  ]);
  assert.deepEqual(
    groups.map((group) => [group.title, group.tools.map((item) => item.name)]),
    [
      ["볼 수 있는 것", ["list", "read"]],
      ["부탁하면 바로 하는 일", ["remove", "write"]],
      ["승인한 뒤에만 하는 일", ["order"]],
    ],
  );
  assert.equal(blocked, 1);
});

test("도구가 없는 묶음은 만들지 않는다", () => {
  assert.deepEqual(
    toolGroups([tool("list", "READ")]).groups.map((group) => group.kind),
    ["VIEW"],
  );
  assert.deepEqual(toolGroups([]), { groups: [], blocked: 0 });
});

test("맡길 수 있는 일은 예시 제목을 한 줄로 잇고 예시가 없으면 없다", () => {
  assert.equal(
    examplesSentence(["이슈 등록하기", "PR 리뷰하기"]),
    "이슈 등록하기, PR 리뷰하기 같은 일을 맡길 수 있어요.",
  );
  assert.equal(examplesSentence([]), null);
});

test("실행 방식마다 한 문장이 있고 값을 모르면 없다", () => {
  assert.equal(actionSentence("READ_ONLY"), "보기만 하고 바꾸지 않아요.");
  assert.equal(
    actionSentence("APPROVED_ONLY"),
    "주문은 한 건씩 승인한 뒤에만 해요.",
  );
  assert.equal(actionSentence(null), null);
});

test("지키는 방법은 값 입력과 단추 연결이 다르고, 사본이 남으면 암호화한다고 말하지 않는다", () => {
  assert.match(
    secretSentence({ secretCopied: false, provider: null }),
    /^비밀번호와 키는 암호화해 저장하고/,
  );
  assert.match(
    secretSentence({ secretCopied: false, provider: "Google" }),
    /^로그인은 Google 화면에서 해서/,
  );
  for (const provider of [null, "Google"])
    assert.equal(
      secretSentence({ secretCopied: true, provider }),
      "넣은 값은 비서의 설정에도 저장돼요. 연결을 끊으면 지워요.",
    );
});
