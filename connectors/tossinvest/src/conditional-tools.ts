import { isDeepStrictEqual } from "node:util";
import type { Tossinvest } from "./client.ts";
import type { RegisterTool } from "./tool-registration.ts";
import { TossinvestError } from "./errors.ts";
import { claimApproval, type takeApproval } from "./execution-guard.ts";
import {
  CONDITIONAL_EXECUTION_SCHEMAS,
  checkOcoPrice,
  conditionalBody,
  type ConditionalTool,
} from "./conditional-body.ts";
import {
  conditionalPath,
  readExpectedConditionalOrder,
  readLastPrice,
} from "./prepare-conditional.ts";
import { reject, UNKNOWN } from "./trading-body.ts";
import { isObject } from "./values.ts";

/** 승인 권한이다. 서버가 한 번만 꺼내 일반 주문과 조건주문 실행 도구가 함께 쓴다. */
type Authority = ReturnType<typeof takeApproval>;

/** 조건주문 실행 도구 하나를 등록한다. 준비는 `prepare_trade` 가 맡는다(registerTradingTools). */
export function registerConditionalTool(
  register: RegisterTool,
  client: Tossinvest,
  authority: Authority,
  tool: ConditionalTool,
): void {
  register(
    tool,
    CONDITIONAL_EXECUTION_SCHEMAS[tool].shape,
    { readOnlyHint: false, destructiveHint: true, idempotentHint: false },
    async (input) => {
      // 원문과 SDK 인자를 변환 전에 대조하고 claim 을 한 번만 부른다.
      const approval = await claimApproval(authority, client.env, tool, input);
      const body = conditionalBody(tool, input);
      const cancel = tool === "cancel_conditional_order";
      let path = "/api/v1/conditional-orders";
      if (tool !== "create_conditional_order") {
        if (!("expected_conditional_order" in input)) reject();
        // claim 뒤 원주문의 공식 필드가 하나라도 바뀌었으면 보내지 않는다. 상태만으로 거절하지 않는다.
        const current = await readExpectedConditionalOrder(
          client,
          input.conditionalOrderId,
        );
        if (!isDeepStrictEqual(current, input.expected_conditional_order))
          reject();
        path =
          conditionalPath(input.conditionalOrderId) + (cancel ? "" : "/modify");
      }
      if (!cancel) {
        if (!("type" in input)) reject();
        if (input.type === "OCO")
          checkOcoPrice(
            input,
            await readLastPrice(
              client,
              "symbol" in input
                ? input.symbol
                : input.expected_conditional_order.symbol,
            ),
          );
      }
      approval.beforeSend();
      const response = await client.financial(
        cancel ? "DELETE" : "POST",
        path,
        cancel ? undefined : body,
        approval,
      );
      // 취소는 빈 204 만 성공이다. 공식 JSON 응답이 있었다고 표시하지 않는다.
      if (cancel)
        return {
          conditionalOrderId:
            "conditionalOrderId" in input
              ? input.conditionalOrderId
              : undefined,
          canceled: true,
        };
      const { result } = response;
      if (!isObject(result)) throw new TossinvestError(UNKNOWN);
      const id = result.conditionalOrderId;
      if (
        tool === "modify_conditional_order" &&
        "conditionalOrderId" in input &&
        id === input.conditionalOrderId
      )
        throw new TossinvestError(UNKNOWN);
      const returned = result.clientOrderId;
      if (
        tool === "create_conditional_order" &&
        returned !== undefined &&
        returned !== null &&
        !("clientOrderId" in input && returned === input.clientOrderId)
      )
        throw new TossinvestError(UNKNOWN);
      return {
        conditionalOrderId: id,
        ...(tool === "create_conditional_order" && returned !== undefined
          ? { clientOrderId: returned }
          : {}),
      };
    },
  );
}
