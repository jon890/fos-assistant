import assert from "node:assert/strict";
import test, { type TestContext } from "node:test";
import { createElement, type ComponentType } from "react";
import { BINDING_POLL_MS } from "../../packages/shared/src/lib/binding-poll.ts";
import {
  answerRequests,
  loadMounted,
  mount,
  pass,
  settle,
  type Asked,
} from "./mounted-screen.ts";

/**
 * 에이전트 상세의 「이 에이전트가 쓰는 연결」 이 상태마다 보이는 글과 단추, 붙이고 떼는 요청, 반영을 다시 읽는 때를 실제 부품으로 띄워 본다.
 * 실제 서버에 붙이고 떼기와 배치는 agent-connections.spec.ts 가 본다.
 */

const { AgentDetailBody } = loadMounted<{
  AgentDetailBody: ComponentType<Record<string, unknown>>;
}>("packages/shared/src/components/agent/agent-detail-body.tsx");
const { BoundAgents } = loadMounted<{
  BoundAgents: ComponentType<{ bindings: object[] }>;
}>("src/components/connector/connector-bound-agents.tsx");

const TITLE = "검사용 메모";
const RISK =
  "이 에이전트가 이 서비스의 도구를 직접 써요. 명령 실행이나 파일 도구를 함께 쓰면 연결 정보에 접근할 수 있어요. 읽은 내용이 다른 도구를 통해 인터넷으로 나갈 수도 있어요.";
const SHELL_RISK =
  "셸이 켜진 에이전트는 실행 공간 안에서 읽은 내용을 인터넷으로 보낼 수 있어요.";
const LIST = "/api/agents/notes-agent/connections";
const ONE = `${LIST}/demo-notes`;
type View = Record<string, unknown>;

const UNBOUND: View = {
  connectorId: "demo-notes",
  title: TITLE,
  connectionStatus: "READY",
  toolCount: 4,
  bound: false,
  status: null,
  restartRequired: false,
  applyFailed: false,
  installStalled: false,
  preparing: false,
  removed: false,
  skills: [],
  skippedSkills: [],
};
/** 붙인 직후 서버가 주는 바인딩이다. */
const PENDING: View = {
  ...UNBOUND,
  bound: true,
  status: "PENDING",
  preparing: true,
};
const terminal = (enabled: boolean) => ({
  toolsets: [
    {
      name: "terminal",
      label: "명령 실행",
      description: "",
      tier: "OWNER",
      enabled,
      editable: true,
      requiresPrivate: false,
    },
  ],
  unclassifiedEnabled: [],
  shellOrFileEnabled: enabled,
  skillsEnabled: false,
});
const OFF = { ok: true, data: { initialTools: terminal(false), admin: false } };

/** 붙인 결과가 `bound` 인 에이전트 상세를 띄운다. `answer` 가 먼저 답하고, undefined 면 붙인 결과나 뗀 결과다. */
async function detail(
  t: TestContext,
  {
    bound = PENDING,
    connection = UNBOUND,
    answer = () => undefined,
    ...props
  }: {
    bound?: View;
    connection?: View;
    answer?: (asked: Asked) => unknown;
    tools?: object;
    initialVisibility?: string;
  } = {},
) {
  const asked = answerRequests(
    t,
    async (request) =>
      (await answer(request)) ??
      (request.method === "PUT"
        ? bound
        : request.method === "DELETE"
          ? new Response(null, { status: 204 })
          : { connections: [bound], blockedReason: null }),
  );
  const screen = await mount(
    t,
    createElement(AgentDetailBody, {
      code: "notes-agent",
      name: "연결 쓰는 비서",
      initialPersona: null,
      tools: OFF,
      skills: null,
      proactiveCheck: null,
      initialVisibility: "PRIVATE",
      canManageAccess: false,
      listHref: "/agents",
      connections: {
        ok: true,
        data: { connections: [connection], blockedReason: null },
      },
      ...props,
    }),
  );
  const row = screen.one("agent-connection");
  const dialog = () => screen.role("alertdialog")[0];
  return {
    asked,
    screen,
    row,
    dialog,
    state: () => row.one("agent-connection-state").text,
    actions: () => row.buttons().map((button) => button.text),
    async bind() {
      await row.click("붙이기");
      await dialog()!.click("붙이기");
    },
    reads: () => asked.filter((item) => item.path === LIST).length,
  };
}

