import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { z } from "zod";
import manifest from "../assistant.json";
import {
  defineConnector,
  type RegisterTool,
} from "../../core/connector/define.ts";
import {
  ConnectorError,
  createConnectorReport,
} from "../../core/connector/errors.ts";
import {
  createServiceCall,
  type ServiceCall,
} from "../../core/connector/service-call.ts";
import type { Env } from "../../core/runtime/mcp-runtime.ts";

type ExampleErrorCode = "EXAMPLE_UNAUTHORIZED" | "EXAMPLE_UNAVAILABLE";
class ExampleError extends ConnectorError<ExampleErrorCode> {}

const report = createConnectorReport<ExampleErrorCode>(manifest, {
  codes: ["EXAMPLE_UNAUTHORIZED"],
  message:
    "예시 메모 연결이 필요합니다. 결과가 없습니다. 사용자가 연결을 마칠 때까지 다시 부르지 마세요.",
});

type ExampleOptions = { apiBase?: string; env?: Env };

/** 도구를 부를 때마다 새 요청 묶음을 만들고, 허용 목록을 거치는 `api` 만 도구에 준다. 토큰은 그때 env 에서 읽는다. */
function openClient(options: ExampleOptions = {}) {
  const env = options.env ?? process.env;
  return () =>
    createServiceCall({
      unavailable: (diagnostic, extra) =>
        new ExampleError("EXAMPLE_UNAVAILABLE", diagnostic, extra),
      apiBase: options.apiBase ?? "https://api.example.com",
      allowedCalls: [/^GET \/notes$/],
      headers: { accept: "application/json" },
      timeoutMs: 8_000,
      deadlineMs: 25_000,
      responseMaxBytes: 1024 * 1024,
      async readToken() {
        const token = env.EXAMPLE_API_TOKEN?.trim();
        if (!token) throw new ExampleError("EXAMPLE_UNAUTHORIZED");
        return token;
      },
    }).api;
}

function registerTools(register: RegisterTool<ServiceCall["api"]>) {
  register(
    "list_example_notes",
    { query: z.string().max(100).default("") },
    async ({ query }, api) => {
      const response = await api("GET", "/notes", { query: { query } });
      if (!response.ok)
        throw new ExampleError(
          response.status === 401
            ? "EXAMPLE_UNAUTHORIZED"
            : "EXAMPLE_UNAVAILABLE",
          { stage: "api", status: String(response.status) },
          { retry: response.retry },
        );
      return { notes: response.data };
    },
  );
}

const connector = defineConnector({
  manifest,
  report,
  minimumBunVersion: [1, 4, 5],
  sdk: { McpServer, StdioServerTransport },
  openClient,
  tools: [registerTools],
});

export const createExampleServer = connector.createServer;

if (import.meta.main) await connector.start();
