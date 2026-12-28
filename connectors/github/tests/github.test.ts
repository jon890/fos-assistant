import { expect, test } from "bun:test";
import declared from "../assistant.json";
import mcp from "../.mcp.json";
import fixture from "./server-tools.json";

test("공식 서버의 도구 선택과 기본 거절 정책이 선언 목록과 맞는다", () => {
  expect(mcp.mcpServers.github).toEqual({
    type: "http",
    url: "https://api.githubcopilot.com/mcp/",
  });
  expect(declared.default_tool_policy).toBe("deny");
  const names = Object.keys(declared.tools).sort();
  expect(declared.headers["X-MCP-Tools"].split(",").sort()).toEqual(names);
  expect(fixture.tools.map((tool) => tool.name).sort()).toEqual(names);
  expect(declared.tools.label_write.call_constraints.allowed_values).toEqual({
    method: ["create", "update"],
  });
  expect(declared.tools.label_write.call_constraints.argument_names).toEqual(
    Object.keys(
      fixture.tools.find((tool) => tool.name === "label_write")!.inputSchema
        .properties,
    ),
  );
  expect(declared.tools.pull_request_review_write.call_constraints).toEqual({
    argument_names: Object.keys(
      fixture.tools.find((tool) => tool.name === "pull_request_review_write")!
        .inputSchema.properties,
    ),
    allowed_values: { method: ["create", "submit_pending"] },
    optional_values: { event: ["COMMENT"] },
    required_values_by_method: { submit_pending: { event: ["COMMENT"] } },
  });
  const fileSchema = fixture.tools.find(
    (tool) => tool.name === "create_or_update_file",
  )!.inputSchema;
  expect(fileSchema.required).toEqual([
    "owner",
    "repo",
    "path",
    "content",
    "message",
    "branch",
  ]);
  expect(
    declared.tools.create_or_update_file.call_constraints.argument_names,
  ).toEqual(Object.keys(fileSchema.properties));
  expect(
    declared.tools.create_or_update_file.call_constraints.profile_file,
  ).toMatchObject({ owner_arg: "owner", repo_arg: "repo", path_arg: "path" });
  expect(
    fixture.tools.find((tool) => tool.name === "pull_request_review_write")!
      .inputSchema.required,
  ).toEqual(["method", "owner", "repo", "pullNumber"]);
  expect(
    declared.tools.create_or_update_file.call_constraints.profile_file.paths,
  ).toEqual(["README.md", "agent-usage.svg"]);
  for (const name of [
    "merge_pull_request",
    "delete_file",
    "delete_repository",
    "create_repository",
    "fork_repository",
    "actions_run_trigger",
    "manage_notification_subscription",
    "list_code_scanning_alerts",
  ])
    expect(declared.tools).not.toHaveProperty(name);
});

test("기존 GitHub 단추 연결로 계정을 확인하고 요청한 쓰기를 작업 기록에 남긴다", () => {
  expect(declared.oauth).toEqual({ provider: "github" });
  expect(declared.fields).toEqual([]);
  expect(declared.verify.tool).toBe("get_me");
  for (const tool of Object.values(declared.tools)) {
    if (tool.risk === "WRITE")
      expect(tool).toMatchObject({ outbound: true, grant: false });
  }
});
