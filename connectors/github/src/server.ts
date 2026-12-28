import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import manifest from "../assistant.json";
import { defineConnector } from "../../core/connector/define.ts";
import { MINIMUM_BUN_VERSION } from "./constants.ts";
import { report } from "./errors.ts";
import { Github, type GithubOptions } from "./github-client.ts";
import { registerProfileTools } from "./profile-tools.ts";
import { registerPullTools } from "./pull-tools.ts";
import { registerReadTools } from "./read-tools.ts";
import { registerWriteTools } from "./write-tools.ts";

export type { GithubOptions } from "./github-client.ts";

const connector = defineConnector({
  manifest,
  report,
  minimumBunVersion: MINIMUM_BUN_VERSION,
  sdk: { McpServer, StdioServerTransport },
  openClient(options?: GithubOptions) {
    const client = new Github(options);
    return () => client.call();
  },
  tools: [
    registerReadTools,
    registerWriteTools,
    registerPullTools,
    registerProfileTools,
  ],
});

export const createGithubServer = connector.createServer;

if (import.meta.main) await connector.start();
