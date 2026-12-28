import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";
import { expect, test } from "bun:test";
import { join } from "node:path";

// 테스트 명령이 만든 실제 entry를 실행한다. 계정 없이 목록만 읽는다.
test("빌드한 entry의 stdio 도구 목록은 manifest와 정확히 같다", async () => {
  const root = join(import.meta.dir, "..");
  const manifest = await Bun.file(join(root, "assistant.json")).json();
  const client = new Client({ name: "bundle-contract-test", version: "1.0.0" });
  const transport = new StdioClientTransport({
    command: process.execPath,
    args: ["--no-env-file", join(root, "dist/github-mcp.js")],
    env: {},
    stderr: "pipe",
  });
  try {
    await client.connect(transport);
    const tools = (await client.listTools()).tools;
    expect(tools.map((tool) => tool.name).sort()).toEqual(
      Object.keys(manifest.tools).sort(),
    );
    for (const tool of tools) {
      expect(tool.inputSchema.type).toBe("object");
      expect(tool.annotations?.readOnlyHint === true).toBe(
        manifest.tools[tool.name].risk === "READ",
      );
    }
    // 프로필을 고치는 도구는 저장소를 인자로 받지 않는다.
    const update = tools.find((tool) => tool.name === "update_github_profile");
    expect(Object.keys(update?.inputSchema.properties ?? {}).sort()).toEqual([
      "chart",
      "expectedBranch",
      "expectedHead",
      "readme",
    ]);
  } finally {
    await client.close();
  }
});
