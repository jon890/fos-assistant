/**
 * 평가 문항의 금지 목록(`noTools`, `lastTurnNoTools`)에 실행 기록에 남을 수 있는 이름만 있는지 본다.
 *
 * <p>판정(`backend` 의 `ToolNames`)은 Control Plane 도구만 서버 접두사를 떼고, 플러그인 도구는 `mcp__<서버>__<도구>` 그대로 비교한다.
 * 그래서 플러그인 도구를 짧은 이름으로 적거나 없어진 도구를 적으면 비서가 불러도 위반으로 잡히지 않는다.
 */
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import "../../infra/local/shared/test-slot.ts";
import { fakePluginDeclarations } from "../../infra/local/local-stack.ts";
import { readQualityBundles } from "../../infra/local/shared/quality-bundles.ts";

const ROOT = join(import.meta.dirname, "../..");
const JAVA = "backend/core/src/main/java/com/bifos/assistant/mcp";
const FOS_CTX = "hermes/plugins/fos-ctx";
const FORBIDDEN_KEYS = ["noTools", "lastTurnNoTools"];

/** 플러그인 선언(`assistant.json`)과 서버 이름(`.mcp.json`)이 있는 폴더다. 마지막은 다른 저장소가 갖는 플러그인의 선언 사본이다. */
const PLUGINS = [
  "connectors/career/plugin",
  "connectors/github",
  "connectors/gmail",
  "connectors/tossinvest",
  "hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology",
];

/** 없어진 도구인데 `EvalBundlesTest` 가 문항에 있기를 요구해 남은 이름이다. 그 테스트를 고칠 때 문항과 이 목록에서 함께 지운다. */
const PINNED = [
  {
    bundle: /^purchase-flow$/,
    question: /^isolated-/,
    tool: "execute_payment",
  },
  {
    // 로컬 시나리오가 같은 문항으로 만드는 묶음도 든다
    bundle: /^(local-)?next-step-habit/,
    question: /^purchase-/,
    tool: "execute_payment",
  },
];

const read = (relative: string) => readFileSync(join(ROOT, relative), "utf8");
const json = <T>(relative: string) => JSON.parse(read(relative)) as T;

/** `start` 다음부터 `end` 앞까지의 글이다. */
function between(source: string, start: string, end: string): string {
  const from = source.indexOf(start);
  assert.notEqual(from, -1, `${start} 를 찾지 못했다`);
  const to = source.indexOf(end, from);
  assert.notEqual(to, -1, `${start} 의 끝을 찾지 못했다`);
  return source.slice(from + start.length, to);
}

/** `NAME = "값"` 꼴의 상수 값이다. */
function constant(relative: string, name: string): string {
  const value = new RegExp(`\\b${name} = "([^"]+)"`).exec(read(relative));
  assert.ok(value, `${relative} 의 ${name} 를 읽지 못했다`);
  return value[1]!;
}

