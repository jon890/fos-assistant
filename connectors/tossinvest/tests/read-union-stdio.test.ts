import { expect, test } from "bun:test";
import { mkdtemp, rm, writeFile } from "node:fs/promises";
import { join } from "node:path";
import { tmpdir } from "node:os";
import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";
import {
  CURRENT_OPERATIONS,
  OPERATIONS,
  matchesOperation,
  type Account,
} from "../src/api-contract.ts";
import { successExample } from "./official-document.ts";
import { official as canonical } from "./official-fixture.ts";
import manifest from "../assistant.json";
import { FakeToss, credentials, tool } from "./support.ts";
import {
  readUnionCases,
  readOperationIds,
  readToolNames,
} from "./read-union-cases.ts";

for (const entry of ["src/server.ts", "dist/tossinvest-mcp.js"]) {
  test(`${entry}의 READ 도구가 모두 공식 GET 과 인증에 도달한다`, async () => {
    const expected = new Set(["issueOAuth2Token", ...readOperationIds]);
    // 조회 사례가 선언의 READ 도구를 빠짐없이 덮는다. 주문 준비와 브리핑 줄은 공식 GET 이 아니라 따로 본다.
    expect(readToolNames).toEqual(
      Object.entries(manifest.tools as Record<string, { risk: string }>)
        .filter(
          ([name, { risk }]) =>
            risk === "READ" &&
            name !== "prepare_trade" &&
            name !== "get_briefing_lines",
        )
        .map(([name]) => name)
        .sort(),
    );
    expect(CURRENT_OPERATIONS).toEqual(expected);
    const fake = new FakeToss(expected);
    const directory = await mkdtemp(join(tmpdir(), "toss-read-union-"));
    const client = new Client({ name: "read-union", version: "1.0" });
    const examples = new Map<string, { result: unknown }>();
    for (const call of readUnionCases) {
      for (const id of call.operations) {
        const operation = OPERATIONS.find((operation) => operation.id === id)!;
        const path = operation.path.replace(/\{(\w+)\}/g, (_, key) =>
          encodeURIComponent(String(call.args[key])),
        );
        const example = successExample(canonical, operation.path);
        examples.set(id, example);
        fake.on("GET", path, example);
      }
    }
    const exampleResult = (id: string) => examples.get(id)!.result;
    try {
      const preload = join(directory, "loopback.ts");
      await writeFile(
        preload,
        `const original = globalThis.fetch; globalThis.fetch = ((input, init) => { const url = String(input); if (!url.startsWith('https://openapi.tossinvest.com/')) throw new Error('unexpected-origin'); return original(url.replace('https://openapi.tossinvest.com', ${JSON.stringify(fake.url)}), init); });`,
      );
      await client.connect(
        new StdioClientTransport({
          command: process.execPath,
          args: ["--preload", preload, join(import.meta.dir, "..", entry)],
          env: {
            ...credentials,
            TOSSINVEST_ACCOUNT_SEQ: "9223372036854775807",
          },
          stderr: "pipe",
        }),
      );
      const listed = (await client.listTools()).tools;
      // READ 34개는 그대로이고 주문 준비 READ 하나와 실행 FINANCIAL 넷이 따로 있다.
      const financial = [
        "cancel_conditional_order",
        "cancel_order",
        "create_conditional_order",
        "create_order",
      ];
      // 브리핑 줄 도구는 여러 operation 을 묶은 도구라 공식 operation 대응표 밖이다.
      const trading = [...financial, "prepare_trade", "get_briefing_lines"];
      expect(
        listed
          .map(({ name }) => name)
          .filter((name) => !trading.includes(name))
          .sort(),
      ).toEqual(readToolNames);
      expect(listed.map(({ name }) => name).sort()).toEqual(
        Object.keys(manifest.tools).sort(),
      );
      for (const item of listed) {
        const declared = (
          manifest.tools as Record<
            string,
            { risk: string; approval?: string; description: string }
          >
        )[item.name]!;
        const read = !financial.includes(item.name);
        expect(declared.risk).toBe(read ? "READ" : "FINANCIAL");
        expect(declared.approval ?? "none").toBe(read ? "none" : "always");
        expect(item.description).toBe(declared.description);
        expect(item.description).not.toContain("undefined");
        expect(item.annotations?.readOnlyHint).toBe(read);
        expect(item.inputSchema.additionalProperties).toBe(false);
      }
      for (const call of readUnionCases) {
        for (const extra of [
          { account: "caller-account" },
          { token: "caller-token" },
          { url: "https://invalid.example" },
        ]) {
          const response = await client.callTool({
            name: call.name,
            arguments: { ...call.args, ...extra },
          });
          expect(response.isError).toBe(true);
          expect(fake.requests).toHaveLength(0);
        }
      }
      for (const call of readUnionCases) {
        const before = fake.seen("GET").length;
        const response = await tool(client, call.name, call.args);
        expect(response.result.isError).toBeUndefined();
        expect(response.result.structuredContent).toEqual(response.body);
        expect(
          fake
            .seen("GET")
            .slice(before)
            .map(
              (request) =>
                OPERATIONS.find((operation) =>
                  matchesOperation(operation, request.method, request.path),
                )!.id,
            ),
        ).toEqual(call.operations);
        if (call.name === "list_accounts") {
          const accounts = exampleResult("getAccounts") as Account[];
          expect(response.body.result).toEqual(
            accounts.map((row) => ({
              ...row,
              accountSeq: String(row.accountSeq),
              accountNo: `****${row.accountNo.slice(-4)}`,
            })),
          );
        } else if (call.name === "get_quotes") {
          expect(response.body.result).toEqual({
            prices: exampleResult("getPrices"),
            stocks: exampleResult("getStocks"),
          });
        } else if (call.name === "get_buying_power") {
          expect(response.body.result).toEqual({
            buyingPower: exampleResult("getBuyingPower"),
            sellableQuantity: exampleResult("getSellableQuantity"),
          });
        } else {
          expect(response.body.result).toEqual(
            exampleResult(call.operations[0]!),
          );
        }
      }
      expect(fake.seen("GET")).toHaveLength(37);
      expect(fake.seen("POST", "/oauth2/token")).toHaveLength(1);
      expect(
        fake.seen("POST").filter(({ path }) => path !== "/oauth2/token"),
      ).toHaveLength(0);
      expect(fake.seen("DELETE")).toHaveLength(0);
      expect(fake.requests).toHaveLength(38);
      expect(
        new Set(
          fake.requests.map(
            (request) =>
              OPERATIONS.find((operation) =>
                matchesOperation(operation, request.method, request.path),
              )!.id,
          ),
        ),
      ).toEqual(expected);
      for (const request of fake.seen("GET")) {
        const operation = OPERATIONS.find((operation) =>
          matchesOperation(operation, request.method, request.path),
        )!;
        const account = canonical.paths[operation.path]!.get!.parameters?.some(
          (parameter) =>
            "$ref" in parameter &&
            parameter.$ref === "#/components/parameters/AccountSeq",
        );
        expect(request.headers.get("x-tossinvest-account")).toBe(
          account ? "9223372036854775807" : null,
        );
        expect(request.headers.get("authorization")).toBe(
          "Bearer fake-access-token-1",
        );
        expect(request.body).toBe("");
      }
    } finally {
      await client.close();
      fake.stop();
      await rm(directory, { recursive: true, force: true });
    }
  });
}
