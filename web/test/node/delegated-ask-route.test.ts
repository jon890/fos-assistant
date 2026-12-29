import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as conversationId from "../../src/lib/conversation-id.ts";
import * as delegatedAsk from "../../src/lib/delegated-ask.ts";
import { contractCalls } from "./contract-call.ts";

/** 질문 카드의 답 라우트를 본다(docs/features/agent/delegated-ask/design.md 의 「답하기」). */

const CONVERSATION = "0190f5b4-0000-7000-8000-000000000001";

type Params = { conversationId: string; workId: string; askId: string };
type Handler = (
  request: Request,
  context: { params: Promise<Params> },
) => Promise<Response>;
type Answer =
  | { ok: true; status: number; data: unknown }
  | { ok: false; status: number; code: string; message: string };

/** 실제 라우트를 실행한다. Control Plane 호출과 오류 응답 도우미만 바꾼다. 받은 경로와 본문을 `calls` 에 남긴다. */
async function load(answer: Answer, calls: unknown[]): Promise<Handler> {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": {
      ...contractCalls(async (path: string, init: unknown) => {
        calls.push({ path, init });
        return answer;
      }),
    },
    "@/lib/connector-action-route": {
      connectorActionResponse: (result: {
        ok: false;
        status: number;
        code: string;
      }) => Response.json({ code: result.code }, { status: result.status }),
      invalidConnectorActionRequest: () => new Response(null, { status: 400 }),
    },
    "@/lib/conversation-id": conversationId,
    "@/lib/delegated-ask": delegatedAsk,
    "@/lib/json-body": {
      readJsonBody: async (request: Request) => {
        try {
          const body: unknown = await request.json();
          return body && typeof body === "object" && !Array.isArray(body)
            ? { ok: true, body }
            : { ok: false, response: new Response(null, { status: 400 }) };
        } catch {
          return { ok: false, response: new Response(null, { status: 400 }) };
        }
      },
    },
    "@/lib/same-origin": {
      rejectCrossOrigin: (request: Request) =>
        request.headers.get("origin") === "https://evil.example.test"
          ? new Response(null, { status: 403 })
          : null,
    },
  };
  const source = await readFile(
    new URL(
      "../../src/app/api/chat/conversations/[conversationId]/works/[workId]/asks/[askId]/answer/route.ts",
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
  const module = { exports: {} as Record<string, Handler> };
  vm.runInNewContext(compiled, {
    module,
    exports: module.exports,
    require: (name: string) => dependencies[name] ?? webRequire(name),
  });
  return module.exports.POST;
}

async function answer(
  ids: { workId: string; askId: string },
  body: string,
  reply: Answer,
  calls: unknown[] = [],
  origin?: string,
) {
  const route = await load(reply, calls);
  const headers: Record<string, string> = {
    "content-type": "application/json",
    ...(origin ? { origin } : {}),
  };
  return route(
    new Request("http://localhost/", { method: "POST", headers, body }),
    {
      params: Promise.resolve({ conversationId: CONVERSATION, ...ids }),
    },
  );
}

const OK: Answer = {
  ok: true,
  status: 200,
  data: { askId: 41, state: "ANSWERED", answers: [["신한카드"]] },
};

test("답 라우트는 고른 값을 서버의 답 경로로 넘기고 그 질문의 상태를 돌려준다", async () => {
  const calls: unknown[] = [];
  const response = await answer(
    { workId: "7", askId: "41" },
    JSON.stringify({ answers: [["신한카드"]], selectedOptionIndexes: [[1]] }),
    OK,
    calls,
  );

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), {
    askId: 41,
    state: "ANSWERED",
    answers: [["신한카드"]],
  });
  assert.deepEqual(JSON.parse(JSON.stringify(calls)), [
    {
      path: `/api/v1/chat/conversations/${CONVERSATION}/works/7/asks/41/answer`,
      init: {
        method: "POST",
        body: { answers: [["신한카드"]], selectedOptionIndexes: [[1]] },
      },
    },
  ]);
});

test("답 라우트는 틀린 번호와 본문을 서버에 넘기지 않고 400, 다른 출처는 403 이다", async () => {
  const good = JSON.stringify({ answers: [["신한카드"]] });
  const cases: [string, string, string][] = [
    ["0", "41", good],
    ["7", "-1", good],
    ["7", "../41", good],
    ["7", "41", "{"],
    ["7", "41", JSON.stringify({ answers: [] })],
    [
      "7",
      "41",
      JSON.stringify({
        answers: [["신한카드"]],
        selectedOptionIndexes: [[1.5]],
      }),
    ],
    [
      "7",
      "41",
      JSON.stringify({
        answers: [["신한카드"]],
        selectedOptionIndexes: [[], [1]],
      }),
    ],
    ["7", "41", JSON.stringify({ answers: [[""]] })],
    ["7", "41", JSON.stringify({ answer: [["신한카드"]] })],
  ];
  for (const [workId, askId, body] of cases) {
    const calls: unknown[] = [];
    const response = await answer({ workId, askId }, body, OK, calls);
    assert.equal(response.status, 400, `${workId}/${askId} ${body}`);
    assert.deepEqual(calls, []);
  }
  const calls: unknown[] = [];
  assert.equal(
    (
      await answer(
        { workId: "7", askId: "41" },
        good,
        OK,
        calls,
        "https://evil.example.test",
      )
    ).status,
    403,
  );
  assert.deepEqual(calls, []);
});

test("이미 답했거나 끝난 일이면 서버의 409 코드를 넘기고, 모양이 틀린 답은 502 다", async () => {
  const body = JSON.stringify({ answers: [["신한카드"]] });
  for (const code of ["ASK_ALREADY_ANSWERED", "ASK_CLOSED"]) {
    const response = await answer({ workId: "7", askId: "41" }, body, {
      ok: false,
      status: 409,
      code,
      message: "",
    });
    assert.equal(response.status, 409);
    assert.deepEqual(await response.json(), { code });
  }
  const wrong = await answer({ workId: "7", askId: "41" }, body, {
    ok: true,
    status: 200,
    data: { askId: 41 },
  });
  assert.equal(wrong.status, 502);
});

test("서버가 저장할 글로 만든 긴 설명도 줄바꿈까지 그대로 읽고 카드를 버리지 않는다", () => {
  const description = `고르면 기존 기억을 이 내용으로 바꿔요(기본). 「커리어: 역할 선호」\n${"- 찾는 직무\n".repeat(285)}끝`;
  const option = { label: "기억해 두기", emoji: null, recommended: false };
  const card = {
    askId: 41,
    agent: null,
    state: "OPEN",
    closedReason: null,
    answers: null,
    askedAt: "2026-12-25T00:00:00Z",
    questions: [
      {
        header: null,
        text: "앞으로도 이 기준으로 볼까요?",
        why: "이번에 정한 기준이에요",
        multiple: false,
        reason: "이번만 쓸 수도 있어요",
        options: [
          { ...option, label: "이번만", description: null, recommended: true },
          { ...option, description },
        ],
      },
    ],
  };
  const [read] = delegatedAsk.safeDelegatedAsks([card]);
  assert.equal(read.questions[0].options[1].description, description);
});
