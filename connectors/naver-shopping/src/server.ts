import manifest from "../assistant.json";
import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { z } from "zod";
import { PROXY_ENVIRONMENT_KEYS } from "./cdp.ts";
import { guard, logStartFailure } from "./errors.ts";
import { checkLogin, type Env } from "./session.ts";
import {
  productDetail,
  QUERY_MAX,
  searchProducts,
  type ToolDeps,
} from "./tools.ts";
import { SEARCH_SORTS, URL_MAX } from "./urls.ts";
import { takeApproval } from "./approval.ts";
import {
  CHECKOUT_TOOL,
  OPTIONS_MAX,
  prepareCheckout,
  QUANTITY_MAX,
  type CheckoutDeps,
} from "./checkout.ts";
import { fillCheckout, type FillDeps } from "./fill.ts";
import {
  checkOrder,
  ORDER_CHECK_TOOL,
  type OrderCheckDeps,
} from "./order-check.ts";
import {
  executePayment,
  PAYMENT_TOOL,
  paymentFields,
  preparePurchase,
  PURCHASE_READ_TOOL,
  type PaymentLayout,
} from "./purchase-payment.ts";
import { naverPaymentLayout } from "./payment-layout.ts";
import { findPurchases, PURCHASES_TOOL } from "./purchases.ts";
import {
  OFFER_GROUPS_MAX,
  OFFER_SELLERS_MAX,
  OFFER_TOOL,
  prepareOffer,
} from "./offer.ts";

/** 테스트가 바꿔 끼우는 탭 동작. 운영은 기본값이다. */
export type ServerDeps = ToolDeps & {
  checkout?: CheckoutDeps;
  fill?: FillDeps;
  orders?: OrderCheckDeps;
  /** 운영은 실측한 네이버페이 결제 레이아웃이다. */
  paymentLayout?: PaymentLayout;
};

