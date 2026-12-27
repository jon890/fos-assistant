import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as handoff from "../../src/lib/handoff.ts";
import {
  handoffCloseError,
  RETRY_EXPIRED,
  RETRY_INVALID,
  stuckPreparationOffer,
} from "../../src/lib/handoff-retry.ts";
import * as conversationId from "../../src/lib/conversation-id.ts";
import * as controlPlaneLog from "../../packages/shared/src/lib/control-plane-log.ts";
import { contractCalls } from "./contract-call.ts";

const CONVERSATION = "0190f5b4-0000-7000-8000-000000000001";

const ROW = {
  handoffId: "0190f5b4-0000-7000-8000-0000000000aa",
  connectorId: "naver-shopping",
  connectorTitle: "네이버 쇼핑",
  need: "LOGIN",
  tab: "ABCDEF0123456789",
  createdAt: "2026-11-10T00:00:00Z",
  guide: null,
  siteName: null,
};

/** 실제 GET 라우트를 실행한다. 세션이 필요한 Control Plane 호출과 오류 응답 도우미만 바꾼다. */
async function getHandoffs(rows: unknown, results = false): Promise<Response> {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": {
      ...contractCalls(async (path: string) => {
        assert.equal(
          path,
          `/api/v1/chat/conversations/${CONVERSATION}/handoffs?includeClosedLogins=true${results ? "&includeLoginResults=true" : ""}`,
        );
        return { ok: true, status: 200, data: rows };
      }),
    },
    "@/lib/connector-action-route": {
      connectorActionResponse: () => new Response(null, { status: 502 }),
      invalidConnectorActionRequest: () => new Response(null, { status: 400 }),
    },
    "@/lib/conversation-id": conversationId,
    "@/lib/control-plane-log": controlPlaneLog,
    "@/lib/handoff": handoff,
  };
  const source = await readFile(
    new URL(
      "../../src/app/api/chat/conversations/[conversationId]/handoffs/route.ts",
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
    GET: (
      request: Request,
      context: { params: Promise<{ conversationId: string }> },
    ) => Promise<Response>;
  };
  const headers = new Headers();
  if (results) headers.set("X-Include-Login-Results", "true");
  return route.GET(new Request("http://localhost/", { headers }), {
    params: Promise.resolve({ conversationId: CONVERSATION }),
  });
}

test("넘기기 라우트는 계약 안의 줄만 돌려주고 틀린 단계와 탭 모양의 줄은 버리며 버린 수를 남긴다", async (t) => {
  const warn = t.mock.method(console, "warn", () => {});
  const response = await getHandoffs([
    {
      ...ROW,
      handoffId: "0190f5b4-0000-7000-8000-0000000000ab",
      need: "payment",
    },
    {
      ...ROW,
      handoffId: "0190f5b4-0000-7000-8000-0000000000ac",
      tab: "../tab",
    },
    ROW,
  ]);

  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), [
    { ...ROW, finalAmountKrw: null, expectedTotalKrw: null },
  ]);
  // 대화 번호는 지우고 버린 수만 남긴다.
  assert.deepEqual(
    warn.mock.calls.map((call) => call.arguments),
    [
      [
        "[control-plane] stage=shape path=/api/v1/chat/conversations/:id/handoffs dropped=2",
      ],
    ],
  );
});

test("넘기기 라우트는 비서 글과 서버가 정한 사이트 이름을 넘겨받은 화면까지 그대로 넘긴다", async () => {
  /** 이 라우트가 guide 와 siteName 을 버리면 운영에서 비서의 안내와 사이트 이름이 화면에 닿지 않아 깨진다(handoff-screen 스펙 REQ7, REQ11). */
  const response = await getHandoffs([
    {
      ...ROW,
      need: "LOGIN",
      guide: "인증 번호 6자리를 넣어 주세요",
      siteName: "쿠팡",
    },
  ]);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), [
    {
      ...ROW,
      need: "LOGIN",
      finalAmountKrw: null,
      expectedTotalKrw: null,
      guide: "인증 번호 6자리를 넣어 주세요",
      siteName: "쿠팡",
    },
  ]);
});

test("새 탭만 마침과 그만둠 결과를 요청하고 배포 전 탭은 기존 조회를 유지한다", async () => {
  const done = { ...ROW, tab: null, closedReason: "DONE" };
  assert.equal((await getHandoffs([])).status, 200);
  const response = await getHandoffs([done], true);
  assert.equal((await response.json())[0].closedReason, "DONE");
});

test("닫힌 로그인도 함께 조회하고 탭이 없는 카드의 만료 원인과 요청 안내를 보존한다", async () => {
  const closed = {
    ...ROW,
    tab: null,
    closedReason: "LOGIN_EXPIRED",
    note: "로그인 시간이 지났어요. 대화에서 다시 요청해 주세요.",
    originExecutionId: 17,
  };
  const response = await getHandoffs([closed]);
  assert.equal(response.status, 200);
  assert.deepEqual(await response.json(), [
    { ...closed, finalAmountKrw: null, expectedTotalKrw: null },
  ]);
});

test("넘기기 라우트는 목록이 아닌 응답을 빈 목록으로 돌려준다", async () => {
  const response = await getHandoffs({ need: "LOGIN" });

  assert.deepEqual(await response.json(), []);
});

