import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import manifest from "../assistant.json";
import { defineConnector } from "../../core/connector/define.ts";
import { MINIMUM_BUN_VERSION } from "./constants.ts";
import { report } from "./errors.ts";
import { NaverMail, type NaverMailOptions } from "./naver-mail.ts";
import { registerTools } from "./tools.ts";

const connector = defineConnector({
  manifest,
  report,
  minimumBunVersion: MINIMUM_BUN_VERSION,
  sdk: { McpServer, StdioServerTransport },
  openClient(options?: NaverMailOptions) {
    // 접속 횟수와 멈춤은 도구 호출 사이에 이어져야 해서 서버 하나가 함께 쓴다.
    const naver = new NaverMail(options);
    return () => naver;
  },
  tools: [registerTools],
});

export const createNaverMailServer = connector.createServer;

if (import.meta.main) await connector.start();
