import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import type { ToolAnnotations } from "@modelcontextprotocol/sdk/types.js";

const WRITE = { readOnlyHint: false, destructiveHint: false };
const SEND = { ...WRITE, openWorldHint: true };

/** 쓰기 도구의 표시다. 읽기 도구의 표시는 공통 등록이 `assistant.json` 의 위험도로 정한다. */
const WRITE_HINTS: Record<string, ToolAnnotations> = {
  create_draft: WRITE,
  modify_labels: WRITE,
  send_message: SEND,
  reply_to_message: SEND,
  create_label: WRITE,
  update_label: WRITE,
  create_filter: WRITE,
  delete_filter: { ...WRITE, destructiveHint: true },
  apply_labels_to_query: WRITE,
  trash_messages: WRITE,
  trash_messages_by_query: WRITE,
  restore_messages: WRITE,
  send_file_to_self: SEND,
};

/**
 * 도구를 등록할 때 쓰기 표시를 더하는 서버다. 공통 등록은 쓰기 도구를 표시 없이 등록하는데,
 * 그러면 MCP 명세의 기본값에 따라 초안이나 라벨도 되돌릴 수 없는 쓰기(`destructiveHint`)로 읽힌다.
 */
export class GmailMcpServer extends McpServer {
  override registerTool: McpServer["registerTool"] = (name, config, run) =>
    super.registerTool(
      name,
      {
        ...config,
        annotations: { ...config.annotations, ...WRITE_HINTS[name] },
      },
      run,
    );
}
