/**
 * 도구 이름을 사람 말 문장으로 옮긴다.
 *
 * <p>도는 줄과 끝난 줄의 말이 다르다. 표에 없는 도구와 이름이 없는 도구는 일반 문장으로 보인다.
 * 플러그인 도구는 Control Plane 이 붙여 보낸 서비스 이름과 도구 제목(`connector`)으로 「서비스 이름 · 도구 제목」 이다.
 * `agent_delegate` 는 Control Plane 이 맡김 대상에서 정한 에이전트 이름이 있으면 「이름에게 맡기고 있어요」 다. 모델이 준 인자는 쓰지 않는다.
 * 이 파일은 같은 폴더의 문장 표(`tool-label-table.ts`)만 부른다. 단위 테스트가 `node --test` 로 직접 불러서다.
 */
import { LABELS, type Label } from "./tool-label-table.ts";

/** 플러그인 도구의 서비스 이름과 도구 제목이다. Control Plane 이 플러그인 선언에서 찾아 붙인다. */
export type ConnectorToolName = { service: string; title: string | null };

/** 문장 표에 있는 도구 이름이다. 등록되지 않은 이름이 표에 남지 않는지 `test/repo/tool-label-coverage.test.ts` 가 본다. */
export const LABELED_TOOLS: readonly string[] = Object.keys(LABELS);

/** 표에 없는 MCP 도구다. 도구 이름 원문을 보이지 않고 연결된 서비스를 썼다고만 알린다. */
const CONNECTED: Label = {
  running: "연결된 서비스를 쓰고 있어요",
  done: "연결된 서비스를 썼어요",
};

const UNKNOWN: Label = { running: "도구를 쓰고 있어요", done: "도구를 썼어요" };

const MCP_PREFIX = "mcp__";

/** MCP 도구는 `mcp__{서버}__{도구}` 로 온다. 마지막 `__` 뒤의 이름을 낸다. */
export function bareName(toolName: string | null): string | null {
  return toolName !== null && toolName.startsWith(MCP_PREFIX)
    ? toolName.slice(toolName.lastIndexOf("__") + 2)
    : toolName;
}

/** 플러그인 도구의 이름이다. 제목을 선언하지 않은 도구는 서비스 이름만이다. */
export function connectorLabel(connector: ConnectorToolName): string {
  return connector.title
    ? `${connector.service} · ${connector.title}`
    : connector.service;
}

export function toolLabel(
  toolName: string | null,
  running: boolean,
  connector?: ConnectorToolName | null,
  delegatedAgentName?: string | null,
): string {
  // 플러그인 도구는 도는 중이든 끝났든 같은 이름이다(spec REQ15).
  if (connector) return connectorLabel(connector);
  const name = bareName(toolName);
  // 맡은 에이전트를 알면 그 이름을 쓴다(스펙 assistant-hub DECISION30). 모르면 아래 표의 문장이다.
  const agent = delegatedAgentName?.trim();
  if (name === "agent_delegate" && agent)
    return running ? `${agent}에게 맡기고 있어요` : `${agent}에게 맡겼어요`;
  const label =
    name !== null && Object.hasOwn(LABELS, name)
      ? LABELS[name]!
      : toolName !== null && toolName.startsWith(MCP_PREFIX)
        ? CONNECTED
        : UNKNOWN;
  return running ? label.running : label.done;
}

/** 「내 브라우저」 도구다. Control Plane 이 이 도구의 `detail` 에 사이트 이름만 둔다(agent-browser 「PR4 도구 줄의 사이트 이름」). */
const BROWSER_TOOLS: readonly string[] = [
  "browser_tabs",
  "browser_page_read",
  "browser_page_screenshot",
  "browser_tab_close",
  "browser_tab_open",
  "browser_page_act",
  "browser_page_click",
  "service_connect",
  "browser_turn_wait",
  "browser_login_needed",
];

/** 줄에 바로 보여도 되는 `detail` 인가. 검색어와 사진 질문, 브라우저 도구의 사이트 이름만 사람 말이다. */
export function isReadableDetail(toolName: string | null): boolean {
  const name = bareName(toolName);
  return (
    name === "task_knowledge_read" ||
    name === "web_search" ||
    name === "vision_analyze" ||
    (name !== null && BROWSER_TOOLS.includes(name))
  );
}
