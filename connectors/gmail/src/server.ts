import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import manifest from "../assistant.json";
import {
  defineConnector,
  startConnector,
  type RegisterTool,
} from "../../core/connector/define.ts";
import { registerAttachmentTool } from "./attachment-tool.ts";
import { isExtractProcess, runExtractProcess } from "./attachment-process.ts";
import { BodyStore } from "./body-store.ts";
import { MINIMUM_BUN_VERSION, STDIN_MAX_BYTES } from "./constants.ts";
import { report } from "./errors.ts";
import { registerFileTools } from "./file-tools.ts";
import { registerFilterTools } from "./filter-tools.ts";
import { Gmail, type GmailOptions } from "./gmail-client.ts";
import { registerModifyLabelsTool, registerLabelTools } from "./label-tools.ts";
import { registerDraftTool, registerSendTools } from "./mail-tools.ts";
import { registerNewMessagesTool } from "./new-messages-tool.ts";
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

/** 도구가 던진 실패에 메일함이 바뀌었는지를 더해 등록한다. 요청의 실패와 응답 모양이 틀린 실패가 모두 여기를 지난다. */
const withChangeCount =
  (register: RegisterTool<Gmail>): RegisterTool<Gmail> =>
  (name, schema, run) =>
    register(name, schema, async (input, gmail) => {
      try {
        return await run(input, gmail);
      } catch (error) {
        throw gmail.failure(error);
      }
    });

const connector = defineConnector({
  manifest,
  report,
  minimumBunVersion: MINIMUM_BUN_VERSION,
  sdk: {
    McpServer: GmailMcpServer,
    StdioServerTransport: GmailStdioTransport,
  },
  openClient(options: GmailOptions = {}) {
    // 읽기 상한의 남은 시간이 섞이지 않게 도구 호출마다 새로 만든다.
    // 나눠 읽는 본문만 서버 하나가 함께 쓴다.
    const bodies = new BodyStore(options.now);
    return () => new Gmail(options, bodies);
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
    registerNewMessagesTool,
  ].map(
    (tools) => (register: RegisterTool<Gmail>) =>
      tools(withChangeCount(register)),
  ),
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
