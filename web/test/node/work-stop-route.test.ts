import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as taskCard from "../../src/lib/task-card.ts";
import * as conversationId from "../../src/lib/conversation-id.ts";
import { contractCalls } from "./contract-call.ts";

const CONVERSATION = "0190f5b4-0000-7000-8000-000000000001";

const CARD = {
  taskId: null,
  workId: 7,
  answerExecutionId: 3,
  anchorMessageId: null,
  summarizing: false,
  resultDelivery: null,
  state: "STOPPED",
  agent: { code: "shopping", name: "쇼핑 담당", icon: null, color: null },
  startedAt: "2026-11-29T00:00:00Z",
  handoffIds: [],
  approvalIds: [],
  resultMessageId: null,
  resultExecutionId: null,
};

/** 실제 일 그만두기 라우트를 실행한다. Control Plane 호출과 오류 응답 도우미만 바꾼다. 받은 경로를 `calls` 에 남긴다. */
async function stopWork(
  workId: string,
  answer: unknown,
  calls: unknown[] = [],
  origin?: string,
): Promise<Response> {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": {
      ...contractCalls(async (path: string, init: unknown) => {
        calls.push({ path, init });
        return { ok: true, status: 200, data: answer };
      }),
    },
    "@/lib/connector-action-route": {
      connectorActionResponse: () => new Response(null, { status: 502 }),
      invalidConnectorActionRequest: () => new Response(null, { status: 400 }),
    },
    "@/lib/conversation-id": conversationId,
    "@/lib/task-card": taskCard,
    // 다른 출처 판정은 same-origin 의 테스트가 본다. 여기서는 라우트가 그 판정을 먼저 부르는지만 본다.
    "@/lib/same-origin": {
      rejectCrossOrigin: (request: Request) =>
        request.headers.get("origin") === "https://evil.example.test"
          ? new Response(null, { status: 403 })
          : null,
    },
  };
  const source = await readFile(
    new URL(
      "../../src/app/api/chat/conversations/[conversationId]/works/[workId]/stop/route.ts",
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
    module,
    exports: module.exports,
    require: (name: string) => dependencies[name] ?? webRequire(name),
  });
  const route = module.exports as {
    POST: (
      request: Request,
      context: { params: Promise<{ conversationId: string; workId: string }> },
    ) => Promise<Response>;
  };
  const headers: Record<string, string> = origin ? { origin } : {};
  return route.POST(
    new Request("http://localhost/", { method: "POST", headers }),
    {
      params: Promise.resolve({ conversationId: CONVERSATION, workId }),
    },
  );
}

test("일 그만두기 라우트는 일 번호를 서버의 일 그만두기 경로로 넘기고 계약대로 읽은 일 카드를 돌려준다", async () => {
  const calls: unknown[] = [];
  const response = await stopWork(
    "7",
    { result: "STOPPED", card: CARD },
    calls,
  );

  assert.equal(response.status, 200);
  const body = (await response.json()) as {
    result: string;
    card: { taskId: number | null; workId: number };
  };
  assert.equal(body.result, "STOPPED");
  assert.equal(body.card.taskId, null);
  assert.equal(body.card.workId, 7);
  // 라우트는 다른 실행 공간(vm)에서 돌아 객체의 원형이 달라 JSON 으로 맞춰 본다.
  assert.deepEqual(JSON.parse(JSON.stringify(calls)), [
    {
      path: `/api/v1/chat/conversations/${CONVERSATION}/works/7/stop`,
      init: { method: "POST" },
    },
  ]);
});

test("일 그만두기 라우트는 정수가 아닌 일 번호를 Control Plane 에 넘기지 않고 400 이다", async () => {
  for (const workId of ["0", "-1", "7a", "../7"]) {
    const calls: unknown[] = [];
    const response = await stopWork(
      workId,
      { result: "STOPPED", card: CARD },
      calls,
    );
    assert.equal(response.status, 400, workId);
    assert.deepEqual(calls, [], workId);
  }
});

test("일 그만두기 라우트는 모양이 틀린 답을 502 로 바꾼다", async () => {
  const response = await stopWork("7", { result: "GONE" });

  assert.equal(response.status, 502);
});

test("다른 출처의 그만두기 요청은 Control Plane 을 부르지 않고 403 이다", async () => {
  const calls: unknown[] = [];
  const response = await stopWork(
    "7",
    { result: "STOPPED", card: CARD },
    calls,
    "https://evil.example.test",
  );

  assert.equal(response.status, 403);
  assert.deepEqual(calls, []);
});
