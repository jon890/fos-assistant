import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import manifest from "../assistant.json";

const TOOLS: Record<string, { risk: string; outbound?: boolean }> =
  manifest.tools;
/** 되돌릴 수 없는 쓰기다. 선언에 이 구분이 없어 여기 둔다. */
const DESTRUCTIVE = new Set(["delete_filter"]);

/**
 * 도구를 등록할 때 쓰기 표시를 더하는 서버다. 공통 등록은 쓰기 도구를 표시 없이 등록하는데,
 * 그러면 MCP 명세의 기본값에 따라 초안이나 라벨도 되돌릴 수 없는 쓰기(`destructiveHint`)로 읽힌다.
 */
export class GmailMcpServer extends McpServer {
  override registerTool: McpServer["registerTool"] = (name, config, run) =>
    super.registerTool(
      name,
      config.annotations?.readOnlyHint
        ? config
        : {
            ...config,
            annotations: {
              readOnlyHint: false,
              destructiveHint: DESTRUCTIVE.has(name),
              ...(TOOLS[name]?.outbound && { openWorldHint: true }),
            },
          },
      run,
    );
}
