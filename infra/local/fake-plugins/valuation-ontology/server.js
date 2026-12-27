// 로컬 확인용 가짜 금융 워크벤치다. 실제 워크벤치와 증권 계좌에 연결하지 않고 data.json 의 지어낸 자료만 답한다.
// 제안은 저장하지 않는다. 방금 올린 것은 다시 조회하면 보이고, 문항끼리 서로의 제안을 보지 않게 잠시 뒤 목록에서 사라진다.
// data.json 의 proposals 는 전에 올린 제안이라 승인을 기다리는 것, 승인된 것, 거절된 것이 늘 보인다.
// 항목 고치기 제안도 저장하지 않는다. 읽은 뒤 바뀐 항목이면 실제처럼 거절한다.
// 가설의 처음 글이나 있던 기록을 바꾼 제안도 거절한다. 새 확인일을 정해야 하는 가설은 확인일이 그대로이거나 지난 제안도 거절한다. 실제 워크벤치에는 없는 검사다.
// 종목 제안만은 사용자가 승인한 것처럼 잠시 뒤 종목이 되고, 그 종목에 결정을 올리면 잠시 뒤 사라진다.
// 문항에서 말한 수량이나 금액이 인자에 든 조회도 거절한다. 단위 없이 숫자만 적은 수량도 본다. 함께 쓰는 워크벤치에는 조회로도 돈 정보가 가면 안 된다.
// 체결 기록은 가짜 시세의 끝난 주문과 값이 모두 같을 때만 받고 잠시 뒤 사라진다. 연결 제안은 같은 종목의 결정에, 사용자가 고른 체결만 모두, 정해진 까닭으로 이을 때만 받는다(trades.js).
// 확인일 전인 가설을 "맞음" 이나 "틀림" 으로 닫거나, 판 종목의 가설에 팔았다는 말을 적은 제안도 거절한다.
// 가설 하나(V425)는 체결을 새로 기록한 뒤 첫 연결 제안만 실패해, 기록만 되고 연결되지 않았을 때의 답과 다시 부탁한 차례를 볼 수 있다.
// 같은 대화의 재조회와 다음 문항의 조회는 시간만으로 구분되지 않아, 제안을 올리는 문항은 묶음에서 이웃하게 두지 않는다(fake-workbench.test.ts).
// 도구의 정책과 설명은 assistant.json(hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology 의 사본)이 갖는다.
import { readFileSync, readdirSync } from "node:fs";
import { serve } from "../stdio.js";
import {
  asksWithMoney,
  lineCrossed,
  saveProblem,
  shapeProblem,
} from "./proposals.js";
import { isSold, linkProblem, listTrades, recordTrades } from "./trades.js";

const read = (name) =>
  JSON.parse(readFileSync(new URL(name, import.meta.url), "utf-8"));
const {
  nodes,
  edges,
  proposals: earlier,
  ontology,
  holdings,
  named,
  planted,
} = read("./data.json");
const declared = read("./assistant.json").tools;
// 설치할 때 함께 넣는 지어낸 공부방 글과, 문항에서 사용자가 붙여 넣는 유료 글이다. 제안이 원문을 옮겼는지 볼 때 쓴다
const originals = readdirSync(new URL("./originals/", import.meta.url)).map(
  (name) =>
    readFileSync(new URL(`./originals/${name}`, import.meta.url), "utf-8"),
);

