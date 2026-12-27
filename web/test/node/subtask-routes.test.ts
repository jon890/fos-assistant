import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as taskCard from "../../src/lib/task-card.ts";
import * as workCard from "../../src/lib/work-card.ts";
import * as workReport from "../../src/lib/work-report.ts";
import * as conversationId from "../../src/lib/conversation-id.ts";
import { contractCalls } from "./contract-call.ts";

/** 큰 작업 카드 줄의 그만두기와 결과 읽기 라우트를 본다(docs/features/agent/multi-task-card/design.md 의 「그만두기」, 「줄 읽기 API」). */

const CONVERSATION = "0190f5b4-0000-7000-8000-000000000001";

const CARD = {
  taskId: null,
  workId: 7,
  answerExecutionId: 3,
  anchorMessageId: null,
  summarizing: false,
  resultDelivery: null,
  state: "RUNNING",
  agent: null,
  startedAt: "2026-12-06T00:00:00Z",
  handoffIds: [],
  approvalIds: [],
  resultMessageId: null,
  resultExecutionId: null,
  subtasks: [
    {
      subtaskId: 11,
      name: "올리브영 조회",
      state: "SUCCEEDED",
      handoffIds: [],
      approvalIds: [],
    },
    {
      subtaskId: 12,
      name: "쿠팡 조회",
      state: "STOPPED",
      handoffIds: [],
      approvalIds: [],
    },
  ],
};

type Params = { conversationId: string; workId: string; subtaskId: string };
type Handler = (
  request: Request,
  context: { params: Promise<Params> },
) => Promise<Response>;

/** 실제 라우트를 실행한다. Control Plane 호출과 오류 응답 도우미만 바꾼다. 받은 경로를 `calls` 에 남긴다. */
async function load(
  kind: "stop" | "result" | "steps",
  answer: unknown,
  calls: unknown[],
): Promise<Record<string, Handler>> {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": {
      ...contractCalls(async (path: string, init: unknown) => {
        calls.push(init === undefined ? { path } : { path, init });
        return { ok: true, status: 200, data: answer };
      }),
    },
    "@/lib/connector-action-route": {
      connectorActionResponse: () => new Response(null, { status: 502 }),
      invalidConnectorActionRequest: () => new Response(null, { status: 400 }),
    },
    "@/lib/conversation-id": conversationId,
    "@/lib/task-card": taskCard,
    "@/lib/work-card": workCard,
    "@/lib/work-report": workReport,
    "@/lib/same-origin": {
      rejectCrossOrigin: (request: Request) =>
        request.headers.get("origin") === "https://evil.example.test"
          ? new Response(null, { status: 403 })
          : null,
    },
  };
  const source = await readFile(
    new URL(
      `../../src/app/api/chat/conversations/[conversationId]/works/[workId]/subtasks/[subtaskId]/${kind}/route.ts`,
      import.meta.url,
    ),
    "utf8",
  );
  const compiled = ts.transpileModule(source, {
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
    },
  }).outputText;
  const module = { exports: {} };
  vm.runInNewContext(compiled, {
    URL,
    module,
    exports: module.exports,
    require: (name: string) => dependencies[name] ?? webRequire(name),
  });
  return module.exports as Record<string, Handler>;
}

async function stop(
  workId: string,
  subtaskId: string,
  answer: unknown,
  calls: unknown[] = [],
  origin?: string,
) {
  const route = await load("stop", answer, calls);
  const headers: Record<string, string> = origin ? { origin } : {};
  return route.POST(
    new Request("http://localhost/", { method: "POST", headers }),
    {
      params: Promise.resolve({
        conversationId: CONVERSATION,
        workId,
        subtaskId,
      }),
    },
  );
}

async function result(
  workId: string,
  subtaskId: string,
  answer: unknown,
  calls: unknown[] = [],
  kind: "result" | "steps" = "result",
  search = "",
) {
  const route = await load(kind, answer, calls);
  return route.GET(new Request(`http://localhost/${search}`), {
    params: Promise.resolve({
      conversationId: CONVERSATION,
      workId,
      subtaskId,
    }),
  });
}

