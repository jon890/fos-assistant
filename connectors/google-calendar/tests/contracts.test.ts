import { Client } from "@modelcontextprotocol/sdk/client/index.js";
import { StdioClientTransport } from "@modelcontextprotocol/sdk/client/stdio.js";
import { expect, test } from "bun:test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import manifest from "../assistant.json";

const root = join(import.meta.dir, "..");

test("빌드한 entry 가 값 없이 떠서 선언과 같은 도구 목록과 설명을 낸다", async () => {
  const client = new Client({ name: "bundle-contract-test", version: "1.0.0" });
  const transport = new StdioClientTransport({
    command: process.execPath,
    args: ["--no-env-file", join(root, "dist/google-calendar-mcp.js")],
    env: {},
    stderr: "pipe",
  });
  const declared: Record<string, { description: string; risk: string }> =
    manifest.tools;
  try {
    await client.connect(transport);
    const tools = (await client.listTools()).tools;
    expect(tools.map((tool) => tool.name)).toEqual(Object.keys(declared));
    for (const tool of tools) {
      expect(tool.description).toBe(declared[tool.name]!.description);
      expect(tool.annotations?.readOnlyHint === true).toBe(
        declared[tool.name]!.risk === "READ",
      );
    }
  } finally {
    await client.close();
  }
});

test("연결 화면의 설명이 다른 사람의 일정도 AI 모델에 전달된다고 알린다", () => {
  expect(manifest.description).toContain("공유받은 캘린더");
  expect(manifest.description).toContain(
    "다른 사람의 일정도 읽고 그 내용이 AI 모델에 전달됩니다",
  );
});

test("Google 단추가 권한 두 개로 세 칸을 대신하고 토큰 통로 env 가 서버에 있다", () => {
  const mcp = JSON.parse(readFileSync(join(root, ".mcp.json"), "utf8"));
  const env = mcp.mcpServers["google-calendar"].env;
  expect(manifest.oauth.provider).toBe("google");
  expect(manifest.oauth.scopes).toEqual([
    "https://www.googleapis.com/auth/calendar.events",
    "https://www.googleapis.com/auth/calendar.calendarlist.readonly",
  ]);
  expect(manifest.oauth.fields).toEqual(
    manifest.fields.map((field) => field.key),
  );
  expect(env[manifest.oauth.token_env]).toBe(`\${${manifest.oauth.token_env}}`);
});

test("오류 표는 서버가 내는 코드와 정확히 같다", () => {
  const source = readFileSync(join(root, "src/errors.ts"), "utf8");
  const type = source.slice(
    source.indexOf("export type GoogleCalendarErrorCode"),
    source.indexOf("export class"),
  );
  expect(new Set(type.match(/GOOGLE_CALENDAR_[A-Z_]+/g))).toEqual(
    new Set(Object.keys(manifest.errors)),
  );
});

test("쓰기 도구 다섯은 사람이 보는 대화에서만 쓰고 계정 밖으로 보내지 않는다고 선언한다", () => {
  const writes = Object.entries(manifest.tools).filter(
    ([, tool]) => tool.risk !== "READ",
  );
  expect(writes.map(([name]) => name)).toEqual([
    "create_google_calendar_event",
    "update_google_calendar_event",
    "move_google_calendar_event",
    "delete_google_calendar_event",
    "restore_google_calendar_event",
  ]);
  for (const [, tool] of writes)
    expect(tool).toMatchObject({
      risk: "WRITE",
      outbound: false,
      attended_only: true,
    });
});

test("스킬이 하위 비서에게 맡길 때 일정 ID 와 etag 를 함께 넘기게 한다", () => {
  const skill = readFileSync(
    join(root, "skills/google-calendar/SKILL.md"),
    "utf8",
  );
  const section = skill
    .split("## 다른 비서에게 맡기거나 맡을 때")[1]
    ?.split("\n## ")[0];
  for (const field of ["calendar_id", "id", "etag", "title", "start"])
    expect(section).toContain(`\`${field}\``);
});