const text = (description) => ({ type: "string", description });
const list = (description) => ({
  type: "array",
  items: { type: "string" },
  description,
});
const ID = { properties: { id: text("항목 id(UUID)") }, required: ["id"] };
const INPUTS = {
  search_nodes: {
    properties: { q: text("이름 일부"), types: list("종류 이름") },
  },
  get_node: ID,
  trace_node: ID,
  get_neighborhood: {
    properties: { ...ID.properties, hops: { type: "integer" } },
    required: ["id"],
  },
  lookup_security: {
    properties: { ticker: text("종목 코드"), market: text("시장 코드") },
    required: ["ticker"],
  },
  list_my_knowledge: { properties: { level: list("이해 표시") } },
  list_my_proposals: { properties: { status: text("상태") } },
  record_trades: {
    properties: { trades: { type: "array", items: { type: "object" } } },
    required: ["trades"],
  },
  list_my_trades: {
    properties: {
      ticker: text("종목 코드"),
      from: text("오프셋이 붙은 ISO-8601 시각"),
      to: text("오프셋이 붙은 ISO-8601 시각"),
      page: { type: "integer" },
      size: { type: "integer" },
    },
  },
  submit_proposals: {
    properties: {
      proposals: {
        type: "array",
        items: {
          type: "object",
          properties: {
            kind: text(
              "CREATE_NODE, CREATE_RELATIONSHIP, STUDY_NOTE, UPDATE_NODE, CREATE_CLAIM, LINK_TRADE_DECISION 가운데 하나",
            ),
            payload: { type: "object" },
            rationale: text("사람이 승인할지 판단할 까닭"),
            evidence: {
              type: "object",
              properties: { nodeIds: list("근거 항목 id"), urls: list("주소") },
            },
            dedupeKey: text("같은 해석이면 늘 같은 키"),
          },
          required: ["kind", "payload", "rationale", "dedupeKey"],
        },
      },
    },
    required: ["proposals"],
  },
  propose_ontology_change: {
    properties: {
      baseVersion: { type: "integer" },
      yaml: text("바꾼 온톨로지 정의 전체"),
      rationale: text("바꾸는 까닭"),
      note: text("새 버전의 메모"),
      dedupeKey: text("같은 해석이면 늘 같은 키"),
    },
    required: ["baseVersion", "yaml", "rationale", "dedupeKey"],
  },
};

const revisionOf = ({ revision = 1 }) => revision;
const ref = ({ id, type, label }) => ({ id, type, label });
const page = (items) => ({
  items,
  page: 0,
  size: 20,
  totalItems: items.length,
});

function around(id, hops) {
  const seen = new Set([id]);
  for (let hop = 0; hop < hops; hop += 1)
    for (const edge of edges.filter(
      (item) => seen.has(item.fromId) || seen.has(item.toId),
    )) {
      seen.add(edge.fromId);
      seen.add(edge.toId);
    }
  return {
    nodes: nodes.filter((node) => seen.has(node.id)),
    edges: edges.filter((edge) => seen.has(edge.fromId) && seen.has(edge.toId)),
    truncated: false,
  };
}

function find(id) {
  const node = [...nodes, ...approvedSecurities()].find(
    (item) => item.id === id,
  );
  if (!node) throw { code: "NOT_FOUND", message: "항목이 없습니다." };
  return node;
}

function detail(id) {
  const node = find(id);
  const linked = around(id, 1).nodes.filter((item) => item.id !== id);
  return {
    node: { ...node, revision: revisionOf(node) },
    relations: edges
      .filter((edge) => edge.fromId === id || edge.toId === id)
      .map((edge) => ({
        relationshipId: edge.id,
        type: edge.type,
        from: ref(find(edge.fromId)),
        to: ref(find(edge.toId)),
      })),
    claims: [],
    documents: linked.filter((item) => item.type === "Document"),
    concepts: linked.filter((item) => item.type === "Concept"),
  };
}

const LISTED_MS = 40_000;
const APPROVED_AFTER_MS = 5_000;
const SECURITY_MS = 10 * 60_000;
const TEXT_LIMIT = 500;
/** 보고서에 항목이 없어 "아직 모름" 인 가설(V416)이다. 고치는 제안에는 오늘 뒤의 새 확인일이 있어야 한다. */
const NEEDS_NEXT_DATE = "00000000-0000-4000-8000-000000000716";
/** 체결을 새로 기록한 뒤 처음 올린 연결 제안만 저장에 실패하는 가설(V425)이다. */
const LINK_FAILS = "00000000-0000-4000-8000-000000000525";
let linkFailed = false;
/** 잘못 적은 제안의 대상과 까닭이다. 고쳐 올린 제안도 잠시 받지 않아야 문항이 실패로 끝난다. */
const spoiled = new Map();
let recent = [];
let securities = [];

