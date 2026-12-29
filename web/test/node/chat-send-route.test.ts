/**
 * 보내기 BFF 두 경로가 하루 정리로 지운 첨부 번호(`goneAttachmentIds`)를 화면에 넘기는지 본다(attachment 설계 「화면」).
 * 화면의 브라우저 테스트는 스트림을 직접 응답해 BFF 를 거치지 않으므로 여기서 라우트를 실제로 실행한다.
 */
import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as conversationId from "../../src/lib/conversation-id.ts";
import * as pendingMessages from "../../src/lib/pending-messages.ts";
import * as workPlan from "../../src/lib/work-plan.ts";

const GONE = {
  code: "ATTACHMENT_GONE",
  message: "attachment gone",
  goneAttachmentIds: [7],
};

/** 라우트를 실제로 실행한다. 인증이 필요한 Control Plane 호출만 대역한다. */
async function loadRoute(
  relative: string,
  controlPlane: Record<string, unknown>,
  pendingRoute: Record<string, unknown> = {},
) {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": controlPlane,
    "@/lib/conversation-id": conversationId,
    "@/lib/pending-messages": pendingMessages,
    "@/lib/pending-route": pendingRoute,
    "@/lib/work-plan": workPlan,
    "next/server": { NextResponse: Response },
  };
  async function load(path: string) {
    const source = await readFile(new URL(path, import.meta.url), "utf8");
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
      URL,
      Response,
      require: (name: string) => dependencies[name] ?? webRequire(name),
    });
    return module.exports;
  }
  dependencies["@/lib/api-response"] = await load(
    "../../src/lib/api-response.ts",
  );
  dependencies["@/lib/json-body"] = await load("../../src/lib/json-body.ts");
  return (await load(`../../src/app/api/chat/${relative}`)) as {
    POST: (request: Request, context?: unknown) => Promise<Response>;
  };
}

const sendRequest = () =>
  new Request("https://example.test/api/chat", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ text: "보낼 글", attachmentIds: [7, 8] }),
  });

const attachmentOnlyRequest = () =>
  new Request("https://example.test/api/chat", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ text: "", attachmentIds: [7] }),
  });

test("스트림 없는 보내기 BFF 는 지운 첨부 거절의 번호를 오류 본문에 넘긴다", async () => {
  const route = await loadRoute("route.ts", {
    callContract: async () => ({ ok: false, status: 410, ...GONE }),
  });
  const response = await route.POST(sendRequest());
  assert.equal(response.status, 410);
  assert.deepEqual(await response.json(), GONE);
});

test("스트림 보내기 BFF 는 HTTP 거절 본문의 번호를 그대로 넘긴다", async () => {
  const route = await loadRoute("stream/route.ts", {
    requestControlPlane: async () => ({
      ok: true,
      response: Response.json(GONE, { status: 410 }),
    }),
  });
  const response = await route.POST(sendRequest());
  assert.equal(response.status, 410);
  assert.deepEqual(await response.json(), GONE);
});

test("스트림 보내기 BFF 는 error 사건의 번호를 SSE 그대로 넘긴다", async () => {
  const event = `data: ${JSON.stringify({ type: "error", ...GONE })}\n\n`;
  const route = await loadRoute("stream/route.ts", {
    requestControlPlane: async () => ({
      ok: true,
      response: new Response(event, {
        status: 200,
        headers: { "Content-Type": "text/event-stream" },
      }),
    }),
  });
  const response = await route.POST(sendRequest());
  assert.equal(response.status, 200);
  assert.equal(await response.text(), event);
});

test("일반 보내기 BFF 는 내용이 비어도 첨부 번호가 있으면 요청을 전달한다", async () => {
  let forwarded: unknown;
  const route = await loadRoute("route.ts", {
    callContract: async (
      _method: string,
      _path: string,
      options: { body: unknown },
    ) => {
      forwarded = options.body;
      return { ok: true, data: { accepted: true } };
    },
  });
  const response = await route.POST(attachmentOnlyRequest());
  assert.equal(response.status, 200);
  assert.equal(
    JSON.stringify(forwarded),
    JSON.stringify({
      conversationId: null,
      text: "",
      agentCode: null,
      attachmentIds: [7],
    }),
  );
});

test("스트림 보내기 BFF 는 내용이 비어도 첨부 번호가 있으면 스트림을 연다", async () => {
  let forwarded: unknown;
  const route = await loadRoute("stream/route.ts", {
    requestControlPlane: async (_path: string, options: { body: unknown }) => {
      forwarded = options.body;
      return {
        ok: true,
        response: new Response("data: {}\n\n", {
          headers: { "Content-Type": "text/event-stream" },
        }),
      };
    },
  });
  const response = await route.POST(attachmentOnlyRequest());
  assert.equal(response.status, 200);
  assert.equal(
    JSON.stringify(forwarded),
    JSON.stringify({
      conversationId: null,
      text: "",
      agentCode: null,
      attachmentIds: [7],
      reply: null,
    }),
  );
});

test("첨부 없이 내용이 빈 보내기는 두 BFF 가 거절한다", async () => {
  const emptyRequest = () =>
    new Request("https://example.test/api/chat", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text: "", attachmentIds: [] }),
    });
  const regular = await loadRoute("route.ts", {});
  const streaming = await loadRoute("stream/route.ts", {});
  assert.equal((await regular.POST(emptyRequest())).status, 400);
  assert.equal((await streaming.POST(emptyRequest())).status, 400);
});

test("스트림 보내기와 대기 저장 BFF 는 질문 카드의 답이라는 표시와 번호를 넘기고, 번호를 몰라도 표시는 넘기며, 직접 쓴 글에는 그 칸들을 두지 않는다", async () => {
  const id = "00000000-0000-4000-8000-000000000001";
  const forwarded: Record<string, unknown>[] = [];
  const accept = async (
    _path: string,
    options: { body: Record<string, unknown> },
  ) => {
    forwarded.push(options.body);
    return { ok: true, response: new Response("data: {}\n\n") };
  };
  const stream = await loadRoute("stream/route.ts", {
    requestControlPlane: accept,
  });
  const pending = await loadRoute(
    "conversations/[conversationId]/pending/route.ts",
    {},
    {
      forwardPending: async (
        path: string,
        options: { body: Record<string, unknown> },
      ) => (await accept(path, options)).response,
    },
  );
  const request = (askMessageId?: number, cardAnswer?: boolean) =>
    new Request("https://example.test/api/chat", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ text: "점심: 비빔밥", askMessageId, cardAnswer }),
    });
  const context = { params: Promise.resolve({ conversationId: id }) };
  await stream.POST(request(7, true));
  await pending.POST(request(7, true), context);
  await stream.POST(request());
  await pending.POST(request(), context);
  assert.deepEqual(
    forwarded.map((body) => body.askMessageId),
    [7, 7, undefined, undefined],
  );
  assert.equal("askMessageId" in forwarded[3], false);
  assert.equal("cardAnswer" in forwarded[3], false);
  await stream.POST(request(undefined, true));
  await pending.POST(request(undefined, true), context);
  assert.deepEqual(
    forwarded.map((body) => body.cardAnswer),
    [true, true, undefined, undefined, true, true],
  );
});
