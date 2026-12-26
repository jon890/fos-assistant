import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import manifest from "../assistant.json";
import { defineConnector } from "../../core/connector/define.ts";
import { MINIMUM_BUN_VERSION } from "./constants.ts";
import { report } from "./errors.ts";
import { GoogleCalendar, type GoogleCalendarOptions } from "./google-client.ts";
import { registerReadTools } from "./read-tools.ts";
import { registerWriteTools } from "./write-tools.ts";

export type { GoogleCalendarOptions } from "./google-client.ts";

const connector = defineConnector({
  manifest,
  report,
  minimumBunVersion: MINIMUM_BUN_VERSION,
  sdk: { McpServer, StdioServerTransport },
  openClient(options?: GoogleCalendarOptions) {
    const client = new GoogleCalendar(options);
    return () => client.call();
  },
  tools: [registerReadTools, registerWriteTools],
});

export const createGoogleCalendarServer = connector.createServer;

if (import.meta.main) await connector.start();