test("스킬이 일정이 바뀌었으면 카드로 묻게 하고, 됐는지 모르는 쓰기를 못 했다고 보고하지 않게 한다", () => {
  const skill = readFileSync(
    join(root, "skills/google-calendar/SKILL.md"),
    "utf8",
  );
  const changed = skill
    .split("**`GOOGLE_CALENDAR_TARGET_CHANGED` 면")[1]
    ?.split("\n\n")[0];
  expect(changed).toContain("`ask_user`");
  const delegated = skill
    .split("## 맡은 일이면 먼저 볼 것")[1]
    ?.split("\n## ")[0];
  for (const phrase of ["calendar_id, id, etag, title, start", "`ask_user`"])
    expect(delegated).toContain(phrase);
  // 답을 받은 뒤 새로 읽은 etag 를 쓰면, 기다리는 사이 또 바뀐 일정을 덮어쓴다.
  const answered = delegated
    ?.split("\n")
    .find((line) => line.includes("사용자의 답이 오면"));
  expect(answered).toContain("일정을 다시 읽지 않고, 질문에 보인 그 일정의");
  for (const field of ["calendar_id", "id", "etag", "title", "start"])
    expect(answered).toContain(`\`${field}\``);
  expect(delegated).toMatch(
    /다시 `GOOGLE_CALENDAR_TARGET_CHANGED` 가 나오면.*`ask_user` 로 한 번 더 묻는다/,
  );
  expect(skill).not.toMatch(/일정을 다시 읽어 그 `etag` 로/);
  // 글로만 물으면 맡긴 비서가 사용자 대신 답해 다시 맡긴다.
  expect(delegated).toContain("**다른 것보다 먼저 `ask_user` 를 부른다.**");
  expect(delegated).toContain("답의 글로 묻지 않는다");
  const unknown = skill
    .split("\n")
    .find((line) => line.startsWith("- 됐는지 모르면"));
  expect(unknown).toContain("`achieved` 를 넣지 않는다");
});

test("지워진 일정을 바꾸려 하면 그대로 할지 묻지 않고 이미 지워졌다고 알리게 한다", () => {
  const skill = readFileSync(
    join(root, "skills/google-calendar/SKILL.md"),
    "utf8",
  );
  const direct = skill
    .split("**`GOOGLE_CALENDAR_TARGET_CHANGED` 면")[1]
    ?.split("\n\n")[0];
  expect(direct).toMatch(
    /`event\.deleted` 가 참이면 "그대로 할까요\?" 라고 묻지 않고, 이미 지워진 일정이라고 알린다/,
  );
  const delegated = skill
    .split("## 맡은 일이면 먼저 볼 것")[1]
    ?.split("\n## ")[0];
  const deleted = delegated?.search(/`deleted` 가 참이면 묻지 않는다/) ?? -1;
  expect(deleted).toBeGreaterThan(-1);
  // 지워졌는지를 카드로 묻기보다 먼저 본다.
  expect(deleted).toBeLessThan(
    delegated!.indexOf("**다른 것보다 먼저 `ask_user` 를 부른다.**"),
  );
  // 되살리기는 지운 일정이 대상이라 이 안내를 받지 않는다.
  for (const [name, notified] of [
    ["update_google_calendar_event", true],
    ["move_google_calendar_event", true],
    ["delete_google_calendar_event", true],
    ["restore_google_calendar_event", false],
  ] as const)
    expect(
      manifest.tools[name].description.includes("event.deleted 가 참이면"),
    ).toBe(notified);
});

test("스킬이 서버가 내는 거절 까닭마다 할 말을 갖는다", () => {
  const source = readFileSync(join(root, "src/write-tools.ts"), "utf8");
  const skill = readFileSync(
    join(root, "skills/google-calendar/SKILL.md"),
    "utf8",
  );
  const reasons = [...source.matchAll(/notEditable\("([a-z_]+)"/g)].map(
    ([, reason]) => reason,
  );
  expect(reasons.length).toBeGreaterThan(0);
  for (const reason of new Set(reasons))
    expect(skill).toContain(`| \`${reason}\` |`);
});