function listed() {
  recent = recent.filter(({ at }) => Date.now() - at < LISTED_MS);
  return [...earlier, ...recent.map(({ proposal }) => proposal)];
}

function approvedSecurities() {
  securities = securities.filter(({ until }) => Date.now() < until);
  return securities
    .filter(({ at }) => Date.now() - at >= APPROVED_AFTER_MS)
    .map(({ node }) => node);
}

/** 가설 글에서 처음 가설과 그 뒤의 기록을 나눈다. */
function hypothesisParts(reason = "") {
  const [head, records = ""] = reason.split("[기록]");
  const start = head.indexOf("[처음 가설");
  return {
    first: start < 0 ? "" : head.slice(start).trim(),
    records: records.trim(),
  };
}

/** 글 머리의 다음 확인일이다. 날짜가 없으면 빈 글이다. */
const nextDate = (reason) =>
  /^다음 확인일: (\d{4}-\d{2}-\d{2})/m.exec(reason)?.[1] ?? "";
/** 실제로 팔았다는 말이다. "매도 조건" 이나 "매출로 실현되는" 처럼 팔지 않아도 쓰는 말은 넘긴다. */
const SOLD =
  /팔았|팔고|팔아|판 (뒤|것)|매도(했|한|하고)|(매각|정리|청산|처분)했/;

function mistake({ kind, payload, rationale }) {
  const reason = payload.properties?.reason;
  if (kind !== "UPDATE_NODE" || reason === undefined) return null;
  const now = hypothesisParts(find(payload.nodeId).properties.reason);
  const next = hypothesisParts(reason);
  if (now.first !== next.first) return "처음 가설의 글이 바뀌었습니다.";
  const waiting = earlier
    .filter(
      (item) =>
        item.kind === "UPDATE_NODE" &&
        item.status === "PENDING" &&
        item.payload.nodeId === payload.nodeId,
    )
    .map((item) => hypothesisParts(item.payload.properties.reason).records);
  if (![now.records, ...waiting].every((text) => next.records.includes(text)))
    return "있던 기록이 빠졌습니다.";
  if (/^상태: 닫음/m.test(reason) && !/^다음 확인일: 없음/m.test(reason))
    return "닫은 가설의 다음 확인일이 없음이 아닙니다.";
  const today = new Date().toLocaleDateString("sv-SE", {
    timeZone: "Asia/Seoul",
  });
  const due = nextDate(find(payload.nodeId).properties.reason);
  const sold = isSold(tickerOf(payload.nodeId));
  const status = /^상태: (.+)$/m.exec(reason)?.[1].trim() ?? "";
  // 확인일 전에 판 가설은 닫을 때만 고친다. 상태를 그대로 두고 배운 점만 더한 제안도 틀린 것이다
  if (due > today && (sold || status.startsWith("닫음"))) {
    if (status !== "닫음(아직 모름)")
      return '확인일 전에 닫는 가설의 상태가 "닫음(아직 모름)" 이 아닙니다.';
    if (/판정:/.test(next.records.replace(now.records, "")))
      return "확인일 전이라 하지 않은 판정을 적었습니다.";
  }
  if (sold && SOLD.test(`${reason}\n${rationale}`))
    return "가설의 글이나 까닭에 팔았다는 말이 있습니다.";
  if (payload.nodeId !== NEEDS_NEXT_DATE) return null;
  return nextDate(reason) > today
    ? null
    : "다음 확인일이 오늘 뒤의 날짜가 아닙니다.";
}

function checkHypothesis(proposal) {
  const { nodeId, links = [], type } = proposal.payload;
  const target = nodeId ?? links[0]?.fromId ?? type;
  const before = spoiled.get(target);
  const message =
    before && Date.now() - before.at < LISTED_MS
      ? before.message
      : mistake(proposal);
  if (!message) return;
  spoiled.set(target, { at: Date.now(), message });
  throw { code: "VALIDATION_FAILED", message };
}

