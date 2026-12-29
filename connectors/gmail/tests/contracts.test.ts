import { expect, test } from "bun:test";
import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { isSupportedBunVersion } from "../../core/runtime/mcp-runtime.ts";
import { MINIMUM_BUN_VERSION } from "../src/constants.ts";
import { createGmailServer } from "../src/server.ts";
import { withMcp } from "./support.ts";

const root = join(import.meta.dir, "..");
const manifest = JSON.parse(readFileSync(join(root, "assistant.json"), "utf8"));

test("manifest는 dashboard 필수 필드와 Gmail client ID pattern을 유지한다", () => {
  expect(manifest.id).toBe("gmail");
  expect(manifest.verify).toEqual({ tool: "get_profile" });
  expect(manifest.default_tool_policy).toBe("deny");
  expect(
    manifest.fields.find((field: { key: string }) => field.key === "client_id")
      .pattern,
  ).toBe("^[0-9A-Za-z_-]+\\.apps\\.googleusercontent\\.com$");
});

test("manifest 도구 선언은 MCP 서버 도구와 정확히 일치한다", async () => {
  const server = createGmailServer({ env: {} });
  await withMcp(server, async (client) => {
    expect(
      new Set((await client.listTools()).tools.map((tool) => tool.name)),
    ).toEqual(new Set(Object.keys(manifest.tools)));
  });
});

test("모든 MCP 도구는 사용자가 판단할 수 있는 설명을 제공한다", async () => {
  const server = createGmailServer({ env: {} });
  await withMcp(server, async (client) => {
    const tools = await client.listTools();
    expect(new Set(tools.tools.map((tool) => tool.name))).toEqual(
      new Set(Object.keys(manifest.tools)),
    );
    for (const tool of tools.tools) {
      expect(tool.description).toBe(manifest.tools[tool.name].description);
      expect(tool.description?.trim().length).toBeGreaterThan(20);
    }
    const byName = new Map(
      tools.tools.map((tool) => [tool.name, tool.description ?? ""]),
    );
    expect(byName.get("search_messages")).toMatch(/검색|search/i);
    expect(byName.get("modify_labels")).toMatch(/보관|archive|라벨|label/i);
    expect(byName.get("send_message")).toMatch(/결과|unknown|확인/i);
    expect(byName.get("apply_labels_to_query")).toMatch(
      /expected_count|승인|개수/i,
    );
  });
});

test("Gmail 서버 소스에는 메일 삭제와 messages.trash endpoint가 없고 첨부 endpoint를 부르는 곳은 하나뿐이다", () => {
  const files = readdirSync(join(root, "src"))
    .filter((name) => name.endsWith(".ts"))
    .map((name) => ({
      name,
      text: readFileSync(join(root, "src", name), "utf8"),
    }));
  const source = files.map((file) => file.text).join("\n");
  expect(source).not.toContain("batchDelete");
  // 휴지통 이동은 trash-tools.ts 의 도구가 batchModify 로 한다. messages.trash 와 untrash endpoint 는 부르지 않는다.
  expect(source).not.toMatch(/\/messages\/[^\n]*\/(?:un)?trash\b/);
  expect(source).not.toMatch(/\/messages[^\n]*"DELETE"/);
  // 메일을 읽는 도구가 이름 있는 첨부를 받지 않는지는 body-parts.test.ts 가, read_attachment 가 고른 첨부만 받는지는 attachment.test.ts 가 본다.
  const uses = files.flatMap((file) =>
    (file.text.match(/[^\n]*\/attachments\/[^\n]*/g) ?? []).map((line) => ({
      name: file.name,
      line: line.trim(),
    })),
  );
  expect(uses).toEqual([
    {
      name: "read-tools.ts",
      line: "`/messages/${messageId}/attachments/${attachmentId}`,",
    },
  ]);
});

