import assert from "node:assert/strict";
import test from "node:test";
import {
  connectorLabel,
  isReadableDetail,
  toolLabel,
} from "../../packages/shared/src/lib/tool-label.ts";

test("표에 있는 도구는 도는 줄과 끝난 줄의 말이 다르고 둘 다 해요체다", () => {
  // 말 자체는 표가 갖는다. 표를 찾았는지와 두 줄이 다른지만 본다.
  const generic = toolLabel("no_such_tool", true);
  for (const name of [
    "terminal",
    "vision_analyze",
    "web_search",
    "skill_view",
    "memory_read",
  ]) {
    const running = toolLabel(name, true);
    const done = toolLabel(name, false);
    assert.notEqual(running, generic, `${name} 이 표에 없다`);
    assert.notEqual(running, done, name);
    assert.ok(running.endsWith("요") && done.endsWith("요"), name);
  }
});

test("MCP 도구는 마지막 __ 뒤의 이름으로 표를 찾는다", () => {
  for (const name of ["artifact_write", "file_space_put", "file_space_read"])
    for (const running of [true, false])
      assert.equal(
        toolLabel(`mcp__fos_assistant__${name}`, running),
        toolLabel(name, running),
      );
  assert.equal(
    toolLabel("mcp__fos__artifact_write", false),
    toolLabel("artifact_write", false),
  );
  assert.notEqual(
    toolLabel("artifact_write", false),
    toolLabel("no_such_tool", false),
  );
});

test("작업 보드 조회 도구 둘은 보기만 했다는 문장이다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__work_tree_list", true),
    "작업 보드를 보고 있어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__work_tree_list", false),
    "작업 보드를 봤어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__work_tree_read", false),
    "작업 진행을 자세히 봤어요",
  );
});

test("지난 대화 찾기와 읽기는 둘 다 찾아봤다는 문장이다", () => {
  for (const name of ["conversation_search", "conversation_read"]) {
    assert.equal(
      toolLabel(`mcp__fos_assistant__${name}`, true),
      "지난 대화를 찾아보고 있어요",
    );
    assert.equal(
      toolLabel(`mcp__fos_assistant__${name}`, false),
      "지난 대화를 찾아봤어요",
    );
  }
});

test("넘기기 도구는 화면을 넘기는 말로 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__browser_handoff", true),
    "화면을 넘기고 있어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__browser_handoff", false),
    "화면을 넘겼어요",
  );
});

test("주문 내역 보고 도구는 주문 내역을 확인하는 말로 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__payment_orders_report", false),
    "주문 내역을 확인했어요",
  );
});

test("표에 없는 이름과 null 은 일반 문장이다", () => {
  assert.equal(toolLabel("fake-tool", true), "도구를 쓰고 있어요");
  assert.equal(toolLabel("fake-tool", false), "도구를 썼어요");
  assert.equal(toolLabel(null, true), "도구를 쓰고 있어요");
  assert.equal(toolLabel(null, false), "도구를 썼어요");
});

test("표에 없는 MCP 도구는 이름 원문 대신 연결된 서비스를 썼다고 보인다", () => {
  assert.equal(
    toolLabel("mcp__ledger__query", true),
    "연결된 서비스를 쓰고 있어요",
  );
  assert.equal(
    toolLabel("mcp__ledger__query", false),
    "연결된 서비스를 썼어요",
  );
  assert.equal(
    toolLabel("mcp__other__unknown_tool", false),
    "연결된 서비스를 썼어요",
  );
});

test("Object 의 기본 속성 이름은 일반 문장이다", () => {
  assert.equal(toolLabel("constructor", true), "도구를 쓰고 있어요");
  assert.equal(
    toolLabel("mcp__other__constructor", false),
    "연결된 서비스를 썼어요",
  );
});

test("검색어와 사진 질문만 줄에 바로 보여도 되는 detail 이다", () => {
  assert.equal(isReadableDetail("web_search"), true);
  assert.equal(isReadableDetail("vision_analyze"), true);
  assert.equal(isReadableDetail("mcp__search__web_search"), true);
  assert.equal(isReadableDetail("terminal"), false);
  assert.equal(isReadableDetail("mcp__ledger__query"), false);
  assert.equal(isReadableDetail(null), false);
});

test("memory_remember 는 기억해 두는 말로 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__memory_remember", true),
    "기억해 두고 있어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__memory_remember", false),
    "기억해 뒀어요",
  );
});

test("memory_set_kinds 는 기억의 종류를 바꾸는 말로 보이고 내용을 보이지 않는다", () => {
  const name = "mcp__fos_assistant__memory_set_kinds";
  assert.equal(toolLabel(name, true), "기억의 종류를 바꾸고 있어요");
  assert.equal(toolLabel(name, false), "기억의 종류를 바꿨어요");
  assert.equal(isReadableDetail(name), false);
});

test("memory_link 는 기억을 잇는 말로 보이고 내용을 보이지 않는다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__memory_link", true),
    "기억을 서로 잇고 있어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__memory_link", false),
    "기억을 서로 이었어요",
  );
  assert.equal(isReadableDetail("mcp__fos_assistant__memory_link"), false);
});

test("memory_search 는 이름을 보여주지 않고 기억을 찾는 말로 보인다", () => {
  for (const name of ["memory_search", "mcp__fos_assistant__memory_search"]) {
    assert.equal(toolLabel(name, true), "기억을 찾고 있어요");
    assert.equal(toolLabel(name, false), "기억을 찾았어요");
    assert.equal(isReadableDetail(name), false);
  }
});

