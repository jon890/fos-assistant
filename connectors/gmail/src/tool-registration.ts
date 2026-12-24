import manifest from "../assistant.json";
import type {
  McpServer,
  ToolCallback,
} from "@modelcontextprotocol/sdk/server/mcp.js";
import type { ToolAnnotations } from "@modelcontextprotocol/sdk/types.js";
import type { z } from "zod";
import { guard } from "./errors.ts";

/** 도구의 입력 타입은 그 도구가 선언한 zod 스키마에서 끌어낸다. */
export type RegisterTool = <Shape extends z.ZodRawShape>(
  name: string,
  schema: Shape,
  annotations: ToolAnnotations,
  run: (input: z.output<z.ZodObject<Shape>>) => Promise<unknown>,
) => void;

export function createToolRegistration(server: McpServer) {
  const descriptions: Record<string, { description: string }> = manifest.tools;
  const register: RegisterTool = (name, schema, annotations, run) =>
    server.registerTool(
      name,
      {
        description: descriptions[name]!.description,
        inputSchema: schema,
        annotations,
      },
      // 도구 서버가 `schema` 로 검증한 값을 넘기지만 generic 안에서는 TypeScript 가 두 타입을 같다고 보지 못한다.
      ((input: unknown) =>
        guard(name, () =>
          run(input as z.output<z.ZodObject<typeof schema>>),
        )) as ToolCallback<typeof schema>,
    );
  return register;
}
