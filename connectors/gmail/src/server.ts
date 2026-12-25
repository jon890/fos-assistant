import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { logStartFailure } from "./errors.ts";
import { Gmail, type GmailOptions } from "./gmail-client.ts";
import {
  hasProxyEnvironment,
  proxyFreeEnvironment,
  isSupportedBunVersion,
} from "./runtime.ts";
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
export { isSupportedBunVersion } from "./runtime.ts";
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

/** 프록시가 있으면 같은 Bun과 인자로 다시 시작한 뒤 표준 입출력을 그대로 연결한다. */
export async function runGmailServer(options: GmailOptions = {}) {
  if (hasProxyEnvironment(process.env)) {
    const child = Bun.spawn([process.execPath, ...process.argv.slice(1)], {
      cwd: process.cwd(),
      env: proxyFreeEnvironment(process.env),
      stdin: "inherit",
      stdout: "inherit",
      stderr: "inherit",
    });
    const forwardSigterm = () => child.kill("SIGTERM");
    const forwardSigint = () => child.kill("SIGINT");
    process.once("SIGTERM", forwardSigterm);
    process.once("SIGINT", forwardSigint);
    try {
      process.exitCode = await child.exited;
    } finally {
      process.off("SIGTERM", forwardSigterm);
      process.off("SIGINT", forwardSigint);
    }
    return;
  }

  await createGmailServer(options).connect(
    new StdioServerTransport(process.stdin, process.stdout, {
      maxBufferSize: STDIN_MAX_BYTES,
    }),
  );
}

if (import.meta.main) {
  if (isExtractProcess(process.argv)) {
    runExtractProcess();
  } else if (!isSupportedBunVersion(Bun.version)) {
    process.stderr.write(
      `GMAIL_MCP_UNSUPPORTED_BUN_VERSION: expected Bun ${MINIMUM_BUN_VERSION.join(".")} or later, got ${Bun.version}\n`,
    );
    process.exitCode = 1;
  } else {
    try {
      await runGmailServer();
    } catch (error) {
      logStartFailure(error);
      process.exitCode = 2;
    }
  }
}
