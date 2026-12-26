import { McpServer } from "@modelcontextprotocol/sdk/server/mcp.js";
import { StdioServerTransport } from "@modelcontextprotocol/sdk/server/stdio.js";
import { Tossinvest, type TossinvestOptions } from "./client.ts";
import { logStartFailure } from "./errors.ts";
import {
  serveWithoutProxy,
  startServer,
} from "../../core/runtime/mcp-runtime.ts";
import { MINIMUM_BUN_VERSION } from "./constants.ts";
import { createToolRegistration } from "./tool-registration.ts";
import { registerReadTools } from "./read-tools.ts";
import { registerStockTools } from "./stock-tools.ts";
import { registerAccountTools } from "./account-tools.ts";
import { registerMarketDataTools } from "./market-data-tools.ts";
import { registerMarketInfoTools } from "./market-info-tools.ts";
import { registerSectorTools } from "./sector-tools.ts";
import { registerConditionalReadTools } from "./conditional-read-tools.ts";
import { registerRankingTools } from "./ranking-tools.ts";
import { registerIndicatorTools } from "./indicator-tools.ts";
import { registerOrderReadTools } from "./order-read-tools.ts";
import { registerStockStatisticsTools } from "./stock-statistics-tools.ts";
import { registerTradingTools } from "./trading-tools.ts";
import { registerBriefingTools } from "./briefing-tools.ts";
import { registerTransactionTools } from "./transaction-tools.ts";

export type { TossinvestOptions } from "./client.ts";

export function createTossinvestServer(options: TossinvestOptions = {}) {
  const client = new Tossinvest(options);
  const server = new McpServer({ name: "fos-tossinvest", version: "1.0.0" });
  const register = createToolRegistration(server);
  registerReadTools(register, client);
  registerAccountTools(register, client);
  registerStockTools(register, client);
  registerMarketDataTools(register, client);
  registerMarketInfoTools(register, client);
  registerSectorTools(register, client);
  registerConditionalReadTools(register, client);
  registerRankingTools(register, client);
  registerIndicatorTools(register, client);
  registerOrderReadTools(register, client);
  registerTransactionTools(register, client);
  registerStockStatisticsTools(register, client);
  registerTradingTools(register, client);
  registerBriefingTools(register, client);
  return server;
}

export async function runTossinvestServer(options: TossinvestOptions = {}) {
  await serveWithoutProxy(() =>
    createTossinvestServer(options).connect(new StdioServerTransport()),
  );
}

if (import.meta.main)
  await startServer({
    service: "TOSSINVEST",
    minimumBunVersion: MINIMUM_BUN_VERSION,
    run: runTossinvestServer,
    logStartFailure,
  });