test("붙이기는 위험을 알리는 확인 창을 거쳐 요청하고, 떼면 붙인 안내가 모두 사라진다", async (t) => {
  const { asked, row, dialog, state, actions } = await detail(t);
  assert.ok(row.text.includes(TITLE));
  assert.equal(row.one("connector-details").tags("p")[0]!.text, "도구 4개");
  assert.equal(state(), "붙지 않음");
  await row.click("붙이기");
  assert.equal(dialog()!.tags("h2")[0]!.text, `${TITLE} 연결을 붙일까요?`);
  assert.ok(dialog()!.text.includes(RISK));
  assert.ok(!dialog()!.text.includes(SHELL_RISK));
  assert.equal(asked.length, 0, "확인하기 전에는 요청하지 않는다");
  await dialog()!.click("붙이기");
  assert.equal(dialog(), undefined);
  assert.equal(state(), "붙이는 중");
  assert.match(row.text, /몇 분 안에 자동으로 반영돼요\./);
  assert.deepEqual(actions(), ["떼기"]);

  await row.click("떼기");
  assert.deepEqual(
    asked.map(({ method, path }) => `${method} ${path}`),
    [`PUT ${ONE}`, `DELETE ${ONE}`],
  );
  assert.equal(state(), "붙지 않음");
  assert.doesNotMatch(row.text, /반영돼요|쓸 수 있어요/);
  assert.deepEqual(actions(), ["붙이기"]);
});

test("붙이기가 실패하면 창에 까닭을 남기고 서버에 남은 바인딩을 다시 읽어 보인다", async (t) => {
  const { row, dialog, state, actions, bind, reads } = await detail(t, {
    answer: ({ method }) =>
      method === "PUT"
        ? Response.json(
            { code: "CONNECTOR_OPERATION_FAILED", message: "실패" },
            { status: 502 },
          )
        : undefined,
  });
  await bind();
  assert.equal(dialog()!.role("alert")[0]!.text, "연결을 마치지 못했어요.");
  assert.equal(reads(), 1);
  assert.equal(state(), "붙이는 중");
  assert.deepEqual(actions(), ["떼기"]);
  assert.match(row.text, /몇 분 안에 자동으로 반영돼요\./);
});

for (const [name, given, label, text] of [
  [
    "재시작을 기다리지 않는 READY",
    { status: "READY", restartRequired: false },
    "붙음",
    "바로 쓸 수 있어요.",
  ],
  [
    "재시작을 기다리는 READY",
    { status: "READY", restartRequired: true },
    "붙이는 중",
    "자동으로 반영하고 있어요. 대화가 없는 틈에 반영돼서 조금 걸릴 수 있어요.",
  ],
  [
    "첫 설치가 멈춘 바인딩",
    { installStalled: true },
    "붙이지 못함",
    "붙이지 못했어요. 연결 화면에서 「연결 다시 확인」 을 눌러 주세요.",
  ],
  [
    "자동 반영이 실패한 바인딩",
    { applyFailed: true },
    "반영 실패",
    "반영하지 못했어요. 관리자에게 알렸어요.",
  ],
] as const)
  test(`${name}은 「${label}」 과 그 안내만 보이고 떼면 사라진다`, async (t) => {
    const { row, state, bind } = await detail(t, {
      bound: { ...PENDING, preparing: false, ...given },
    });
    await bind();
    assert.equal(state(), label);
    assert.ok(row.text.includes(text), row.text);
    assert.doesNotMatch(row.text, /몇 분 안에|관리자가 반영을 확인하면/);
    assert.deepEqual(
      row.links("연결 화면").map((link) => link.attr("href")),
      "installStalled" in given ? ["/connections/demo-notes"] : [],
    );
    await row.click("떼기");
    assert.equal(state(), "붙지 않음");
    assert.ok(!row.text.includes(text));
    assert.doesNotMatch(row.text, /쓸 수 있어요\./);
  });

test("연결 화면의 붙인 에이전트도 첫 설치가 멈췄으면 붙이지 못함이다", async (t) => {
  const screen = await mount(
    t,
    createElement(BoundAgents, {
      bindings: [
        {
          ...PENDING,
          agentCode: "notes-agent",
          agentName: "연결 쓰는 비서",
          installStalled: true,
          preparing: false,
        },
      ],
    }),
  );
  assert.equal(
    screen.one("connection-binding").text,
    "연결 쓰는 비서붙이지 못함",
  );
});

test("그룹에 공개한 에이전트에는 붙이기 단추 대신 까닭을 보인다", async (t) => {
  const { screen, row, actions } = await detail(t, {
    initialVisibility: "GROUP",
  });
  assert.match(screen.text, /비공개 에이전트에만 붙일 수 있어요\./);
  assert.ok(row.text.includes(TITLE));
  assert.deepEqual(actions(), []);
});