/** 도구를 등록한 서버. 테스트는 이 서버를 InMemoryTransport 로 부른다. */
export function createServer(env: Env = process.env, deps?: ServerDeps) {
  // 승인한 실행의 권한 env 는 서버를 만들 때 꺼내고 지운다. 도구가 불리지 않아도 env 에 남기지 않는다.
  const authority = takeApproval(env);
  const paymentLayout = deps?.paymentLayout ?? naverPaymentLayout();
  const server = new McpServer({
    name: "fos-naver-shopping",
    version: "1.2.0",
  });
  server.registerTool(
    "check_shopping_login",
    {
      description: manifest.tools.check_shopping_login.description,
      inputSchema: {},
      annotations: { readOnlyHint: true },
    },
    () => guard("check_shopping_login", () => checkLogin(env)),
  );
  server.registerTool(
    "search_products",
    {
      description: manifest.tools.search_products.description,
      inputSchema: {
        query: z.string().max(QUERY_MAX * 2),
        sort: z.enum(SEARCH_SORTS).optional(),
      },
      annotations: { readOnlyHint: true },
    },
    ({ query, sort }) =>
      guard("search_products", () => searchProducts(env, query, deps, sort)),
  );
  server.registerTool(
    "get_product_detail",
    {
      description: manifest.tools.get_product_detail.description,
      inputSchema: { url: z.string().min(1).max(URL_MAX) },
      annotations: { readOnlyHint: true },
    },
    ({ url }) =>
      guard("get_product_detail", () => productDetail(env, url, deps)),
  );
  server.registerTool(
    PURCHASES_TOOL,
    {
      description: manifest.tools.find_shopping_purchases.description,
      inputSchema: {
        query: z
          .string()
          .max(QUERY_MAX * 2)
          .optional(),
      },
      annotations: { readOnlyHint: true },
    },
    ({ query }) => guard(PURCHASES_TOOL, () => findPurchases(env, query, deps)),
  );
  server.registerTool(
    "prepare_checkout",
    {
      description: manifest.tools.prepare_checkout.description,
      inputSchema: {
        v: z.literal(1),
        tool: z.literal(CHECKOUT_TOOL),
        args: z.object({
          url: z.string().min(1).max(URL_MAX),
          options: z.array(z.string().max(200)).max(OPTIONS_MAX),
          quantity: z.number().int().min(1).max(QUANTITY_MAX),
        }),
      },
      annotations: { readOnlyHint: true },
    },
    (request) =>
      guard("prepare_checkout", () =>
        prepareCheckout(env, request, deps?.checkout),
      ),
  );
  server.registerTool(
    OFFER_TOOL,
    {
      description: manifest.tools.prepare_offer.description,
      inputSchema: {
        v: z.literal(1),
        title: z.string().max(200),
        sellers: z.array(z.string().max(URL_MAX)).min(1).max(OFFER_SELLERS_MAX),
        compare_url: z.string().max(URL_MAX).optional(),
        last_purchase: z
          .object({
            amount_krw: z.number().int().min(0).max(999_999_999),
            paid_at: z.string().max(80),
          })
          .optional(),
        defaults: z
          .object({
            options: z.array(z.string().max(200)).max(OFFER_GROUPS_MAX),
            quantity: z.number().int().min(1).max(QUANTITY_MAX),
          })
          .optional(),
        // 쇼핑 담당이 고른 값이다. Control Plane 이 읽어 카드를 고르고 이 서버에는 넘기지 않는다.
        // 선언하지 않은 키는 MCP SDK 가 지우므로 모델이 넣을 수 있게 선언만 한다.
        pick: z
          .object({
            seller_url: z.string().max(URL_MAX),
            options: z
              .record(z.string().max(200), z.string().max(200))
              .optional(),
            quantity: z.number().int().min(1).max(QUANTITY_MAX),
            reason: z.enum(["delegated", "single"]),
          })
          .optional(),
      },
      annotations: { readOnlyHint: true },
    },
    (request) => guard(OFFER_TOOL, () => prepareOffer(env, request, deps)),
  );
  server.registerTool(
    ORDER_CHECK_TOOL,
    {
      description: manifest.tools.check_shopping_order.description,
      // 모델이 넣는 인자는 없다. `_fos_payment` 는 fos-ctx 가 Control Plane 의 판정 응답으로 넣는다.
      // 선언하지 않은 키는 MCP SDK 가 지우므로 선택 칸으로 둔다. 모양은 `parsePaymentContext` 가 본다.
      inputSchema: {
        _fos_payment: z
          .unknown()
          .optional()
          .describe("시스템이 채우는 칸이다. 비워 둔다."),
      },
      annotations: { readOnlyHint: true },
    },
    ({ _fos_payment }) =>
      guard(ORDER_CHECK_TOOL, () =>
        checkOrder(env, _fos_payment, deps?.orders),
      ),
  );
  server.registerTool(
    CHECKOUT_TOOL,
    {
      description: manifest.tools.fill_checkout.description,
      inputSchema: {
        checkout: z.literal(1),
        url: z.string().min(1).max(400),
        optionLabels: z.array(z.string().max(100)).max(OPTIONS_MAX),
        quantity: z.number().int().min(1).max(QUANTITY_MAX),
        expectedTotalKrw: z.number().int().min(0).max(999_999_999),
      },
      annotations: {
        readOnlyHint: false,
        destructiveHint: true,
        idempotentHint: false,
      },
    },
    (input) =>
      guard(CHECKOUT_TOOL, () =>
        fillCheckout(env, authority, input, deps?.fill),
      ),
  );
  server.registerTool(
    PURCHASE_READ_TOOL,
    {
      description: manifest.tools.prepare_purchase.description,
      inputSchema: {
        v: z.literal(1),
        stage: z.enum(["START", "READ", "CONFIRM"]),
        choice: z.unknown().optional(),
        productTab: z.string().optional(),
        tab: z.string().optional(),
        document: z.string().optional(),
        checkoutRef: z.string().optional(),
        product: z.string().optional(),
        chargeKrw: z.number().optional(),
        sinceMs: z.number().optional(),
      },
      annotations: { readOnlyHint: true },
    },
    (input) =>
      guard(PURCHASE_READ_TOOL, () =>
        preparePurchase(env, input, paymentLayout, deps?.orders),
      ),
  );
  server.registerTool(
    PAYMENT_TOOL,
    {
      description: manifest.tools.execute_payment.description,
      inputSchema: paymentFields,
      annotations: {
        readOnlyHint: false,
        destructiveHint: true,
        idempotentHint: false,
      },
    },
    (input) =>
      guard(PAYMENT_TOOL, () =>
        executePayment(env, authority, input, paymentLayout),
      ),
  );
  return server;
}

/** 프록시가 상속된 Bun 은 시작할 때 연결 대상을 캐시하므로 프록시 env 를 뺀 깨끗한 자식으로 다시 시작한다. */
async function runServer() {
  if (PROXY_ENVIRONMENT_KEYS.some((key) => Boolean(process.env[key]))) {
    const env = { ...process.env };
    for (const key of PROXY_ENVIRONMENT_KEYS) delete env[key];
    const child = Bun.spawn([process.execPath, ...process.argv.slice(1)], {
      cwd: process.cwd(),
      env,
      stdin: "inherit",
      stdout: "inherit",
      stderr: "inherit",
    });
    const forward = (signal: NodeJS.Signals) => () => child.kill(signal);
    process.once("SIGTERM", forward("SIGTERM"));
    process.once("SIGINT", forward("SIGINT"));
    process.exitCode = await child.exited;
    return;
  }
  await createServer().connect(new StdioServerTransport());
}

if (import.meta.main) {
  try {
    await runServer();
  } catch (error) {
    logStartFailure(error);
    process.exitCode = 2;
  }
}
