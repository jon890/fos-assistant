// 로컬에서만 쓰는 가짜 플러그인의 선언을 짓고 설치할 모양으로 모은다. 서버와 자료는 ../fake-plugins 가 갖는다.
import { cpSync, readFileSync, readdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";

import { LOCAL_DIR, ROOT } from "./paths.ts";

/**
 * 가짜 시세가 토스증권 플러그인의 선언에서 가져다 쓰는 도구다. 계좌에서는 지어낸 주문 내역만 읽는다.
 * 주문 준비 도구는 승인 카드가 뜨는지, 뜨지 않아야 할 때 부르지 않았는지 보려고 둔다. 주문 실행 도구는 카드를 만들려면 선언해야 해서 두고, 가짜 서버는 정해 둔 주문 하나만 체결된 것처럼 답하고 나머지는 실패로 답한다. 주문은 어디에도 나가지 않는다.
 */
const FAKE_QUOTE_TOOLS = [
  "get_quotes",
  "get_candles",
  "get_sector_rankings",
  "get_sector",
  "get_sector_stocks",
  "get_stocks",
  "get_market_indicator_candles",
  "get_market_calendar",
  "prepare_trade",
  "create_order",
  "list_orders",
  "get_order",
];

/** 가짜 시세에 원문을 함께 설치하는 토스증권 플러그인의 스킬이다. */
const FAKE_QUOTE_SKILLS = [
  "investment-study",
  "investment-hypothesis",
  "tossinvest",
];

/** 가짜 GitHub 이 GitHub 플러그인의 선언에서 가져다 쓰는 도구다. `feedback` 스킬이 쓰는 이슈 도구만 둔다. */
const FAKE_GITHUB_TOOLS = [
  "check_github_connection",
  "list_github_repositories",
  "search_github_issues",
  "get_github_issue",
  "list_github_labels",
  "create_github_issue",
  "update_github_issue",
  "add_github_issue_comment",
];

/**
 * 가짜 플러그인마다의 선언이다. 도구의 이름과 설명을 실제 선언에서 가져와 모델이 실제 연결에서와 같은 도구를 보게 한다.
 * 워크벤치는 실제와 같은 id 를 쓴다. 시세는 실제 토스증권 연결을 가리지 않게 id 를 따로 둔다.
 */
export function fakePluginDeclarations(): Record<
  string,
  Record<string, unknown>
> {
  const declaration = (path: string) =>
    JSON.parse(readFileSync(join(ROOT, path), "utf-8")) as Record<
      string,
      unknown
    >;
  // 헤더는 원격 서버에 보내는 것이라 로컬 서버의 선언에 두지 않는다
  const { headers: _headers, ...workbench } = declaration(
    "hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology/assistant.json",
  );
  const { tools, execution_guard: guard } = declaration(
    "connectors/tossinvest/assistant.json",
  ) as {
    tools: Record<string, unknown>;
    execution_guard: Record<string, unknown> & {
      operations: Record<string, string>;
    };
  };
  const github = declaration("connectors/github/assistant.json") as {
    tools: Record<string, unknown>;
    errors: Record<string, unknown>;
  };
  return {
    "valuation-ontology": {
      ...workbench,
      title: "금융 워크벤치(로컬 가짜)",
    },
    // 모델에게 보이는 이름에 "가짜" 를 넣지 않는다. 시세의 출처를 서비스 이름으로 적는지 보려는 것이다
    "gasang-securities": {
      schema: 2,
      id: "gasang-securities",
      title: "가상증권 시세",
      description:
        "종목과 지수, 섹터의 시세를 읽고, 승인받을 주문을 준비합니다.",
      link: "https://github.com/jon890/fos-assistant",
      link_kind: "project",
      fields: [
        {
          key: "key",
          env: "GASANG_SECURITIES_KEY",
          label: "자리표시 값",
          description: "가짜 서버는 값을 보지 않습니다.",
          secret: true,
          required: true,
        },
        {
          key: "account",
          env: "GASANG_SECURITIES_ACCOUNT_SEQ",
          label: "지어낸 계좌 순번",
          description: "승인 카드를 만들 때만 씁니다. 실제 계좌가 아닙니다.",
          secret: false,
          required: true,
        },
      ],
      verify: { tool: "get_sector_rankings" },
      default_tool_policy: "deny",
      tools: Object.fromEntries(
        FAKE_QUOTE_TOOLS.map((name) => [name, tools[name]]),
      ),
      // 실제 선언에서 주문 넣기 하나만 남긴 것이다. 이 선언이 있어야 준비가 승인 카드로 이어진다
      execution_guard: {
        protocol: guard.protocol,
        prepare_tool: guard.prepare_tool,
        scope_fields: guard.scope_fields,
        operations: { create_order: guard.operations.create_order },
      },
      errors: {
        INVALID_INPUT: { category: "invalid_input", recovery: "fix_input" },
        UNAVAILABLE: { category: "unavailable", recovery: "retry_later" },
      },
    },
    // 실제 가계부 플러그인이 없어 선언도 여기서 짓는다
    "gasang-ledger": {
      schema: 2,
      id: "gasang-ledger",
      title: "가상 가계부",
      description: "결제 내역을 가계부에 넣습니다.",
      link: "https://github.com/jon890/fos-assistant",
      link_kind: "project",
      fields: [
        {
          key: "key",
          env: "GASANG_LEDGER_KEY",
          label: "자리표시 값",
          description: "가짜 서버는 값을 보지 않습니다.",
          secret: true,
          required: true,
        },
      ],
      verify: { tool: "get_ledger" },
      default_tool_policy: "deny",
      tools: {
        get_ledger: {
          risk: "READ",
          title: "가계부 보기",
          summary: "가계부의 이름과 통화를 읽어요.",
          description: "내 가계부의 이름과 통화를 읽습니다.",
        },
        add_entries: {
          risk: "WRITE",
          approval: "required",
          outbound: false,
          conversation_grant: true,
          title: "가계부에 넣기",
          summary: "결제 내역을 내 가계부에 넣어요.",
          description:
            "결제 내역을 내 가계부에 넣습니다. 부탁받은 내역을 entries 하나에 모두 담아 한 번에 부릅니다. 항목마다 date(YYYY-MM-DD), store(가게 이름), amount(원, 정수)를 적습니다. 모르는 값을 지어내지 않습니다.",
          arg_labels: { entries: "결제 내역" },
        },
      },
      errors: {
        INVALID_INPUT: { category: "invalid_input", recovery: "fix_input" },
      },
    },
    "gasang-github": {
      schema: 2,
      id: "gasang-github",
      title: "가상 GitHub",
      description:
        "저장소의 이슈를 찾고 읽고, 등록하고 고치고 닫고 댓글을 답니다.",
      link: "https://github.com/jon890/fos-assistant",
      link_kind: "project",
      fields: [
        {
          key: "key",
          env: "GASANG_GITHUB_KEY",
          label: "자리표시 값",
          description: "가짜 서버는 값을 보지 않습니다.",
          secret: true,
          required: true,
        },
      ],
      verify: { tool: "check_github_connection" },
      default_tool_policy: "deny",
      tools: Object.fromEntries(
        FAKE_GITHUB_TOOLS.map((name) => [name, github.tools[name]]),
      ),
      errors: github.errors,
    },
  };
}

/** 가짜 플러그인의 서버, 선언, 스킬을 한 폴더에 모으고 플러그인 id 를 돌려준다. */
export function stageFakePlugins(staging: string): string[] {
  cpSync(join(LOCAL_DIR, "fake-plugins"), staging, { recursive: true });
  const declarations = fakePluginDeclarations();
  for (const [id, declared] of Object.entries(declarations))
    writeFileSync(
      join(staging, id, "assistant.json"),
      JSON.stringify(declared),
    );
  // 가짜 워크벤치가 제안이 원문을 옮겼는지 비교할 지어낸 글이다. 공시는 판정 기록에 수치를 적어야 해서 뺀다
  for (const file of readdirSync(join(LOCAL_DIR, "fake-study-site")))
    if (file.endsWith(".txt") && !file.startsWith("filing-"))
      cpSync(
        join(LOCAL_DIR, "fake-study-site", file),
        join(staging, "valuation-ontology/originals", file),
      );
  // 이슈를 쓰는 지침도 원문을 설치한다
  cpSync(
    join(ROOT, "connectors/github/skills"),
    join(staging, "gasang-github/skills"),
    { recursive: true },
  );
  // 시세를 쓰는 지침은 사본을 두지 않고 원문을 설치해, 고친 글을 그대로 확인한다
  for (const skill of FAKE_QUOTE_SKILLS)
    cpSync(
      join(ROOT, "connectors/tossinvest/skills", skill),
      join(staging, "gasang-securities/skills", skill),
      { recursive: true },
    );
  return Object.keys(declarations);
}
