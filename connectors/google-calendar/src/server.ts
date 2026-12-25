import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { MINIMUM_BUN_VERSION } from "./constants.ts";
import { logStartFailure } from "./errors.ts";
import { GoogleCalendar, type GoogleCalendarOptions } from "./google-client.ts";
import { registerReadTools } from "./read-tools.ts";
import {
  hasProxyEnvironment,
  isSupportedBunVersion,
  proxyFreeEnvironment,
} from "./runtime.ts";
import { createToolRegistration } from "./tool-registration.ts";
import { registerWriteTools } from "./write-tools.ts";

export { isSupportedBunVersion } from "./runtime.ts";
export type { GoogleCalendarOptions } from "./google-client.ts";

/** 값 없이 떠서 도구 목록을 낸다. 토큰은 도구를 부를 때 env 에서 읽는다. */
export function createGoogleCalendarServer(
  options: GoogleCalendarOptions = {},
) {
  const server = new McpServer({
    name: "fos-google-calendar",
    version: "1.0.0",
  });
  const register = createToolRegistration(server, new GoogleCalendar(options));
  registerReadTools(register);
  registerWriteTools(register);
  return server;
}

/** 프록시가 있으면 같은 Bun과 인자로 다시 시작한 뒤 표준 입출력을 그대로 연결한다. */
export async function runGoogleCalendarServer(
  options: GoogleCalendarOptions = {},
) {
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

  await createGoogleCalendarServer(options).connect(new StdioServerTransport());
}

if (import.meta.main) {
  if (!isSupportedBunVersion(Bun.version)) {
    process.stderr.write(
      `GOOGLE_CALENDAR_MCP_UNSUPPORTED_BUN_VERSION: expected Bun ${MINIMUM_BUN_VERSION.join(".")} or later, got ${Bun.version}\n`,
    );
    process.exitCode = 1;
  } else {
    try {
      await runGoogleCalendarServer();
    } catch (error) {
      logStartFailure(error);
      process.exitCode = 2;
    }
  }
}
