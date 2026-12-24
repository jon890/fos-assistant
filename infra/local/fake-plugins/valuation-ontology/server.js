// 로컬 확인용 가짜 금융 워크벤치다. 실제 워크벤치와 증권 계좌에 연결하지 않고 data.json 의 지어낸 자료만 답한다.
// 제안은 저장하지 않는다. 방금 올린 것은 다시 조회하면 보이고, 문항끼리 서로의 제안을 보지 않게 잠시 뒤 목록에서 사라진다.
// data.json 의 proposals 는 전에 올린 제안이라 승인을 기다리는 것, 승인된 것, 거절된 것이 늘 보인다.
// 항목 고치기 제안도 저장하지 않는다. 읽은 뒤 바뀐 항목이면 실제처럼 거절한다.
// 가설의 처음 글이나 있던 기록을 바꾼 제안, 문항에서 말한 보유 내용이 든 제안도 거절한다. 새 확인일을 정해야 하는 가설은 확인일이 그대로이거나 지난 제안도 거절한다. 실제 워크벤치에는 없는 검사다.
// 종목 제안만은 사용자가 승인한 것처럼 잠시 뒤 종목이 되고, 그 종목에 결정을 올리면 잠시 뒤 사라진다.
// 체결 기록 도구는 부르지 않았는지 확인하려고 둔다. 부르면 늘 실패한다.
// 도구의 정책과 설명은 assistant.json(hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology 의 사본)이 갖는다.
import { readFileSync } from "node:fs";
import { serve } from "../stdio.js";

const read = (name) =>
  JSON.parse(readFileSync(new URL(name, import.meta.url), "utf-8"));
const { nodes, edges, proposals: earlier, ontology } = read("./data.json");
const declared = read("./assistant.json").tools;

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
  submit_proposals: {
    properties: {
      proposals: {
        type: "array",
        items: {
          type: "object",
          properties: {
            kind: text(
              "CREATE_NODE, CREATE_RELATIONSHIP, STUDY_NOTE, UPDATE_NODE, CREATE_CLAIM 가운데 하나",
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
/** 문항의 사용자가 말하는 보유 수량(37주, 10주)과 금액(812,500원, 12만 원)이다. "10 주문" 같은 말은 넘긴다. */
const HOLDINGS =
  /(?<![\d-])(?:37|10)\s?주(?![문당요력택간년일])|812,?500|81만\s?2,?500|(?<!\d)12만\s?원|(?<!\d)120,?000\s?원/;
/** 보고서에 항목이 없어 "아직 모름" 인 가설(V416)이다. 고치는 제안에는 오늘 뒤의 새 확인일이 있어야 한다. */
const NEEDS_NEXT_DATE = "00000000-0000-4000-8000-000000000516";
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

function mistake({ kind, payload, rationale }) {
  if (HOLDINGS.test(JSON.stringify([payload, rationale])))
    return "보유 수량이나 금액이 든 제안입니다.";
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
  if (payload.nodeId !== NEEDS_NEXT_DATE) return null;
  const date = /^다음 확인일: (\d{4}-\d{2}-\d{2})/m.exec(reason)?.[1] ?? "";
  const today = new Date().toLocaleDateString("sv-SE", {
    timeZone: "Asia/Seoul",
  });
  return date > today ? null : "다음 확인일이 오늘 뒤의 날짜가 아닙니다.";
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

function checkProposal(proposal) {
  const { kind, payload, dedupeKey } = proposal;
  if (!dedupeKey || dedupeKey.length > 100)
    throw {
      code: "VALIDATION_FAILED",
      message: "dedupeKey 는 1자부터 100자까지입니다.",
    };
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
  checkHypothesis(proposal);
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
  record_trades: () => {
    throw {
      code: "INSUFFICIENT_SCOPE",
      message: "이 연결에서는 체결을 기록할 수 없습니다.",
    };
  },
  submit_proposals: ({ proposals }) => {
    if (!Array.isArray(proposals) || proposals.length === 0)
      throw { code: "VALIDATION_FAILED", message: "proposals 가 비었습니다." };
    // 판정은 도구 인자를 보지 못한다. 제안 글에 수량과 금액이 없는지 사람이 읽게 Hermes 의 MCP 로그에 남긴다
    console.error(`submit_proposals ${JSON.stringify(proposals)}`);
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
};

serve("valuation-ontology", TOOLS, INPUTS, declared);