test("없앤 플러그인은 반영 실패 대신 쓸 수 없다고 알리고 떼기만 되며, 떼면 단추가 없다", async (t) => {
  const { row, state, actions, bind } = await detail(t, {
    bound: {
      ...PENDING,
      preparing: false,
      applyFailed: true,
      removed: true,
      skippedSkills: [{ name: "demo-runner", reasons: ["terminal_off"] }],
    },
  });
  await bind();
  assert.match(row.text, /지금은 쓸 수 없어요\./);
  assert.ok(!row.text.includes("반영하지 못했어요"));
  assert.equal(state(), "쓸 수 없음");
  assert.equal(row.all("agent-connection-skipped-skill").length, 0);
  assert.deepEqual(actions(), ["떼기"]);
  await row.click("떼기");
  assert.equal(state(), "붙지 않음");
  assert.match(row.text, /지금은 쓸 수 없어요\./);
  assert.deepEqual(actions(), []);
});

test("설치되지 않은 스킬은 이름과 고치는 방법을 까닭마다 보이고 떼면 사라진다", async (t) => {
  const { row, bind } = await detail(t, {
    bound: {
      ...PENDING,
      skills: ["demo-runner", "demo-report", "demo-tool"],
      skippedSkills: [
        { name: "demo-runner", reasons: ["terminal_off"] },
        { name: "demo-report", reasons: ["name_taken", "sandbox_env_missing"] },
        {
          name: "demo-tool",
          reasons: ["terminal_off", "sandbox_unregistered"],
        },
      ],
    },
  });
  const skipped = () =>
    row
      .all("agent-connection-skipped-skill")
      .map((item) => item.tags("p").map((line) => line.text));
  const noRoom =
    "이 에이전트에는 이 스킬을 돌릴 실행 환경이 없어요. 관리자에게 문의해 주세요.";
  assert.deepEqual(skipped(), []);
  await bind();
  assert.deepEqual(skipped(), [
    [
      "demo-runner 스킬은 함께 설치되지 않았어요.",
      "터미널을 켜면 잠시 뒤 함께 설치돼요.",
    ],
    [
      "demo-report 스킬은 함께 설치되지 않았어요.",
      "같은 이름의 스킬이 이미 있어요. 그 스킬의 이름을 바꾸거나 지우면 함께 설치돼요.",
      noRoom,
    ],
    ["demo-tool 스킬은 함께 설치되지 않았어요.", noRoom],
  ]);
  // 설치될 스킬이 하나도 없으니 스킬 도구를 켜라는 안내는 없다.
  assert.ok(!row.text.includes("지침을 쓰려면 스킬 도구를 켜세요."));
  await row.click("떼기");
  assert.deepEqual(skipped(), []);
});

test("붙이기 확인 창은 도구를 읽지 못했거나 셸을 켠 뒤에만 셸의 위험을 알린다", async (t) => {
  const failed = await detail(t, {
    tools: { ok: false, message: "도구를 읽지 못했어요." },
  });
  await failed.row.click("붙이기");
  assert.ok(failed.dialog()!.text.includes(SHELL_RISK));

  const { screen, row, dialog } = await detail(t, {
    answer: ({ path }) =>
      path.endsWith("/enabled") ? terminal(true) : undefined,
  });
  await row.click("붙이기");
  assert.ok(!dialog()!.text.includes(SHELL_RISK));
  await screen.role("switch")[0]!.click();
  assert.equal(screen.role("switch")[0]!.attr("aria-checked"), "true");
  assert.ok(dialog()!.text.includes(SHELL_RISK));
});

test("붙인 뒤 반영을 기다리는 동안만 다시 읽어 붙음으로 바꾸고, 끝나면 더 읽지 않는다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  let listed = PENDING;
  const { row, state, bind, reads } = await detail(t, {
    answer: ({ path }) =>
      path === LIST
        ? { connections: [listed], blockedReason: null }
        : undefined,
  });
  await bind();
  await pass(t, BINDING_POLL_MS);
  assert.equal(state(), "붙이는 중");
  assert.equal(reads(), 1);
  listed = { ...PENDING, status: "READY", preparing: false };
  await pass(t, BINDING_POLL_MS);
  assert.equal(state(), "붙음");
  assert.match(row.text, /바로 쓸 수 있어요\./);
  await pass(t, BINDING_POLL_MS * 3);
  assert.equal(reads(), 2);
});

test("다시 읽는 사이 뗀 연결을 늦게 온 낡은 목록이 되살리지 않는다", async (t) => {
  t.mock.timers.enable({ apis: ["setTimeout"] });
  let release = () => {};
  const held = new Promise<void>((done) => (release = done));
  const { row, state, bind, reads } = await detail(t, {
    answer: async ({ path }) => {
      if (path === LIST) await held;
      return undefined;
    },
  });
  await bind();
  await pass(t, BINDING_POLL_MS);
  assert.equal(reads(), 1);
  await row.click("떼기");
  assert.equal(state(), "붙지 않음");
  release();
  await settle();
  assert.equal(state(), "붙지 않음");
});