/** 실제 닫기 라우트를 실행한다. Control Plane 호출과 오류 응답 도우미만 바꾼다. 받은 경로와 본문을 `calls` 에 남긴다. */
async function closeHandoff(
  body: unknown,
  answer: unknown,
  calls: unknown[] = [],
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
      isActionId: (value: string) => conversationId.isConversationId(value),
    },
    "@/lib/conversation-id": conversationId,
    "@/lib/json-body": {
      readJsonBody: async (request: Request) => ({
        ok: true,
        body: (await request.json()) as Record<string, unknown>,
      }),
    },
    "@/lib/handoff": handoff,
  };
  const source = await readFile(
    new URL(
      "../../src/app/api/chat/conversations/[conversationId]/handoffs/[handoffId]/close/route.ts",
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
      context: {
        params: Promise<{ conversationId: string; handoffId: string }>;
      },
    ) => Promise<Response>;
  };
  return route.POST(
    new Request("http://localhost/", {
      method: "POST",
      body: JSON.stringify(body),
    }),
    {
      params: Promise.resolve({
        conversationId: CONVERSATION,
        handoffId: ROW.handoffId,
      }),
    },
  );
}

test("닫기 라우트는 정한 단추 값만 넘기고 계약 안의 답과 사이트 이름만 돌려준다", async () => {
  const calls: unknown[] = [];
  const done = await closeHandoff(
    { outcome: "DONE" },
    { result: "CONTINUE" },
    calls,
  );

  assert.equal(done.status, 200);
  assert.deepEqual(await done.json(), { result: "CONTINUE" });
  // 라우트가 다른 vm 영역에서 만든 객체라 JSON 으로 옮겨 비교한다.
  assert.deepEqual(JSON.parse(JSON.stringify(calls)), [
    {
      path: `/api/v1/chat/conversations/${CONVERSATION}/handoffs/${ROW.handoffId}/close`,
      init: { method: "POST", body: { outcome: "DONE" } },
    },
  ]);
  const named = await closeHandoff(
    { outcome: "DONE" },
    { result: "CONTINUE", siteName: " 네이버 ", extra: 1 },
  );
  assert.deepEqual(await named.json(), {
    result: "CONTINUE",
    siteName: "네이버",
  });
  assert.equal(
    (await closeHandoff({ outcome: "LATER" }, { result: "CONTINUE" })).status,
    400,
  );
  assert.equal(
    (await closeHandoff({ outcome: "STOP" }, { result: "MAYBE" })).status,
    502,
  );
  // 막힌 주문서 준비 넘기기의 「다시 하기」 도 그대로 넘긴다. 받을 넘기기인지는 서버가 본다.
  const retried: unknown[] = [];
  assert.equal(
    (await closeHandoff({ outcome: "RETRY" }, { result: "RESUMED" }, retried))
      .status,
    200,
  );
  assert.deepEqual(JSON.parse(JSON.stringify(retried))[0].init.body, {
    outcome: "RETRY",
  });
  // 끝난 로그인 카드를 저절로 닫는 마침도 누른 마침과 나눠 그대로 넘긴다.
  const automatic: unknown[] = [];
  assert.equal(
    (
      await closeHandoff(
        { outcome: "DONE_AUTO" },
        { result: "RESUMED" },
        automatic,
      )
    ).status,
    200,
  );
  assert.deepEqual(JSON.parse(JSON.stringify(automatic))[0].init.body, {
    outcome: "DONE_AUTO",
  });
  // 로그인됐는지 확인하지 못한 카드의 「이대로 이어서 할게요」 도 그대로 넘긴다.
  assert.equal(
    (await closeHandoff({ outcome: "DONE_UNCONFIRMED" }, { result: "RESUMED" }))
      .status,
    200,
  );
});

test("「다시 하기」 는 예상하지 못한 화면 넘기기이고 그 줄의 가장 새 고른 카드에 승인 칸이 아직 없을 때만 그 카드 번호를 준다", () => {
  const chosen = { offerId: "a", status: "CHOSEN", purchaseApproval: null };
  assert.equal(
    stuckPreparationOffer("UNEXPECTED_PAGE", [
      { ...chosen, offerId: "old", status: "FOLDED" },
      chosen,
    ]),
    "a",
  );
  assert.equal(
    stuckPreparationOffer("UNEXPECTED_PAGE", [{ ...chosen, status: "OPEN" }]),
    null,
    "아직 고르지 않음",
  );
  assert.equal(
    stuckPreparationOffer("UNEXPECTED_PAGE", []),
    null,
    "카드 없는 줄",
  );
  assert.equal(stuckPreparationOffer("CAPTCHA", [chosen]), null, "다른 넘기기");
  assert.equal(
    stuckPreparationOffer("UNEXPECTED_PAGE", [
      { ...chosen, purchaseApproval: { revision: 1 } },
    ]),
    null,
    "주문서를 읽은 뒤(결제 단계)의 넘기기",
  );
});

test("「다시 하기」 거절은 준비 시간 지남과 다시 할 수 없는 넘기기를 나눠 알리고, 다른 단추의 거절은 서버 글 그대로다", () => {
  const retry = { label: "다시 하기", outcome: "RETRY" } as const;
  assert.equal(
    handoffCloseError(retry, { code: "PRODUCT_OFFER_NOT_OPEN", message: "" }),
    RETRY_EXPIRED,
  );
  assert.equal(
    handoffCloseError(retry, { code: "VALIDATION_FAILED", message: "" }),
    RETRY_INVALID,
  );
  assert.equal(
    handoffCloseError(
      { label: "다 했어요", outcome: "DONE" },
      { code: "X", message: "서버 글" },
    ),
    "서버 글",
  );
});
