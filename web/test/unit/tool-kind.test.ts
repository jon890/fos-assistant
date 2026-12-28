import assert from "node:assert/strict";
import test from "node:test";
import {
  activitySummaryLabel,
  toolKind,
  type ActivityUse,
} from "../../packages/shared/src/lib/tool-kind.ts";

const tool = (
  toolName: string,
  connector?: { service: string; title: string | null },
): ActivityUse => ({
  kind: "TOOL",
  toolName,
  connector: connector ?? null,
});

test("검색, 페이지 읽기, Gmail 을 쓴 답은 셋을 처음 쓴 차례로 잇는다", () => {
  assert.equal(
    activitySummaryLabel(
      [
        tool("web_search"),
        tool("web_extract"),
        tool("mcp__gmail__get_message", {
          service: "Gmail",
          title: "메일 읽기",
        }),
      ],
      "done",
    ),
    "웹 검색 · 페이지 읽기 · Gmail",
  );
});

test("종류가 다섯이면 셋 뒤에 「외 2」 가 붙는다", () => {
  assert.equal(
    activitySummaryLabel(
      [
        tool("web_search"),
        tool("memory_read"),
        tool("terminal"),
        tool("vision_analyze"),
        { kind: "SUBAGENT" },
      ],
      "done",
    ),
    "웹 검색 · 기억 · 파일 작업 외 2",
  );
});

test("같은 종류를 여러 번 써도 한 번만 적는다", () => {
  assert.equal(
    activitySummaryLabel(
      [
        tool("memory_read"),
        tool("mcp__fos_assistant__memory_remember"),
        tool("memory_search"),
        tool("read_file"),
        tool("patch"),
      ],
      "done",
    ),
    "기억 · 파일 작업",
  );
});

test("중지와 실패는 머리말 뒤에 그때까지 쓴 종류를 잇는다", () => {
  assert.equal(
    activitySummaryLabel([tool("web_search")], "stopped"),
    "하다가 멈췄어요 · 웹 검색",
  );
  assert.equal(
    activitySummaryLabel([{ kind: "SUBAGENT" }], "failed"),
    "끝까지 하지 못했어요 · 도우미",
  );
  assert.equal(activitySummaryLabel([], "stopped"), "하다가 멈췄어요");
  assert.equal(activitySummaryLabel([], "failed"), "끝까지 하지 못했어요");
});

test("쓴 것이 없는 블록은 「차례로 정리했어요」 다", () => {
  assert.equal(activitySummaryLabel([], "done"), "차례로 정리했어요");
});

test("플러그인을 찾지 못한 MCP 도구는 「연결된 서비스」, 그 밖은 「그 밖의 도구」 다", () => {
  assert.equal(toolKind("mcp__ledger__query").name, "연결된 서비스");
  assert.equal(toolKind("fake-tool").name, "그 밖의 도구");
  assert.equal(toolKind(null).name, "그 밖의 도구");
  assert.equal(toolKind("constructor").name, "그 밖의 도구");
});

test("지금 문장 표의 도구는 모두 종류가 있다", () => {
  const tools = [
    "terminal",
    "read_file",
    "write_file",
    "patch",
    "search_files",
    "skill_view",
    "vision_analyze",
    "web_search",
    "web_extract",
    "artifact_write",
    "file_space_put",
    "file_space_search",
    "file_space_read",
    "file_space_send",
    "memory_read",
    "memory_search",
    "memory_remember",
    "memory_set_kinds",
    "memory_link",
    "follow_up_propose",
    "content_draft_preview",
    "content_draft_save",
    "approval_resume",
  ];
  for (const name of tools) assert.notEqual(toolKind(name).id, "other", name);
});

test("접힌 줄에 숫자 횟수와 내부 도구 이름이 없다", () => {
  const label = activitySummaryLabel(
    [
      tool("web_search"),
      tool("web_search"),
      tool("mcp__x__y"),
      tool("web_extract"),
    ],
    "done",
  );
  assert.doesNotMatch(label, /[0-9]|mcp__/);
});

test("그림을 만든 답은 「그 밖의 도구」 가 아니라 「그림 만들기」 다", () => {
  assert.deepEqual(toolKind("image_generate"), {
    id: "image-gen",
    name: "그림 만들기",
  });
  assert.equal(
    activitySummaryLabel([tool("web_search"), tool("image_generate")], "done"),
    "웹 검색 · 그림 만들기",
  );
});

test("하위 에이전트를 만드는 도구와 하위 에이전트 사건은 같은 「도우미」 로 한 번만 적는다", () => {
  assert.equal(
    activitySummaryLabel([tool("delegate_task"), { kind: "SUBAGENT" }], "done"),
    "도우미",
  );
});

test("다른 에이전트에게 맡기는 Control Plane 도구는 연결된 서비스가 아니라 「다른 에이전트」 다", () => {
  assert.equal(
    toolKind("mcp__fos_assistant__agent_delegate").name,
    "다른 에이전트",
  );
});

test("지식 문서 도구는 기억 종류로 묶인다", () => {
  assert.deepEqual(
    toolKind("mcp__fos_assistant__knowledge_write"),
    toolKind("memory_read"),
  );
  assert.deepEqual(toolKind("knowledge_archive"), toolKind("memory_read"));
});

test("지난 대화 찾기와 읽기는 한 종류로 묶인다", () => {
  assert.equal(
    activitySummaryLabel(
      [
        tool("mcp__fos_assistant__conversation_search"),
        tool("mcp__fos_assistant__conversation_read"),
      ],
      "done",
    ),
    "지난 대화 찾기",
  );
});
