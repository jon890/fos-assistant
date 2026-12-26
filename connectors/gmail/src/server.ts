import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { logStartFailure } from "./errors.ts";
import { Gmail, type GmailOptions } from "./gmail-client.ts";
import {
  serveWithoutProxy,
  startServer,
} from "../../core/runtime/mcp-runtime.ts";
import { MINIMUM_BUN_VERSION, STDIN_MAX_BYTES } from "./constants.ts";
import { createToolRegistration } from "./tool-registration.ts";
import { registerReadTools } from "./read-tools.ts";
import { registerAttachmentTool } from "./attachment-tool.ts";
import { isExtractProcess, runExtractProcess } from "./attachment-process.ts";
import { registerDraftTool, registerSendTools } from "./mail-tools.ts";
import { registerModifyLabelsTool, registerLabelTools } from "./label-tools.ts";
import { registerFilterTools } from "./filter-tools.ts";
import { registerFileTools } from "./file-tools.ts";
import { registerTrashTools } from "./trash-tools.ts";

export { confirmComposedMessage } from "./compose.ts";
export type { GmailOptions } from "./gmail-client.ts";

export function createGmailServer(options: GmailOptions = {}) {
  const gmail = new Gmail(options);
  const server = new McpServer({ name: "fos-gmail", version: "1.0.0" });
  const register = createToolRegistration(server);
  registerReadTools(register, gmail);
  registerAttachmentTool(register, gmail);
  registerDraftTool(register, gmail);
  registerModifyLabelsTool(register, gmail);
  registerSendTools(register, gmail);
  registerLabelTools(register, gmail);
  registerFilterTools(register, gmail);
  registerTrashTools(register, gmail);
  registerFileTools(register, gmail);
  return server;
}

export async function runGmailServer(options: GmailOptions = {}) {
  await serveWithoutProxy(() =>
    createGmailServer(options).connect(
      new StdioServerTransport(undefined, undefined, {
        maxBufferSize: STDIN_MAX_BYTES,
      }),
    ),
  );
}

if (import.meta.main) {
  if (isExtractProcess(process.argv)) runExtractProcess();
  else
    await startServer({
      service: "GMAIL",
      minimumBunVersion: MINIMUM_BUN_VERSION,
      run: runGmailServer,
      logStartFailure,
    });
}