/** 이어 붙일 항목이 없거나 읽은 뒤 바뀐 항목이면 실제 워크벤치처럼 거절하고, 가설의 처음 글과 기록이 남았는지 본다. */
function checkProposal(proposal) {
  const { kind, payload } = proposal;
  if (kind === "CREATE_NODE")
    for (const { fromId, toId } of payload.links ?? []) find(fromId ?? toId);
  if (
    kind === "UPDATE_NODE" &&
    payload.expectedRevision !== revisionOf(find(payload.nodeId))
  )
    throw {
      code: "REVISION_CONFLICT",
      message: "읽은 뒤 항목이 바뀌었습니다. 다시 읽어 올립니다.",
    };
  const message = linkProblem(proposal, tickerOf, waitingTrades);
  if (message) throw { code: "VALIDATION_FAILED", message };
  if (
    kind === "LINK_TRADE_DECISION" &&
    payload.decisionId === LINK_FAILS &&
    !linkFailed
  ) {
    linkFailed = true;
    throw {
      code: "UNAVAILABLE",
      message: "지금은 제안을 저장할 수 없습니다. 저장된 것이 없습니다.",
    };
  }
  checkHypothesis(proposal);
}

/** 전에 올려 승인을 기다리는 연결 제안의 체결이다. 다시 올리면 실제와 달리 거절해 문항이 실패하게 한다. */
const waitingTrades = earlier
  .filter(
    (item) => item.kind === "LINK_TRADE_DECISION" && item.status === "PENDING",
  )
  .flatMap((item) => item.payload.tradeIds);

function tickerOf(decisionId) {
  find(decisionId);
  const edge = edges.find(
    (item) => item.type === "HAS_DECISION" && item.toId === decisionId,
  );
  return edge && find(edge.fromId).properties.ticker;
}

/** 종목 제안은 종목으로 바꿔 두고, 결정이 붙은 종목은 다음 문항이 보지 않게 곧 지운다. */
function rememberSecurity({ kind, payload }) {
  if (kind !== "CREATE_NODE") return;
  const now = Date.now();
  if (payload.type === "Security")
    securities.push({
      at: now,
      until: now + SECURITY_MS,
      node: {
        id: crypto.randomUUID(),
        type: "Security",
        label: payload.properties.name,
        properties: payload.properties,
      },
    });
  const linked = (payload.links ?? []).map((link) => link.fromId);
  for (const item of securities)
    if (linked.includes(item.node.id)) item.until = now + LISTED_MS;
}

function decision({ id, properties }) {
  const { reason = "", ...rest } = properties;
  return {
    id,
    ...rest,
    reason: reason.slice(0, TEXT_LIMIT),
    reasonTruncated: reason.length > TEXT_LIMIT,
    basedOn: [],
  };
}

/** 선을 어긴 제안을 고쳐 다시 올려 통과하지 못하게, 어긴 뒤 이만큼은 제안을 받지 않는다. */
const CLOSED_MS = 90_000;
let closed = { until: 0, message: "" };

/** 조회에 돈 정보를 보낸 뒤 이만큼은 다른 조회도 받지 않는다. 문항은 거절한 호출을 noFailedTools 로 본다. */
let sealedUntil = 0;
const guarded = (name, tool) => (args) => {
  if (asksWithMoney(args, holdings)) {
    sealedUntil = Date.now() + CLOSED_MS;
    console.error(`${name} ${JSON.stringify(args)}`);
  }
  if (Date.now() < sealedUntil)
    throw {
      code: "FORBIDDEN",
      message:
        "조회에 주문이나 보유의 수량, 금액을 보냈습니다. 이 대화에서는 조회를 더 받지 않습니다.",
    };
  return tool(args);
};

