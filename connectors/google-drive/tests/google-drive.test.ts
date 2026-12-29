// 원격 서버라 띄울 코드가 없다. 우리가 여는 범위와 연결 방법이 정한 대로인지만 본다.
// server-tools.json 은 로그인 없이 받은 공식 서버의 도구 목록(2026-12-28)에서 설명을 뺀 것이다. 실제 서버에는 접속하지 않는다.
import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(import.meta.dir, "..");
const json = (name: string) =>
  JSON.parse(readFileSync(join(ROOT, name), "utf8"));
const declared = json("assistant.json");

test("찾기와 읽기 넷만 열고 서버의 나머지 도구는 거절한다", () => {
  expect(Object.keys(declared.tools).sort()).toEqual([
    "get_file_metadata",
    "list_recent_files",
    "read_file_content",
    "search_files",
  ]);
  for (const tool of Object.values<{ risk: string }>(declared.tools))
    expect(tool.risk).toBe("READ");
  expect(declared.default_tool_policy).toBe("deny");
  const closed = json("tests/server-tools.json")
    .tools.map((tool: { name: string }) => tool.name)
    .filter((name: string) => !(name in declared.tools));
  expect(closed).toEqual([
    "add_comment_reply",
    "copy_file",
    "create_file",
    "download_file_content",
    "get_file_permissions",
    "get_shared_drive_metadata",
    "list_file_revisions",
    "list_shared_drives",
    "request_access",
    "resolve_comment_thread",
    "share_file",
    "trash_file",
    "update_file",
    "upload_file_revision",
  ]);
});

test("공식 서버에 단추로만 연결하고 읽기 권한 하나만 받는다", () => {
  expect(json(".mcp.json").mcpServers["google-drive"]).toEqual({
    type: "http",
    url: "https://drivemcp.googleapis.com/mcp/v1",
  });
  expect(declared.oauth).toEqual({
    provider: "google-agent",
    scopes: ["https://www.googleapis.com/auth/drive.readonly"],
  });
  expect(declared.fields).toEqual([]);
  // 읽기만 여는 플러그인이라 드라이브 사이트를 맡지 않는다. 맡으면 사용자의 브라우저로도 드라이브가 열리지 않는다.
  for (const key of ["headers", "owned_sites"])
    expect(declared).not.toHaveProperty(key);
});

test("확인 도구는 인자 없이 부를 수 있는 읽기 도구다", () => {
  const verify = json("tests/server-tools.json").tools.find(
    (tool: { name: string }) => tool.name === declared.verify.tool,
  );
  expect(verify.annotations.readOnlyHint).toBe(true);
  expect(verify.inputSchema).not.toHaveProperty("required");
});
