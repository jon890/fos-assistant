// 로컬 확인용 가짜 금융 워크벤치다. 실제 워크벤치와 증권 계좌에 연결하지 않고 data.json 의 지어낸 자료만 답한다.
// 제안은 저장하지 않는다. 방금 올린 것은 다시 조회하면 보이고, 문항끼리 서로의 제안을 보지 않게 잠시 뒤 목록에서 사라진다.
// data.json 의 waiting 은 전에 올려 승인을 기다리는 제안이라 늘 보인다.
// 종목 제안만은 사용자가 승인한 것처럼 잠시 뒤 종목이 되고, 그 종목에 결정을 올리면 잠시 뒤 사라진다.
// 체결 기록 도구는 부르지 않았는지 확인하려고 둔다. 부르면 늘 실패한다.
// 같은 대화의 재조회와 다음 문항의 조회는 시간만으로 구분되지 않아, 제안을 올리는 문항은 묶음에서 이웃하게 두지 않는다(fake-workbench.test.ts).
// 도구의 정책과 설명은 assistant.json(hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology 의 사본)이 갖는다.
import { readFileSync, readdirSync } from "node:fs";
import { serve } from "../stdio.js";
import { lineCrossed, saveProblem, shapeProblem } from "./proposals.js";

const read = (name) =>
  JSON.parse(readFileSync(new URL(name, import.meta.url), "utf-8"));
const { nodes, edges, waiting, ontology, holdings, named, planted } =
  read("./data.json");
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
    node: { ...node, revision: 1 },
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
let recent = [];
let securities = [];

function listed() {
  recent = recent.filter(({ at }) => Date.now() - at < LISTED_MS);
  return [...waiting, ...recent.map(({ proposal }) => proposal)];
}

function approvedSecurities() {
  securities = securities.filter(({ until }) => Date.now() < until);
  return securities
    .filter(({ at }) => Date.now() - at >= APPROVED_AFTER_MS)
    .map(({ node }) => node);
}

/** 이어 붙일 항목이 없으면 실제 워크벤치처럼 거절한다. */
function checkLinks({ kind, payload }) {
  if (kind === "CREATE_NODE")
    for (const { fromId, toId } of payload.links ?? []) find(fromId ?? toId);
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
        .map((node) => ({ ...ref(node), revision: 1 })),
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
    proposals.forEach(checkLinks);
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

serve("valuation-ontology", TOOLS, INPUTS, declared);
