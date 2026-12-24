import type { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { ToolAnnotations } from "@modelcontextprotocol/sdk/types.js";
import { guard } from "./errors.ts";
import { z } from "zod";
import manifest from "../assistant.json";

/** `run` 의 입력 타입은 등록하는 zod 스키마에서 나온다. */
export type RegisterTool = <Shape extends z.ZodRawShape>(
  name: string,
  schema: Shape,
  annotations: ToolAnnotations,
  run: (input: z.output<z.ZodObject<Shape>>) => Promise<unknown>,
) => void;

export function createToolRegistration(server: McpServer) {
  const units =
    " quantity는 주 단위 수량, KR price는 원, US price와 orderAmount는 달러입니다. 수량 주문은 quantity를, US MARKET 금액 주문은 orderAmount를 사용하며 둘을 함께 넣지 않습니다.";
  const noReplay = " UNKNOWN이면 새 권한이나 UUID로 자동 재전송하지 않습니다.";
  const unsupported =
    " 금액 원주문을 LIMIT로 정정하는 것은 현재 지원하지 않습니다.";
  const descriptions: Record<string, string> = {
    prepare_trade:
      "일반 주문의 계좌와 종목, 원주문을 조회해 승인할 실행 인자와 표시 값을 준비합니다. 주문을 전송하지 않습니다." +
      units +
      unsupported,
    create_order:
      "준비한 일반 주문의 실행 원문과 일회성 권한을 검증한 뒤 주문을 한 번 전송합니다." +
      units +
      noReplay,
    modify_order:
      "준비한 정정의 실행 원문과 일회성 권한, 원주문과 체결 수량을 검증한 뒤 한 번 정정합니다." +
      units +
      unsupported +
      noReplay,
    cancel_order:
      "준비한 취소의 실행 원문과 일회성 권한, 원주문과 체결 수량을 검증한 뒤 일반 주문을 한 번 취소합니다." +
      units +
      noReplay,
    // 정정 도구는 테스트 entry 만 등록한다. 운영 manifest 에 설명이 없어 여기서 준다.
    modify_conditional_order:
      "준비한 조건주문 전체 재설정의 원문과 일회성 권한, 현재 원주문을 검증한 뒤 한 번 정정합니다." +
      noReplay,
  };
  const register: RegisterTool = <Shape extends z.ZodRawShape>(
    name: string,
    schema: Shape,
    annotations: ToolAnnotations,
    run: (input: z.output<z.ZodObject<Shape>>) => Promise<unknown>,
  ) => {
    const inputSchema: z.ZodObject = z.strictObject(schema);
    server.registerTool(
      name,
      {
        description:
          (manifest.tools as Record<string, { description: string }>)[name]
            ?.description ?? descriptions[name],
        inputSchema,
        annotations,
      },
      // SDK 가 바로 위 스키마로 확인한 값만 넘긴다. SDK 의 조건부 타입은 제네릭 스키마를 잇지 못한다.
      (input) => guard(name, () => run(input as z.output<z.ZodObject<Shape>>)),
    );
  };
  return register;
}