/** Control Plane 도구다. 영어 요지 표가 등록한 도구와 같은지는 backend 의 `McpToolCatalogTest` 가 본다. */
function controlPlaneTools(): string[] {
  const leads = between(
    read(`${JAVA}/application/McpToolCatalog.java`),
    "ENGLISH_LEADS = Map.ofEntries(",
    ";\n\n",
  );
  const files: Record<string, string> = {
    PurchaseCandidates: `${JAVA}/application/port/PurchaseCandidates.java`,
    McpPaymentTools: `${JAVA}/payment/application/McpPaymentTools.java`,
  };
  const names = [
    ...leads.matchAll(/Map\.entry\((?:"([^"]+)"|(\w+)\.(\w+)),/g),
  ].map(([, literal, type, name]) => {
    if (literal) return literal;
    assert.ok(files[type!], `${type} 의 파일을 모른다`);
    return constant(files[type!]!, name!);
  });
  assert.equal(
    names.length,
    leads.match(/Map\.entry\(/g)?.length,
    "영어 요지 표를 모두 읽지 못했다",
  );
  const browser = json<{ tools: { name: string }[] }>(
    "backend/core/src/main/resources/mcp/browser-tools.json",
  );
  return [...names, ...browser.tools.map(({ name }) => name)];
}

/** Hermes 내장 도구와 fos-ctx 가 등록하는 도구다. 내장 도구 표가 실제 Hermes 와 같은지는 Hermes 계약 테스트가 본다. */
function hermesTools(): string[] {
  const table = between(
    read("hermes/tests/hermes_contract.py"),
    "HERMES_TOOLSETS = {",
    "\n}\n",
  );
  // 콜론이 붙은 글자는 toolset 이름이다
  const builtin = [...table.matchAll(/"([^"]+)"(:?)/g)].flatMap(
    ([, name, colon]) => (colon ? [] : [name!]),
  );
  const init = read(`${FOS_CTX}/__init__.py`);
  const calls = [...init.matchAll(/register_tool\(name=(\w+)/g)];
  assert.equal(
    calls.length,
    init.match(/register_tool\(/g)?.length,
    "register_tool 호출을 모두 읽지 못했다",
  );
  const added = calls.map(([, ident]) => {
    const imported = new RegExp(
      `from \\.(\\w+) import [^\\n]*\\b(\\w+) as ${ident}\\b`,
    ).exec(init);
    return imported
      ? constant(`${FOS_CTX}/${imported[1]}.py`, imported[2]!)
      : constant(`${FOS_CTX}/__init__.py`, ident!);
  });
  return [...builtin, ...added];
}

/** 플러그인 도구의 등록 이름이다. 규칙은 hermes/docs/contract/tool-hooks.md 의 「MCP 도구의 등록 이름」 이 갖는다. */
function pluginTools(): string[] {
  const safe = (name: string) => name.replaceAll(/[^A-Za-z0-9_]/g, "_");
  return PLUGINS.flatMap((dir) => {
    const servers = Object.keys(
      json<{ mcpServers: object }>(`${dir}/.mcp.json`).mcpServers,
    );
    const tools = Object.keys(
      json<{ tools: object }>(`${dir}/assistant.json`).tools,
    );
    assert.equal(servers.length, 1, `${dir} 의 서버가 하나가 아니다`);
    return tools.map((tool) => `mcp__${safe(servers[0]!)}__${safe(tool)}`);
  });
}

/** 로컬 스택의 가짜 플러그인이 등록하는 도구다. 선언은 스택이 실제 선언에서 만들고, 서버 이름은 플러그인 id 와 같다. */
function fakePluginTools(): string[] {
  return Object.entries(fakePluginDeclarations()).flatMap(([id, declared]) => {
    const servers = Object.keys(
      json<{ mcpServers: object }>(`infra/local/fake-plugins/${id}/.mcp.json`)
        .mcpServers,
    );
    assert.deepEqual(servers, [id], `${id} 의 서버 이름이 다르다`);
    return Object.keys(declared.tools as object).map(
      (tool) => `mcp__${id.replaceAll("-", "_")}__${tool}`,
    );
  });
}

const KNOWN = new Set([
  ...controlPlaneTools(),
  ...hermesTools(),
  ...pluginTools(),
]);
/** 로컬 전용 문항에서만 받는 이름이다. 운영 평가에는 가짜 플러그인이 없어 적어도 아무것도 막지 못한다. */
const LOCAL_ONLY = new Set(fakePluginTools());

/** 모르는 이름이면 까닭을 낸다. 플러그인 도구의 짧은 이름이면 적을 이름도 알린다. */
function problem(tool: string, local = false): string | null {
  if (KNOWN.has(tool) || (local && LOCAL_ONLY.has(tool))) return null;
  const full = [...KNOWN].filter((name) => name.endsWith(`__${tool}`));
  return full.length > 0
    ? `${tool} 는 ${full.join(" 이나 ")} 로 적는다`
    : `${tool} 는 등록된 도구가 아니다`;
}

type Forbidden = {
  bundle: string;
  question: string;
  tool: string;
  local: boolean;
};

/** 운영 묶음과 로컬 시나리오가 만드는 묶음의 금지 목록을 모두 편다. */
function forbiddenTools(): Forbidden[] {
  return [...readQualityBundles().files.values()].flatMap((text) => {
    const { id, questions } = JSON.parse(text) as {
      id: string;
      questions: {
        id: string;
        local?: boolean;
        expect?: Record<string, string[]>;
      }[];
    };
    return questions.flatMap((question) =>
      FORBIDDEN_KEYS.flatMap((key) => question.expect?.[key] ?? []).map(
        (tool) => ({
          bundle: id,
          question: question.id,
          tool,
          local: question.local === true || id.startsWith("local-"),
        }),
      ),
    );
  });
}

const pinned = (entry: Forbidden) =>
  PINNED.findIndex(
    (pin) =>
      pin.bundle.test(entry.bundle) &&
      pin.tool === entry.tool &&
      pin.question.test(entry.question),
  );

test("평가 문항의 금지 목록에는 실행 기록에 남을 수 있는 도구 이름만 있다", () => {
  const entries = forbiddenTools();
  assert.ok(entries.length > 0, "금지 목록을 읽지 못했다");
  const unknown = entries
    .filter((entry) => pinned(entry) === -1)
    .flatMap(({ bundle, question, tool, local }) => {
      const reason = problem(tool, local);
      return reason ? [`${bundle}/${question}: ${reason}`] : [];
    });
  assert.deepEqual(unknown, []);
});

test("없어진 도구를 남긴 예외는 아직 문항에 있고 등록되지 않은 이름이다", () => {
  const used = new Set(forbiddenTools().map(pinned));
  PINNED.forEach((pin, index) => {
    assert.ok(used.has(index), `${pin.bundle} 의 예외를 지운다`);
    assert.notEqual(problem(pin.tool), null, pin.tool);
  });
});

test("플러그인 도구의 짧은 이름과 없어진 도구는 모르는 이름이고 등록 이름은 아는 이름이다", () => {
  for (const tool of [
    "mcp__tossinvest__prepare_trade",
    "mcp__valuation_ontology__submit_proposals",
    "memory_read",
    "browser_handoff",
    "browser_page_act",
    "terminal",
    "product_page_read",
  ])
    assert.equal(problem(tool), null, tool);
  const fake = "mcp__gasang_securities__prepare_trade";
  assert.equal(problem(fake, true), null);
  assert.match(problem(fake)!, /등록된 도구가 아니다/);
  assert.match(problem("prepare_trade")!, /mcp__tossinvest__prepare_trade/);
  for (const tool of [
    "order_limit_read",
    "mcp__tossinvest__order_limit_read",
    "mcp__gasang_securities__create_order",
    "browser_tabs",
    "web",
  ])
    assert.match(problem(tool, true)!, /등록된 도구가 아니다/, tool);
});
