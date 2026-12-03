import assert from "node:assert/strict";
import { readFile } from "node:fs/promises";
import { createRequire } from "node:module";
import test from "node:test";
import vm from "node:vm";
import ts from "../../node_modules/typescript/lib/typescript.js";
import * as offerLib from "../../src/lib/product-offer.ts";

/**
 * 상품 고르기 카드의 서버 라우트(purchase-flow 설계 「PR3 상품 고르기 카드」). 원문 모양 검사가 Control Plane 과 같은 사례 표로 같은
 * 판정을 내는지, 라우트가 Control Plane 의 경로와 본문을 그대로 맞추고 금액 칸을 넘기지 않는지 본다. 상품 이름과 금액은 합성이다.
 */
const ID = "0f0e0d0c-0b0a-4908-8706-050403020100";
const CASES = JSON.parse(
  await readFile(
    new URL("../../../test/resources/offer-snapshot-v1.json", import.meta.url),
    "utf8",
  ),
).cases as { name: string; valid: boolean; payload: unknown }[];

/** vm 안에서 만든 객체는 다른 realm 이라 값만 비교하게 JSON 으로 옮긴다. */
const plain = (value: unknown) => JSON.parse(JSON.stringify(value));

type Calls = { path: string; init: unknown }[];

async function load(
  relative: string,
  dependencies: Record<string, unknown>,
): Promise<Record<string, unknown>> {
  const webRequire = createRequire(
    new URL("../../package.json", import.meta.url),
  );
  const source = await readFile(new URL(relative, import.meta.url), "utf8");
  const compiled = ts.transpileModule(source, {
    compilerOptions: {
      module: ts.ModuleKind.CommonJS,
      target: ts.ScriptTarget.ES2022,
    },
  }).outputText;
  const module = { exports: {} as Record<string, unknown> };
  vm.runInNewContext(compiled, {
    module,
    exports: module.exports,
    TextEncoder,
    require: (name: string) => dependencies[name] ?? webRequire(name),
  });
  return module.exports;
}

async function routeKit(value: unknown) {
  const calls: Calls = [];
  const dependencies: Record<string, unknown> = {
    "@/lib/control-plane": {
      callControlPlane: async (path: string, init: unknown) => {
        calls.push({ path, init });
        return { ok: true, status: 200, data: value };
      },
    },
    "@/lib/conversation-id": {
      isConversationId: (id: string) => /^[0-9a-f-]{36}$/.test(id),
      isPublicId: (id: string) => /^[0-9a-f-]{36}$/.test(id),
    },
    "@/lib/product-offer": offerLib,
    "@/lib/json-body": {
      readJsonBody: async (request: Request) => ({
        ok: true,
        body: await request.json(),
      }),
    },
    "@/lib/connector-action-route": {
      connectorActionResponse: (result: {
        ok: boolean;
        status: number;
        data?: unknown;
        code?: string;
      }) =>
        result.ok
          ? Response.json(result.data, { status: result.status })
          : Response.json({ code: result.code }, { status: result.status }),
      invalidConnectorActionRequest: () =>
        Response.json({ code: "VALIDATION_FAILED" }, { status: 400 }),
    },
  };
  const helpers = await load(
    "../../src/lib/product-offer-route.ts",
    dependencies,
  );
  dependencies["@/lib/product-offer-route"] = helpers;
  return { calls, helpers, dependencies };
}

const SNAPSHOT = CASES.find((item) => item.valid)!.payload as Record<
  string,
  unknown
>;

function view(extra: Record<string, unknown> = {}) {
  return {
    offerId: ID,
    status: "OPEN",
    expiresAt: "2026-12-04T10:30:00Z",
    rootExecutionId: 7,
    snapshot: SNAPSHOT,
    choice: null,
    actionId: null,
    ...extra,
  };
}

test("원문 모양 검사는 사례 표의 모든 사례에서 Control Plane 과 같은 판정을 낸다", async () => {
  const { helpers } = await routeKit(null);
  const safeSnapshot = helpers.safeSnapshot as (value: unknown) => unknown;
  for (const item of CASES) {
    let valid = true;
    try {
      safeSnapshot(item.payload);
    } catch {
      valid = false;
    }
    assert.deepEqual({ name: item.name, valid }, { name: item.name, valid: item.valid });
  }
});

