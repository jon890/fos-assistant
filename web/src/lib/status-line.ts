/**
 * 답 안 브라우저 카드의 상태와 대화의 상태 줄을 정하는 순수 함수다. 판정은 `docs/features/connectors/chat-service-connection/design.md` 의
 * 「PR5 브라우저 카드」, 「PR5 상태 줄」 이 갖는다. 이 파일은 상대 import 만 쓴다. 단위 테스트가 `node --test` 로 직접 불러서다.
 */
import { bareName } from "../../packages/shared/src/lib/tool-label.ts";

const MCP_PREFIX = "mcp__";

/** 「내 브라우저」 도구의 끝 이름이다. */
const BROWSER_TOOLS: readonly string[] = [
  "browser_tabs",
  "browser_page_read",
  "browser_page_screenshot",
  "browser_tab_close",
  "browser_page_open",
  "browser_tab_open",
  "browser_page_act",
  "browser_page_click",
  "browser_file_upload",
];

/** 카탈로그에서 뽑은 사용자 브라우저를 쓰는 플러그인 도구의 끝 이름이다. */
export type BrowserCatalog = { tools: ReadonlySet<string> };

type CatalogItem = {
  ownerBrowser: boolean;
  tools: { name: string }[];
};

export function browserCatalog(items: CatalogItem[]): BrowserCatalog {
  return {
    tools: new Set(
      items
        .filter((item) => item.ownerBrowser)
        .flatMap((item) => item.tools.map((tool) => tool.name)),
    ),
  };
}

/** 그 도구가 「내 브라우저」 도구이거나 브라우저를 쓰는 플러그인 도구인가. 플러그인 도구는 카탈로그가 있어야 안다. */
export function isBrowserTool(
  name: string | null,
  catalog: BrowserCatalog | null,
  site: string | null = null,
): boolean {
  if (name === null) return false;
  const bare = bareName(name);
  if (bare === null) return false;
  // 사이트 연결은 탭을 열었을 때만 도구 줄에 사이트가 있다. 플러그인 연결로 보낸 호출은 브라우저 활동이 아니다(chat-service-connection 「PR5 브라우저 카드」)
  if (bare === "service_connect") return site !== null && site !== "";
  if (BROWSER_TOOLS.includes(bare)) return true;
  return (
    name.startsWith(MCP_PREFIX) && catalog !== null && catalog.tools.has(bare)
  );
}

/** 카탈로그가 있어야 판정할 도구가 있는가. MCP 도구를 쓴 답이 있을 때만 카탈로그를 읽는다. */
export function needsBrowserCatalog(names: (string | null)[]): boolean {
  return names.some((name) => name !== null && name.startsWith(MCP_PREFIX));
}

/** 그 답이 띄운 열린 사람 카드의 종류다. */
export type HumanWait = "login" | "approval" | "human";

export type CardState = "working" | "waiting" | "done";

/**
 * 답이 돌거나 그 답이 띄운 화면 조작 승인이 실행 중이면 일하는 중, 끝났고 열린 사람 카드가 있으면 기다리는 중, 그 밖은 끝남이다.
 */
export function cardState(
  running: boolean,
  waits: HumanWait[],
  acting = false,
): CardState {
  if (running || acting) return "working";
  return waits.length > 0 ? "waiting" : "done";
}

export type StatusKey = "login" | "approval" | "human" | "typing" | "browsing";

export const STATUS_TEXT: Record<StatusKey, string> = {
  login: "로그인을 기다리는 중",
  approval: "승인을 기다리는 중",
  human: "직접 해 주실 일을 기다리는 중",
  typing: "화면에 입력하는 중",
  browsing: "웹 둘러보는 중",
};

/**
 * 마지막 답의 상태 줄이다. 브라우저 도구를 쓰지 않은 답에는 없다(spec REQ10). 사람을 기다리는 쪽이 먼저다. 실행이 도는 동안
 * 브라우저 도구를 한 번이라도 썼으면 도구 사이에도 「웹 둘러보는 중」 을 둔다. 셀 것이 없으면 null 이다.
 */
export function statusLine({
  running,
  waits,
  acting,
  browsing,
}: {
  /** 마지막 답의 실행이 도는가 */
  running: boolean;
  /** 마지막 답이 띄운 열린 사람 카드 */
  waits: HumanWait[];
  /** 승인한 화면 조작이 실행 중인가 */
  acting: boolean;
  /** 마지막 답이 브라우저 도구를 썼는가 */
  browsing: boolean;
}): StatusKey | null {
  if (!browsing) return null;
  if (waits.includes("login")) return "login";
  if (waits.includes("approval")) return "approval";
  if (waits.includes("human")) return "human";
  if (acting) return "typing";
  if (running) return "browsing";
  return null;
}

/** 카드의 한 줄이다. 일하는 중이면 마지막 브라우저 도구로 동사를 고른다. */
export function cardLine(
  state: Exclude<CardState, "done">,
  lastTool: string | null,
): string {
  if (state === "waiting") return "사람을 기다리는 중이에요";
  const bare = bareName(lastTool);
  if (bare === "browser_page_act") return "화면에 입력하고 있어요";
  if (bare === "browser_file_upload") return "파일을 올리고 있어요";
  if (bare === "browser_page_open") return "주소로 이동하고 있어요";
  if (bare === "browser_tab_open" || bare === "browser_tab_close")
    return "탭을 다루고 있어요";
  return "화면을 읽고 있어요";
}