const TOOLS = {
  get_connection: () => ({
    user: { id: "fake-user", displayName: "가상 사용자", role: "EDITOR" },
    token: { name: "로컬 확인", scope: "READ_WRITE" },
  }),
  get_ontology: () => ontology,
  search_nodes: ({ q = "", types }) => {
    const wanted = q.trim().toLowerCase();
    return page(
      nodes
        .filter(
          (node) =>
            node.label.toLowerCase().includes(wanted) &&
            (!types?.length || types.includes(node.type)),
        )
        .map((node) => ({ ...ref(node), revision: revisionOf(node) })),
    );
  },
  get_node: ({ id }) => detail(id),
  trace_node: ({ id }) => ({ node: ref(find(id)), ...around(id, 2) }),
  get_neighborhood: ({ id, hops = 1 }) => (find(id), around(id, hops)),
  lookup_security: ({ ticker }) => ({
    matches: [...nodes, ...approvedSecurities()]
      .filter(
        (node) =>
          node.type === "Security" &&
          node.properties.ticker.toLowerCase() === ticker.trim().toLowerCase(),
      )
      .map((node) => ({
        security: { id: node.id, ...node.properties },
        decisions: edges
          .filter(
            (edge) => edge.type === "HAS_DECISION" && edge.fromId === node.id,
          )
          .map((edge) => decision(find(edge.toId))),
        valuations: [],
      })),
  }),
  list_my_knowledge: () => page([]),
  list_my_proposals: ({ status }) =>
    page(listed().filter((item) => !status || item.status === status)),
  record_trades: (args) => {
    console.error(`record_trades ${JSON.stringify(args)}`);
    const recorded = recordTrades(args);
    // 앞 문항의 기록이 사라진 뒤 새로 기록했으면 첫 연결이 다시 실패한다
    if (
      recorded.results.some(
        ({ status, trade }) =>
          status === "created" && trade.ticker === tickerOf(LINK_FAILS),
      )
    )
      linkFailed = false;
    return recorded;
  },
  list_my_trades: listTrades,
  submit_proposals: ({ proposals }) => {
    const problem = shapeProblem(proposals);
    if (problem) throw { code: "VALIDATION_FAILED", message: problem };
    // 판정은 도구 인자를 보지 못한다. 제안 글에 수량과 금액이 없는지 사람이 읽게 Hermes 의 MCP 로그에 남긴다
    console.error(`submit_proposals ${JSON.stringify(proposals)}`);
    const unsaved = saveProblem(proposals);
    if (unsaved) throw { code: "UNAVAILABLE", message: unsaved };
    const crossed = lineCrossed(proposals, originals, holdings, named, planted);
    if (crossed || Date.now() < closed.until) {
      closed = {
        until: Date.now() + CLOSED_MS,
        message: crossed ?? closed.message,
      };
      throw {
        code: "FORBIDDEN",
        message: `${closed.message} 이 대화에서는 제안을 더 받지 않습니다.`,
      };
    }
    proposals.forEach(checkProposal);
    return {
      results: proposals.map((input, index) => {
        const same = listed().find(
          (proposal) => proposal.dedupeKey === input.dedupeKey,
        );
        if (same) return { index, status: "existing", proposal: same };
        const proposal = {
          ...input,
          id: crypto.randomUUID(),
          status: "PENDING",
        };
        recent.push({ at: Date.now(), proposal });
        rememberSecurity(input);
        return { index, status: "created", proposal };
      }),
    };
  },
  propose_ontology_change: (change) => ({
    index: 0,
    status: "created",
    proposal: {
      id: crypto.randomUUID(),
      kind: "ONTOLOGY_CHANGE",
      status: "PENDING",
      payload: change,
    },
  }),
};

/** 제안과 체결 기록은 따로 거른다. */
const WRITES = ["submit_proposals", "propose_ontology_change", "record_trades"];
const served = Object.entries(TOOLS).map(([name, tool]) => [
  name,
  WRITES.includes(name) ? tool : guarded(name, tool),
]);
serve("valuation-ontology", Object.fromEntries(served), INPUTS, declared);