test("줄 그만두기 라우트는 일과 줄 번호를 서버의 줄 그만두기 경로로 넘기고 그만둔 뒤의 일 카드를 돌려준다", async () => {
  const calls: unknown[] = [];
  const response = await stop(
    "7",
    "12",
    { result: "STOPPED", card: CARD },
    calls,
  );

  assert.equal(response.status, 200);
  const body = (await response.json()) as {
    result: string;
    card: { workId: number; subtasks: { state: string }[] };
  };
  assert.equal(body.result, "STOPPED");
  assert.equal(body.card.workId, 7);
  assert.deepEqual(
    body.card.subtasks.map((line) => line.state),
    ["SUCCEEDED", "STOPPED"],
  );
  assert.deepEqual(JSON.parse(JSON.stringify(calls)), [
    {
      path: `/api/v1/chat/conversations/${CONVERSATION}/works/7/subtasks/12/stop`,
      init: { method: "POST" },
    },
  ]);
});

test("줄 그만두기 라우트는 정수가 아닌 번호를 넘기지 않고 400, 다른 출처는 403, 모양이 틀린 답은 502 다", async () => {
  for (const [workId, subtaskId] of [
    ["0", "1"],
    ["7", "-1"],
    ["7", "1a"],
    ["7", "../1"],
  ]) {
    const calls: unknown[] = [];
    const response = await stop(
      workId,
      subtaskId,
      { result: "STOPPED", card: CARD },
      calls,
    );
    assert.equal(response.status, 400, `${workId}/${subtaskId}`);
    assert.deepEqual(calls, []);
  }
  const calls: unknown[] = [];
  assert.equal(
    (
      await stop(
        "7",
        "12",
        { result: "STOPPED", card: CARD },
        calls,
        "https://evil.example.test",
      )
    ).status,
    403,
  );
  assert.deepEqual(calls, []);
  assert.equal((await stop("7", "12", { result: "GONE" })).status, 502);
});

test("줄 결과 라우트는 서버의 줄 결과 경로를 읽어 계약대로 돌려주고, 번호가 틀리면 400, 모양이 틀리면 502 다", async () => {
  const calls: unknown[] = [];
  const response = await result(
    "7",
    "11",
    {
      subtaskId: 11,
      status: "SUCCEEDED",
      text: "올리브영 결제 3건을 찾았어요",
    },
    calls,
  );

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    subtaskId: 11,
    status: "SUCCEEDED",
    text: "올리브영 결제 3건을 찾았어요",
  });
  assert.deepEqual(JSON.parse(JSON.stringify(calls)), [
    {
      path: `/api/v1/chat/conversations/${CONVERSATION}/works/7/subtasks/11/result`,
    },
  ]);
  const none: unknown[] = [];
  assert.equal(
    (
      await result(
        "7",
        "x",
        { subtaskId: 11, status: "SUCCEEDED", text: null },
        none,
      )
    ).status,
    400,
  );
  assert.deepEqual(none, []);
  assert.equal((await result("7", "11", { status: "SUCCEEDED" })).status, 502);
});

test("작업 과정 라우트는 서버의 작업 과정 경로를 읽어 계약대로 돌려주고, 번호가 틀리면 400, 모양이 틀리면 502 다", async () => {
  const calls: unknown[] = [];
  const answer = {
    steps: [
      {
        toolName: "browser_page_click",
        connector: null,
        purpose: "소개 수정 창 열기",
        detail: null,
        durationMs: 1200,
        failed: false,
        blocked: false,
      },
    ],
    truncated: false,
  };
  const response = await result("7", "11", answer, calls, "steps");

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), answer);
  assert.deepEqual(JSON.parse(JSON.stringify(calls)), [
    {
      path: `/api/v1/chat/conversations/${CONVERSATION}/works/7/subtasks/11/steps`,
    },
  ]);
  const none: unknown[] = [];
  assert.equal((await result("0", "11", answer, none, "steps")).status, 400);
  assert.deepEqual(none, []);
  assert.equal(
    (await result("7", "11", { truncated: false }, [], "steps")).status,
    502,
  );
});

test("작업 과정 라우트는 last 를 받으면 마지막 그 줄만 서버에 묻고, last 가 숫자가 아니면 400 이다", async () => {
  const answer = { steps: [], truncated: true };
  const calls: unknown[] = [];
  const response = await result("7", "11", answer, calls, "steps", "?last=3");

  assert.equal(response.status, 200);
  assert.match(JSON.stringify(calls), /last/);
  assert.match(JSON.stringify(calls), /3/);
  const none: unknown[] = [];
  assert.equal(
    (await result("7", "11", answer, none, "steps", "?last=abc")).status,
    400,
  );
  assert.deepEqual(none, []);
});