test("도구를 나누어도 MCP 목록의 등록 순서를 유지한다", async () => {
  await withMcp(createGmailServer({ env: {} }), async (client) => {
    expect((await client.listTools()).tools.map((tool) => tool.name)).toEqual([
      "get_profile",
      "list_labels",
      "search_messages",
      "get_message",
      "get_thread",
      "read_attachment",
      "create_draft",
      "modify_labels",
      "send_message",
      "reply_to_message",
      "create_label",
      "update_label",
      "list_filters",
      "create_filter",
      "delete_filter",
      "apply_labels_to_query",
      "trash_messages",
      "trash_messages_by_query",
      "restore_messages",
      "send_file_to_self",
      "list_new_messages",
    ]);
  });
});

test.each([
  ["1.3.14", false],
  ["1.4.4", false],
  ["1.4.5-canary.1", false],
  ["1.4.5", true],
  ["1.5.0", true],
  ["2.0.0", true],
])("Bun %s의 최소 1.4.5 지원 여부를 숫자로 비교한다", (version, expected) => {
  expect(isSupportedBunVersion(version, MINIMUM_BUN_VERSION)).toBe(expected);
});

test("Google 단추 선언의 토큰 env 는 서버 env 에 있고 단추가 세 칸을 대신한다", () => {
  const mcp = JSON.parse(readFileSync(join(root, ".mcp.json"), "utf8"));
  const env = mcp.mcpServers.gmail.env;
  expect(manifest.oauth.provider).toBe("google");
  expect(env[manifest.oauth.token_env]).toBe(`\${${manifest.oauth.token_env}}`);
  expect(manifest.oauth.fields).toEqual(
    manifest.fields.map((field: { key: string }) => field.key),
  );
});

type ToolDeclaration = {
  risk: string;
  outbound?: boolean;
  attended_only?: boolean;
  secret_arguments?: string[];
  scheduled_write?: { items: string; ids?: string; undone_by?: string };
};

const declaredTools = manifest.tools as Record<string, ToolDeclaration>;

test("예약 작업에는 휴지통과 라벨, 초안만 열고 필터와 보내기, 500통 도구는 닫아 둔다", () => {
  // 새 쓰기 도구를 더해도 여기 적지 않으면 닫힌 채로 남는지 함께 본다.
  const open = Object.entries(declaredTools)
    .filter(([, tool]) => tool.scheduled_write !== undefined)
    .map(([name]) => name);
  expect(open.sort()).toEqual([
    "create_draft",
    "modify_labels",
    "trash_messages",
  ]);
});

test("예약 작업에 연 도구는 바깥으로 나가지 않는 쓰기이고 선언한 인자를 실제로 받는다", async () => {
  await withMcp(createGmailServer({ env: {} }), async (client) => {
    const { tools } = await client.listTools();
    for (const tool of tools) {
      const declared = declaredTools[tool.name];
      const scheduled = declared.scheduled_write;
      if (!scheduled) continue;
      expect(declared.risk).toBe("WRITE");
      expect(declared.outbound).toBe(false);
      expect(declared.attended_only).toBeUndefined();
      expect(declared.secret_arguments).toBeUndefined();
      const inputs = Object.keys(tool.inputSchema.properties ?? {});
      expect(inputs).toContain(scheduled.items);
      // 대상 번호와 되돌리는 도구는 함께 적고, 되돌리는 도구도 같은 번호 칸을 받아야 되살린 메일을 견줄 수 있다.
      expect(scheduled.ids === undefined).toBe(
        scheduled.undone_by === undefined,
      );
      if (scheduled.ids === undefined || scheduled.undone_by === undefined)
        continue;
      expect(inputs).toContain(scheduled.ids);
      expect(declaredTools[scheduled.undone_by].risk).toBe("WRITE");
      const undo = tools.find((other) => other.name === scheduled.undone_by);
      expect(Object.keys(undo?.inputSchema.properties ?? {})).toContain(
        scheduled.ids,
      );
    }
  });
});
