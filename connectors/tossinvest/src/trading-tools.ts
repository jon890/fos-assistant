import { z } from "zod";
import { isDeepStrictEqual } from "node:util";
import type { Tossinvest } from "./client.ts";
import type { RegisterTool } from "./tool-registration.ts";
import { TossinvestError } from "./errors.ts";
import { claimApproval, takeApproval } from "./execution-guard.ts";
import { prepareTrade, readExpectedOrder, orderPath } from "./prepare-trade.ts";
import {
  EXECUTION_SCHEMAS,
  MODEL_SCHEMAS,
  TRADE_OPERATIONS,
  tradingBody,
  UNKNOWN,
  reject,
  type TradeTool,
} from "./trading-body.ts";
import {
  CONDITIONAL_MODEL_SCHEMAS,
  CONDITIONAL_OPERATIONS,
  type ConditionalTool,
} from "./conditional-body.ts";
import { prepareConditionalTrade } from "./prepare-conditional.ts";
import { registerConditionalTool } from "./conditional-tools.ts";
import { isObject } from "./values.ts";

export type FinancialTool = TradeTool | ConditionalTool;
/**
 * 운영 server가 등록하는 실행 도구다. 일반 주문과 조건주문의 만들기와 취소만 열고 정정은 열지 않는다
 * (ADR-20261013 / financial-order-opening).
 */
export const OPEN_FINANCIAL_TOOLS: readonly [
  FinancialTool,
  ...FinancialTool[],
] = [
  "create_order",
  "cancel_order",
  "create_conditional_order",
  "cancel_conditional_order",
];
const conditional = (tool: FinancialTool): tool is ConditionalTool =>
  Object.hasOwn(CONDITIONAL_OPERATIONS, tool);

/**
 * 준비 도구 `prepare_trade` 하나와 `tools`의 실행 도구를 등록한다. 운영 server는 기본값을 쓰고, 정정은 테스트 entry만 명시해 등록한다.
 * 승인 권한은 env 를 지우며 꺼내므로 여기서 한 번만 꺼내 모든 실행 도구가 함께 쓴다.
 */
export function registerTradingTools(
  register: RegisterTool,
  client: Tossinvest,
  tools: readonly [FinancialTool, ...FinancialTool[]] = OPEN_FINANCIAL_TOOLS,
) {
  const authority = takeApproval(client.env);
  register(
    "prepare_trade",
    {
      v: z.literal(1),
      tool: z.enum(tools),
      // 모델이 보는 스키마에 실제 주문 인자를 싣는다. 금액은 10진수 글이고 계좌 칸은 없다(연결에서 고른 계좌로만 나간다).
      // 어느 도구의 인자인지 대조하는 일은 준비 함수가 tool 로 다시 한다.
      args: z.union(
        tools.map((tool) =>
          conditional(tool)
            ? CONDITIONAL_MODEL_SCHEMAS[tool]
            : MODEL_SCHEMAS[tool],
        ) as unknown as [z.ZodType, ...z.ZodType[]],
      ),
    },
    { readOnlyHint: true },
    async ({ tool, args }) =>
      conditional(tool)
        ? prepareConditionalTrade(client, tool, args)
        : prepareTrade(client, tool, args),
  );

  for (const tool of tools) {
    if (conditional(tool)) {
      registerConditionalTool(register, client, authority, tool);
      continue;
    }
    if (!Object.hasOwn(TRADE_OPERATIONS, tool)) reject();
    register(
      tool,
      EXECUTION_SCHEMAS[tool].shape,
      {
        readOnlyHint: false,
        destructiveHint: true,
        idempotentHint: false,
      },
      async (input) => {
        const approval = await claimApproval(
          authority,
          client.env,
          tool,
          input,
        );
        const body = tradingBody(tool, input);
        let path = "/api/v1/orders";
        if (tool !== "create_order") {
          if (!("expected_order" in input)) reject();
          const current = await readExpectedOrder(client, input.orderId);
          if (!isDeepStrictEqual(current, input.expected_order)) reject();
          path = `${orderPath(input.orderId)}/${tool === "modify_order" ? "modify" : "cancel"}`;
        }
        approval.beforeSend();
        // 일반 주문도 ticket 남은 시간을 금융 deadline 으로 넘긴다.
        const response = await client.financial("POST", path, body, approval);
        const { result } = response;
        if (!isObject(result)) throw new TossinvestError(UNKNOWN);
        // 정정·취소는 새 ID를 요구한다. 계약 위반 2xx도 재전송 없이 UNKNOWN이다.
        if (
          tool !== "create_order" &&
          "orderId" in input &&
          result.orderId === input.orderId
        )
          throw new TossinvestError(UNKNOWN);
        const returned = result.clientOrderId;
        if (
          tool === "create_order" &&
          returned !== undefined &&
          returned !== null &&
          !("clientOrderId" in input && returned === input.clientOrderId)
        )
          throw new TossinvestError(UNKNOWN);
        // 서비스 부가 필드와 권한 원문을 결과에 싣지 않는다. 정정·취소의 새 ID는 보존한다.
        return {
          orderId: result.orderId,
          ...(tool === "create_order" && returned !== undefined
            ? { clientOrderId: returned }
            : {}),
        };
      },
    );
  }
}
