import assert from "node:assert/strict";
import test from "node:test";
import {
  browserCatalog,
  cardLine,
  cardState,
  isBrowserTool,
  needsBrowserCatalog,
  statusLine,
} from "../../src/lib/status-line.ts";

// 브라우저 카드와 상태 줄의 판정이다(docs/features/connectors/chat-service-connection/design.md 의 「PR5 브라우저 카드」, 「PR5 상태 줄」).

const catalog = browserCatalog([
  { ownerBrowser: true, tools: [{ name: "product_search" }] },
  { ownerBrowser: false, tools: [{ name: "mail_list" }] },
]);

test("「내 브라우저」 도구와 브라우저를 쓰는 플러그인 도구만 브라우저 활동이다", () => {
  assert.equal(isBrowserTool("mcp__fos__browser_page_read", null), true);
  assert.equal(isBrowserTool("browser_page_open", null), true);
  assert.equal(isBrowserTool("browser_tab_open", null), true);
  assert.equal(
    isBrowserTool("mcp__fos__service_connect", null, "timetreeapp.com"),
    true,
  );
  assert.equal(isBrowserTool("service_connect", null, null), false);
  assert.equal(isBrowserTool("service_connect", null, ""), false);
  assert.equal(isBrowserTool("mcp__fos__browser_page_click", null), true);
  assert.equal(isBrowserTool("mcp__fos__browser_file_upload", null), true);
  assert.equal(isBrowserTool("mcp__shop__product_search", null), false);
  assert.equal(isBrowserTool("mcp__shop__product_search", catalog), true);
  assert.equal(isBrowserTool("mcp__mail__mail_list", catalog), false);
  assert.equal(isBrowserTool("web_search", catalog), false);
  assert.equal(isBrowserTool(null, catalog), false);
});

test("MCP 도구를 쓴 답이 있을 때만 카탈로그를 읽는다", () => {
  assert.equal(needsBrowserCatalog(["web_search", null]), false);
  assert.equal(needsBrowserCatalog(["mcp__shop__product_search"]), true);
});

test("카드는 답이 돌면 일하는 중, 끝났고 열린 사람 카드가 있으면 기다리는 중, 그 밖은 끝남이고 끝남에는 한 줄이 없다", () => {
  assert.equal(cardState(true, ["login"]), "working");
  assert.equal(cardState(false, ["approval"]), "waiting");
  assert.equal(cardState(false, []), "done");
  // 답이 끝난 뒤 승인한 화면 조작이 도는 동안은 일하는 중이다
  assert.equal(cardState(false, [], true), "working");
  assert.equal(
    cardLine("working", "mcp__fos__browser_page_act"),
    "화면에 입력하고 있어요",
  );
  assert.equal(
    cardLine("working", "mcp__fos__browser_file_upload"),
    "파일을 올리고 있어요",
  );
  assert.equal(
    cardLine("working", "mcp__fos__browser_page_read"),
    "화면을 읽고 있어요",
  );
});

test("상태 줄은 사람을 기다리는 쪽이 먼저다", () => {
  const base = { running: true, acting: true, browsing: true };
  assert.equal(
    statusLine({ ...base, waits: ["human", "approval", "login"] }),
    "login",
  );
  assert.equal(
    statusLine({ ...base, waits: ["human", "approval"] }),
    "approval",
  );
  assert.equal(statusLine({ ...base, waits: ["human"] }), "human");
  assert.equal(statusLine({ ...base, waits: [] }), "typing");
  assert.equal(statusLine({ ...base, acting: false, waits: [] }), "browsing");
});

test("도는 동안 브라우저 도구를 썼으면 도구 사이에도 「웹 둘러보는 중」 이고, 끝나면 사라진다", () => {
  // 브라우저 도구 뒤 다른 도구가 돌아도 같은 답의 활동에 브라우저 도구가 남아 있다
  assert.equal(
    statusLine({ running: true, waits: [], acting: false, browsing: true }),
    "browsing",
  );
  assert.equal(
    statusLine({ running: false, waits: [], acting: false, browsing: true }),
    null,
  );
  assert.equal(
    statusLine({ running: true, waits: [], acting: false, browsing: false }),
    null,
  );
  // 브라우저를 쓰지 않은 답은 사람을 기다려도 상태 줄이 없다
  assert.equal(
    statusLine({
      running: false,
      waits: ["approval"],
      acting: false,
      browsing: false,
    }),
    null,
  );
});
