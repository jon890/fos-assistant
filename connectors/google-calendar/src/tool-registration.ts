import manifest from "../assistant.json";
import type { z } from "zod";
import type {
  McpServer,
  ToolCallback,
} from "@modelcontextprotocol/sdk/server/mcp.js";
import { describeFailure, GoogleCalendarError } from "./errors.ts";
import type { GoogleCalendar, GoogleCalendarCall } from "./google-client.ts";

export type RegisterTool = <Shape extends z.ZodRawShape>(
  name: string,
  schema: Shape,
  run: (
    input: z.output<z.ZodObject<Shape>>,
    call: GoogleCalendarCall,
  ) => Promise<unknown>,
) => void;

/** 연결 칸을 다시 넣거나 단추로 다시 연결하면 풀리는 코드다. */
const CONNECTION_CODE = "GOOGLE_CALENDAR_UNAUTHORIZED";

const text = (value: unknown) => ({
  content: [{ type: "text" as const, text: JSON.stringify(value) }],
});

/**
 * 도구를 등록한다. 설명과 읽기 표시는 `assistant.json` 의 선언에서 읽어 선언과 서버가 어긋나지 않게 한다.
 * 도구 호출마다 새 `GoogleCalendarCall` 을 만들어 토큰과 전체 시간 상한을 그 호출 안에서만 쓴다.
 *
 * 승인 없이 도는 읽기 도구가 연결 칸 때문에 멈추면 오류 대신 연결 넘기기 결과를 낸다. 대화에 연결 카드가 뜬다
 * (connectors/README.md 의 연결 칸 넘기기 계약). 확인 도구는 등록 전에 값이 맞는지 보는 도구라 오류로 둔다.
 */
export function createToolRegistration(
  server: McpServer,
  google: GoogleCalendar,
) {
  const declared: Record<string, { description: string; risk: string }> =
    manifest.tools;
  const register: RegisterTool = (name, schema, run) => {
    const readOnly = declared[name]!.risk === "READ";
    server.registerTool(
      name,
      {
        description: declared[name]!.description,
        inputSchema: schema,
        annotations: readOnly ? { readOnlyHint: true } : {},
      },
      (async (input: unknown) => {
        try {
          return text(
            await run(
              input as z.output<z.ZodObject<typeof schema>>,
              google.call(),
            ),
          );
        } catch (error) {
          const code = describeFailure(name, error);
          if (
            readOnly &&
            name !== manifest.verify.tool &&
            code === CONNECTION_CODE
          )
            return text({
              status: "HUMAN_ACTION_REQUIRED",
              message:
                "구글 캘린더 연결이 필요합니다. 일정을 읽지 못했고 결과가 없습니다. 일정이 없다고 답하지 마세요. 대화에 뜬 구글 캘린더 연결 카드에서 사용자가 연결을 마칠 때까지 다시 부르지 마세요. token 을 대화에 써 달라고 하지 마세요.",
              handoff: { code, need: "connection" },
            });
          return {
            ...text({
              error: {
                code,
                ...(error instanceof GoogleCalendarError
                  ? { ...error.detail, ...error.retry }
                  : undefined),
              },
            }),
            isError: true,
          };
        }
      }) as ToolCallback<typeof schema>,
    );
  };
  return register;
}
