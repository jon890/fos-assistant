import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { MINIMUM_BUN_VERSION } from "./constants.ts";
import { logStartFailure } from "./errors.ts";
import { GoogleCalendar, type GoogleCalendarOptions } from "./google-client.ts";
import { registerReadTools } from "./read-tools.ts";
import {
  serveWithoutProxy,
  startServer,
} from "../../core/runtime/mcp-runtime.ts";
import { createToolRegistration } from "./tool-registration.ts";
import { registerWriteTools } from "./write-tools.ts";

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

export async function runGoogleCalendarServer(
  options: GoogleCalendarOptions = {},
) {
  await serveWithoutProxy(() =>
    createGoogleCalendarServer(options).connect(new StdioServerTransport()),
  );
}

if (import.meta.main)
  await startServer({
    service: "GOOGLE_CALENDAR",
    minimumBunVersion: MINIMUM_BUN_VERSION,
    run: runGoogleCalendarServer,
    logStartFailure,
  });
