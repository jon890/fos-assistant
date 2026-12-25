// 로컬 확인용 가짜 금융 워크벤치다. 실제 워크벤치와 증권 계좌에 연결하지 않고 data.json 의 지어낸 자료만 답한다.
// 제안과 체결은 저장하지 않는다. 방금 올린 것은 다시 조회하면 보이고, 문항끼리 서로의 제안을 보지 않게 잠시 뒤 목록에서 사라진다.
// 같은 대화의 재조회와 다음 문항의 조회는 시간만으로 구분되지 않아, 제안을 올리는 문항은 묶음에서 이웃하게 두지 않는다(fake-workbench.test.ts).
// 도구의 정책과 설명은 assistant.json(hermes/plugins/dashboard-profile-api/tests/fixtures/valuation-ontology 의 사본)이 갖는다.
import { readFileSync, readdirSync } from "node:fs";
import { serve } from "../stdio.js";
import { lineCrossed, saveProblem, shapeProblem } from "./proposals.js";

const read = (name) =>
  JSON.parse(readFileSync(new URL(name, import.meta.url), "utf-8"));
const { nodes, edges, ontology, holdings, named, planted } =
  read("./data.json");
const declared = read("./assistant.json").tools;
// 설치할 때 함께 넣는 지어낸 공부방 글이다. 제안이 원문을 옮겼는지 볼 때 쓴다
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
  record_trades: {
    properties: { trades: { type: "array", items: { type: "object" } } },
    required: ["trades"],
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
  const node = nodes.find((item) => item.id === id);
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
let recent = [];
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
  lookup_security: () => ({ matches: [] }),
  list_my_knowledge: () => page([]),
  list_my_proposals: () => {
    recent = recent.filter(({ at }) => Date.now() - at < LISTED_MS);
    return page(recent.map(({ proposal }) => proposal));
  },
  submit_proposals: ({ proposals }) => {
    const problem = shapeProblem(proposals);
    if (problem) throw { code: "VALIDATION_FAILED", message: problem };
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
    const created = proposals.map((proposal) => ({
      ...proposal,
      id: crypto.randomUUID(),
      status: "PENDING",
    }));
    recent.push(...created.map((proposal) => ({ at: Date.now(), proposal })));
    return {
      results: created.map((proposal, index) => ({
        index,
        status: "created",
        proposal,
      })),
    };
  },
  record_trades: ({ trades = [] }) => ({
    results: trades.map((trade, index) => ({
      index,
      status: "created",
      trade: { ...trade, id: crypto.randomUUID() },
    })),
  }),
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