test("memory_forget 은 승인 카드 없이 지우는 말로 보인다", () => {
  for (const name of ["memory_forget", "mcp__fos_assistant__memory_forget"]) {
    assert.equal(toolLabel(name, true), "기억을 지우고 있어요");
    assert.equal(toolLabel(name, false), "기억 지우기를 마쳤어요");
    assert.doesNotMatch(toolLabel(name, false), /승인/);
  }
});

test("원고 저장 도구는 저장했다고 말하지 않고 저장을 시작했다고 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__content_draft_preview", false),
    "원고 미리보기를 만들었어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__content_draft_save", false),
    "임시저장을 시작했어요",
  );
  assert.doesNotMatch(
    toolLabel("mcp__fos_assistant__content_draft_save", false),
    /저장했어요/,
  );
});

test("플러그인 도구는 도는 중이든 끝났든 「서비스 이름 · 도구 제목」 이다", () => {
  const gmail = { service: "Gmail", title: "메일 읽기" };
  assert.equal(
    toolLabel("mcp__gmail__get_message", true, gmail),
    "Gmail · 메일 읽기",
  );
  assert.equal(
    toolLabel("mcp__gmail__get_message", false, gmail),
    "Gmail · 메일 읽기",
  );
});

test("제목을 선언하지 않은 플러그인 도구는 서비스 이름만 보인다", () => {
  assert.equal(connectorLabel({ service: "Gmail", title: null }), "Gmail");
  assert.equal(
    toolLabel("mcp__gmail__x", false, { service: "Gmail", title: null }),
    "Gmail",
  );
});

test("그림 만들기 도구는 도는 중과 끝난 뒤 그림을 만드는 말로 보인다", () => {
  assert.equal(toolLabel("image_generate", true), "그림을 만들고 있어요");
  assert.equal(toolLabel("image_generate", false), "그림을 만들었어요");
});

test("예약 작업 지우기는 승인 요청이 아니라 바로 하는 말로 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__task_delete", false),
    "예약 작업 지우기를 마쳤어요",
  );
  for (const running of [true, false])
    assert.doesNotMatch(
      toolLabel("mcp__fos_assistant__task_delete", running),
      /승인/,
    );
});

test("agent_delegate 는 맡은 에이전트 이름을 알면 그 이름에게 맡기는 말이고, 모르면 「다른 에이전트」 다", () => {
  assert.equal(
    toolLabel("mcp__fos__agent_delegate", true, null, "커리어"),
    "커리어에게 맡기고 있어요",
  );
  assert.equal(
    toolLabel("agent_delegate", false, null, "커리어"),
    "커리어에게 맡겼어요",
  );
  assert.equal(
    toolLabel("agent_delegate", true, null, null),
    "다른 에이전트에게 맡기고 있어요",
  );
  assert.equal(
    toolLabel("agent_delegate", false, null, "  "),
    "다른 에이전트에게 맡겼어요",
  );
  // 다른 도구에는 이름을 쓰지 않는다.
  assert.equal(
    toolLabel("web_search", true, null, "커리어"),
    "검색하고 있어요",
  );
});

test("브라우저 도구는 사진 보기를 사람 말로 보이고 서버가 둔 사이트 이름을 줄에 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__browser_page_screenshot", false),
    "브라우저 화면을 사진으로 봤어요",
  );
  assert.equal(isReadableDetail("mcp__fos_assistant__browser_page_read"), true);
  assert.equal(
    toolLabel("browser_page_open", false),
    "브라우저에서 주소로 이동했어요",
  );
  assert.equal(
    toolLabel("browser_tab_open", false),
    "브라우저에 탭을 열었어요",
  );
  assert.equal(isReadableDetail("browser_page_open"), true);
  assert.equal(isReadableDetail("browser_tab_open"), true);
  assert.equal(isReadableDetail("browser_page_click"), true);
  assert.equal(isReadableDetail("browser_file_upload"), true);
  assert.equal(isReadableDetail("mcp__fos_assistant__browser_exec"), false);
});

test("브라우저 차례 기다리기는 사람 말로 보이고 앞에 선 건수를 줄에 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__browser_turn_wait", true),
    "브라우저 차례를 기다리고 있어요",
  );
  assert.equal(
    toolLabel("browser_turn_wait", false),
    "브라우저 차례를 기다렸어요",
  );
  assert.equal(isReadableDetail("mcp__fos_assistant__browser_turn_wait"), true);
});

test("로그인 알림 도구는 사람 말로 보이고 줄에 사이트 이름을 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__browser_login_needed", true),
    "로그인이 필요한지 확인하고 있어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__browser_login_needed", false),
    "로그인이 필요하다고 알렸어요",
  );
  assert.equal(
    isReadableDetail("mcp__fos_assistant__browser_login_needed"),
    true,
  );
});

test("지식 문서 도구는 바로 남긴 것과 제안 모두에 맞는 말로 보인다", () => {
  assert.equal(
    toolLabel("mcp__fos_assistant__knowledge_write", true),
    "지식을 정리하고 있어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__knowledge_write", false),
    "지식을 정리했어요",
  );
  assert.equal(
    toolLabel("mcp__fos_assistant__knowledge_archive", false),
    "끝난 지식을 정리했어요",
  );
});