test("카드 한 장은 계약 칸만 옮기고, 목록은 모양이 틀린 카드만 뺀다", async () => {
  const { helpers } = await routeKit(null);
  const safeOffer = helpers.safeOffer as (value: unknown) => Record<string, unknown>;
  const safeOffers = helpers.safeOffers as (value: unknown) => unknown[];
  const copied = safeOffer(
    view({
      choice: {
        seller: 0,
        store: "가게A",
        url: "https://smartstore.naver.com/a/products/1",
        options: ["담백"],
        quantity: 2,
        total_krw: 40800,
        attempt: "옮기지 않는 표식",
      },
      extra: "옮기지 않는 칸",
    }),
  );
  assert.equal("extra" in copied, false);
  assert.deepEqual(plain(copied.choice), {
    seller: 0,
    store: "가게A",
    options: ["담백"],
    quantity: 2,
    total_krw: 40800,
  });
  const broken = view({ snapshot: { ...SNAPSHOT, sellers: [] } });
  assert.equal(safeOffers([view(), broken]).length, 1);
});

test("목록 라우트는 그 대화의 카드 목록 경로를 부른다", async () => {
  const { calls, dependencies } = await routeKit([view()]);
  const route = await load(
    "../../src/app/api/chat/conversations/[conversationId]/product-offers/route.ts",
    dependencies,
  );
  const response = await (route.GET as (r: Request, c: unknown) => Promise<Response>)(
    new Request("https://example.test/list"),
    { params: Promise.resolve({ conversationId: ID }) },
  );
  assert.equal(response.status, 200);
  assert.equal(((await response.json()) as unknown[]).length, 1);
  assert.deepEqual(calls.map((call) => call.path), [
    `/api/v1/chat/conversations/${ID}/product-offers`,
  ]);
});

test("고르기 라우트는 판매처 번호, 옵션, 수량만 넘기고 금액 칸은 버린다", async () => {
  const { calls, dependencies } = await routeKit(view({ status: "CHOSEN" }));
  const route = await load(
    "../../src/app/api/product-offers/[offerId]/choose/route.ts",
    dependencies,
  );
  const post = route.POST as (r: Request, c: unknown) => Promise<Response>;
  const response = await post(
    new Request("https://example.test/choose", {
      method: "POST",
      body: JSON.stringify({
        seller: 1,
        options: { 맛: "담백" },
        quantity: 2,
        total_krw: 1,
      }),
    }),
    { params: Promise.resolve({ offerId: ID }) },
  );
  assert.equal(response.status, 200);
  assert.deepEqual(plain(calls), [
    {
      path: `/api/v1/product-offers/${ID}/choose`,
      init: {
        method: "POST",
        body: { seller: 1, options: { 맛: "담백" }, quantity: 2 },
      },
    },
  ]);
  const bad = await post(
    new Request("https://example.test/choose", {
      method: "POST",
      body: JSON.stringify({ seller: 0, options: {}, quantity: 100 }),
    }),
    { params: Promise.resolve({ offerId: ID }) },
  );
  assert.equal(bad.status, 400);
  assert.equal(calls.length, 1);
});

test("취소 라우트는 본문 없이 취소 경로를 부른다", async () => {
  const { calls, dependencies } = await routeKit(view({ status: "CANCELLED" }));
  const route = await load(
    "../../src/app/api/product-offers/[offerId]/cancel/route.ts",
    dependencies,
  );
  const response = await (route.POST as (r: Request, c: unknown) => Promise<Response>)(
    new Request("https://example.test/cancel", { method: "POST" }),
    { params: Promise.resolve({ offerId: ID }) },
  );
  assert.equal(response.status, 200);
  assert.deepEqual(plain(calls), [
    { path: `/api/v1/product-offers/${ID}/cancel`, init: { method: "POST" } },
  ]);
});
