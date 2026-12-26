import manifest from "../assistant.json";
import type { z } from "zod";
import type {
  McpServer,
  ToolCallback,
} from "@modelcontextprotocol/sdk/server/mcp.js";
import { guard } from "./errors.ts";
import type { Github, GithubCall } from "./github-client.ts";

export type RegisterTool = <Shape extends z.ZodRawShape>(
  name: string,
  schema: Shape,
  run: (
    input: z.output<z.ZodObject<Shape>>,
    call: GithubCall,
  ) => Promise<unknown>,
) => void;

/**
 * 도구를 등록한다. 설명과 읽기 표시는 `assistant.json` 의 선언에서 읽어 선언과 서버가 어긋나지 않게 한다.
 * 도구 호출마다 새 `GithubCall` 을 만들어 토큰과 전체 시간 상한을 그 호출 안에서만 쓴다.
 */
export function createToolRegistration(server: McpServer, github: Github) {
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
      ((input: unknown) =>
        guard(name, () =>
          run(input as z.output<z.ZodObject<typeof schema>>, github.call()),
        )) as ToolCallback<typeof schema>,
    );
  };
  return register;
}
