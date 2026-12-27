import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import manifest from "../assistant.json";
import {
  defineConnector,
  startConnector,
} from "../../core/connector/define.ts";
import { registerAttachmentTool } from "./attachment-tool.ts";
import { isExtractProcess, runExtractProcess } from "./attachment-process.ts";
import { MINIMUM_BUN_VERSION, STDIN_MAX_BYTES } from "./constants.ts";
import { report } from "./errors.ts";
import { registerFileTools } from "./file-tools.ts";
import { registerFilterTools } from "./filter-tools.ts";
import { Gmail, type GmailOptions } from "./gmail-client.ts";
import { registerModifyLabelsTool, registerLabelTools } from "./label-tools.ts";
import { registerDraftTool, registerSendTools } from "./mail-tools.ts";
import { registerReadTools } from "./read-tools.ts";
import { registerTrashTools } from "./trash-tools.ts";
import { GmailMcpServer } from "./write-hints.ts";

export { confirmComposedMessage } from "./compose.ts";
export type { GmailOptions } from "./gmail-client.ts";

/** 파일을 base64 로 받는 도구가 있어 표준 입력의 상한이 SDK 기본값보다 크다. */
class GmailStdioTransport extends StdioServerTransport {
  constructor() {
    super(undefined, undefined, { maxBufferSize: STDIN_MAX_BYTES });
  }
}

const connector = defineConnector({
  manifest,
  report,
  minimumBunVersion: MINIMUM_BUN_VERSION,
  sdk: {
    McpServer: GmailMcpServer,
    StdioServerTransport: GmailStdioTransport,
  },
  openClient(options: GmailOptions = {}) {
    // 토큰은 도구가 호출마다 받아 넘기므로 클라이언트 하나를 함께 쓴다.
    const gmail = new Gmail(options);
    return () => gmail;
  },
  tools: [
    registerReadTools,
    registerAttachmentTool,
    registerDraftTool,
    registerModifyLabelsTool,
    registerSendTools,
    registerLabelTools,
    registerFilterTools,
    registerTrashTools,
    registerFileTools,
  ],
});

export const createGmailServer = connector.createServer;

/** 서버를 표준 입출력에 잇는다. 테스트가 띄우는 프로세스는 가짜 Google 의 주소를 `options` 로 넘긴다. */
export const runGmailServer = (options?: GmailOptions) =>
  startConnector({
    report,
    minimumBunVersion: MINIMUM_BUN_VERSION,
    StdioServerTransport: GmailStdioTransport,
    createServer: () => createGmailServer(options),
  });

if (import.meta.main) {
  // 첨부의 글을 뽑는 자식 프로세스는 서버를 띄우지 않고 여기서 갈라진다.
  if (isExtractProcess(process.argv)) runExtractProcess();
  else await runGmailServer();
}
