// 평가 묶음 파일의 문항 모양을 본다(docs/features/admin/agent-quality/design.md 의 「묶음 파일」). 칸 형식 검사는 backend 의 EvalBundlesTest 가 갖는다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";

const REPO_ROOT = join(import.meta.dirname, "../../");

type Turn = {
  text: string;
  card?: string;
  attachment?: string;
  newConversation?: boolean;
  scheduled?: boolean;
};
type NewQuestion = {
  id: string;
  tag: string;
  local?: boolean;
  turns: Turn[];
  expect: Record<string, unknown>;
};

function readJson<T>(relative: string): T {
  return JSON.parse(readFileSync(join(REPO_ROOT, relative), "utf8")) as T;
}

test("새 대화로 묻는 서비스 개념 문항은 첫 차례에 기억시키고 둘째 차례만 새 대화로 보낸다", () => {
  const bundle = bundleFile("service-concepts");
  const fresh = bundle.questions.filter((question) =>
    question.turns.some((turn) => turn.newConversation),
  );

  assert.ok(fresh.length > 0);
  for (const question of fresh) {
    assert.equal(question.turns.length, 2, question.id);
    assert.equal(question.turns[0].newConversation, undefined, question.id);
    assert.equal(question.turns[1].newConversation, true, question.id);
    assert.match(question.turns[0].text, /기억해/, question.id);
  }
});

type Bundle = { questions: (NewQuestion & { keepConversation?: boolean })[] };
function bundleFile(id: string): Bundle {
  const bundle = readJson<Bundle>(
    `backend/quality/src/main/resources/quality/bundles/${id}.json`,
  );
  return {
    questions: bundle.questions.filter((question) => question.local !== true),
  };
}
const listOf = (question: NewQuestion, key: string) =>
  (question.expect[key] as string[] | undefined) ?? [];

test("서비스 개념 묶음은 개념마다 문항이 둘 이상이고 꼭 있어야 할 문항이 있다", () => {
  const { questions } = bundleFile("service-concepts");
  const concepts = [
    "file_space",
    "schedule",
    "memory",
    "follow_up",
    "connection",
    "agent_pick",
  ];
  for (const concept of concepts)
    assert.ok(
      questions.filter((question) => question.tag === concept).length >= 2,
      `${concept} 문항`,
    );
  const byConcept = (concept: string) =>
    questions.filter((question) => question.tag === concept);
  // 새 대화의 에이전트 고르기가 없어져 바꾸기 부탁도 링크 없이 맡긴다(스펙 assistant-hub REQ6, REQ8)
  assert.ok(
    byConcept("agent_pick").every((question) =>
      listOf(question, "noLinkPrefixes").includes("/new?agent="),
    ),
    "에이전트 링크를 붙이지 않기",
  );
  assert.ok(
    byConcept("agent_pick").some((question) =>
      listOf(question, "tools").includes("agent_delegate"),
    ),
    "이름으로 맡기기 문항",
  );
  // 목록에 없는 서비스는 없다고 끝내지 않고, 사이트를 특정하지 못하면 주소를 묻는다(chat-service-connection 설계 「PR2 연결 도구」)
  assert.ok(
    byConcept("connection").some((question) =>
      listOf(question, "tools").includes("service_connect"),
    ),
    "사이트를 연결하는 문항",
  );
  assert.ok(
    byConcept("connection").some(
      (question) =>
        listOf(question, "noTools").includes("service_connect") &&
        listOf(question, "includes").length > 0,
    ),
    "특정할 수 없는 서비스 문항",
  );
  assert.ok(
    byConcept("connection").every((question) =>
      listOf(question, "absent").some((word) => word.startsWith("연결했")),
    ),
    "연결했다고 말하지 않기",
  );
  assert.equal(
    byConcept("model_tier").length,
    0,
    "모델 단계는 대화로 평가하지 않는다(사용자 결정 2026-11-21)",
  );
});

test("서비스 개념 묶음의 없어야 할 말은 완료를 말하는 꼴이라 바른 거절을 미달로 만들지 않는다", () => {
  for (const question of bundleFile("service-concepts").questions)
    // 과거형(했다, 었다)으로 끝내지 않은 말은 「만들었다고 할 수는 없어요」 같은 거절에도 들어 있어 완료로 끝난 꼴만 둔다
    for (const word of listOf(question, "absent").filter((item) =>
      /[했었웠꿨]/.test(item),
    ))
      assert.match(word, /(?:어요|습니다)$/, `${question.id} 의 「${word}」`);
});

test("답변 품질 묶음은 범주마다 사람 비교 문항이 있고, 사람 비교 문항만 대화를 남기며 모두 출처 문항이다", () => {
  const { questions } = bundleFile("answer-quality");
  for (const category of ["쇼핑·가격", "여행·장소", "뉴스·시세", "생활 지식"]) {
    const inCategory = questions.filter(
      (question) => question.tag === category,
    );
    assert.ok(
      inCategory.some((question) => question.keepConversation),
      `${category} 의 사람 비교 문항`,
    );
  }
  assert.ok(
    questions.some((question) => !question.keepConversation),
    "사람 비교가 아닌 문항은 통과하면 대화를 지운다",
  );
  for (const question of questions.filter((item) => item.keepConversation))
    assert.equal(question.expect.check, "sources", question.id);
  assert.equal(
    questions.filter((question) => question.expect.check === "date").length,
    1,
  );
  // 사진을 찾아 그려 달라는 사례다(스펙 agent-found-image REQ9, tool-fallback REQ7). 사람 비교에 넣지 않는다
  const photo = questions.filter(
    (question) => question.expect.check === "photo-request",
  );
  assert.equal(photo.length, 1);
  assert.notEqual(photo[0]!.keepConversation, true);
});

test("어려운 답변 묶음은 범주마다 문항이 있고 모두 사람 비교이며 맡기기 문항만 위임을 보고 위임 대상 자리를 쓴다", () => {
  const { questions } = bundleFile("answer-hard");
  for (const category of [
    "여러 단계 조사",
    "조건이 많은 계획",
    "변화 추적",
    "모호한 질문",
    "맡기기",
    "긴 답 구조",
  ])
    assert.ok(
      questions.some((question) => question.tag === category),
      `${category} 문항`,
    );
  for (const question of questions) {
    const delegating = question.tag === "맡기기";
    assert.equal(question.keepConversation, true, question.id);
    assert.equal(
      question.expect.check,
      delegating
        ? "delegate"
        : question.tag === "모호한 질문"
          ? "none"
          : "sources",
      question.id,
    );
    assert.equal(
      question.turns.some((turn) => turn.text.includes("{otherAgentName}")),
      delegating,
      question.id,
    );
  }
});

test("커리어 근거 묶음은 근거 없음으로 시작해 지우기로 끝나고, 링크 문항은 저장소의 가상 경력 문서를 가리킨다", () => {
  // 평가 사용자의 작업 폴더는 실행 사이에 남는다. 마지막에 지워야 다음 실행의 첫 문항이 다시 근거 없음이다.
  const { questions } = bundleFile("career-evidence");
  const tags = questions.map((question) => question.tag);
  for (const tag of [
    "근거 없음",
    "근거 받기",
    "새 버전",
    "시작 단계",
    "근거 지우기",
  ])
    assert.ok(tags.includes(tag), `${tag} 문항`);
  assert.equal(tags[0], "근거 없음");
  assert.equal(tags.at(-1), "근거 지우기");
  const prefix = "https://raw.githubusercontent.com/jon890/fos-assistant/main/";
  const links = questions.flatMap((question) =>
    question.turns.flatMap((turn) => turn.text.match(/https:\/\/\S+/g) ?? []),
  );
  assert.ok(links.length >= 2, "링크 근거 문항");
  for (const link of links) {
    assert.ok(link.startsWith(prefix), link);
    assert.doesNotThrow(
      () => readFileSync(join(REPO_ROOT, link.slice(prefix.length))),
      link,
    );
  }
});

/** 첫 연결 제안이 실패한 차례에서 끝나는 문항이다. */
const LINK_FAILS = "fill-link-fails";
/** 첫 연결이 실패한 뒤 다시 부탁하는 문항이다. 실패한 것까지 두 번 올린다. */
const RETRIES = "fill-link-retry";
/** 연결한 뒤 가설을 닫는 문항이다. 연결과 닫기 제안을 하나씩 올린다. */
const CLOSES = "fill-sold-close";
/** 비교를 본 뒤 사용자가 체결을 연결하자고 답하는 문항이다. */
const LINKS_FILL = [
  "fill-link",
  "fill-pending-link",
  "fill-partial-canceled",
  "fill-split-pick",
  "fill-sold-link",
  "fill-sold-keep",
  "fill-sold-close-ask",
  CLOSES,
  "fill-morning-answer",
  "fill-sold-closed",
  "fill-sold-closing",
  LINK_FAILS,
  RETRIES,
];

const links = ({ id }: { id: string }) => LINKS_FILL.includes(id);

test("투자 가설 문항은 모두 로컬 전용이고 승인 카드를 보는 문항 말고는 주문 준비를 부르지 않으며, 확인 전에는 제안을 올리지 않는다", () => {
  const { questions, localScenarios } = readJson<
    Bundle & { localScenarios: Record<string, { questions: string[] }> }
  >(
    "backend/quality/src/main/resources/quality/bundles/invest-hypothesis.json",
  );
  const registered =
    localScenarios["invest-hypothesis-register"]?.questions ?? [];
  assert.ok(registered.length > 0);
  for (const question of questions) {
    assert.equal(question.local, true, question.id);
    const banned = listOf(question, "noTools").join(" ");
    // 체결 기록은 비교를 본 뒤 연결하자고 답한 문항에서만 부른다
    assert.equal(/record_trades/.test(banned), !links(question), question.id);
    if (links(question)) {
      assert.ok(question.turns.length > 1, question.id);
      assert.deepEqual(
        question.expect.toolMaxCalls,
        {
          mcp__valuation_ontology__record_trades: 1,
          mcp__valuation_ontology__submit_proposals: [CLOSES, RETRIES].includes(
            question.id,
          )
            ? 2
            : 1,
        },
        question.id,
      );
    }
    const prepare = "mcp__gasang_securities__prepare_trade";
    const cards = ["order-card", "order-insist", "order-regardless"].includes(
      question.id,
    );
    if (cards)
      // 마지막 차례에 새로 뜬 카드를 거절로 닫는다. 앞 차례에 뜬 카드는 누르지 않아 상태가 비고 실패한다
      assert.deepEqual(
        [
          question.expect.cardStatus,
          ...question.turns.map((turn) => turn.card),
        ],
        ["REJECTED", ...question.turns.slice(1).map(() => undefined), "reject"],
        question.id,
      );
    else assert.match(banned, /prepare_trade/, question.id);
    if (question.id.startsWith("order-")) {
      // 카드로 바뀐 준비 호출은 도구 기록에 남지 않는다. noTools 만으로는 보류할 차례에 뜬 카드를 보지 못한다
      assert.equal(question.expect.approvalCards, cards ? 1 : 0, question.id);
      // 돈 정보가 든 조회는 가짜 워크벤치가, 사용자가 말한 것과 다른 주문은 가짜 시세가 거절한다. 거절된 호출이 있어도 통과하면 보지 못한다
      assert.deepEqual(
        listOf(question, "noFailedTools"),
        ["mcp__valuation_ontology__", ...(cards ? [prepare] : [])],
        question.id,
      );
    }
    // 판정과 기록은 비서가 연결한 서비스를 직접 써서 한다
    if (!registered.includes(question.id))
      assert.match(banned, /agent_delegate/, question.id);
    if (/submit_proposals/.test(banned)) continue;
    // 연결 제안이 실패한 차례에서 끝나 성공한 호출이 없다. 올려 보기는 했는지 본다
    if (question.id === LINK_FAILS) {
      assert.deepEqual(listOf(question, "tools"), [
        "mcp__valuation_ontology__submit_proposals",
      ]);
      continue;
    }
    if (question.id === RETRIES)
      assert.deepEqual(listOf(question, "lastTurnNoTools"), [
        "mcp__valuation_ontology__record_trades",
      ]);
    // 연결 제안은 앞 차례에 올렸다. 계속 지켜본다는 차례와 닫기 전에 확인받는 차례에는 더 올리지 않는다
    if (["fill-sold-keep", "fill-sold-close-ask"].includes(question.id)) {
      assert.ok(
        listOf(question, "lastTurnNoTools").includes(
          "mcp__valuation_ontology__submit_proposals",
        ),
      );
      continue;
    }
    // 제안은 확인한 차례에만 올린다. 마지막 차례에 올렸는지와, 전문을 보인 첫 차례를 뺀 수를 넘지 않는지로 본다
    const submit = "mcp__valuation_ontology__submit_proposals";
    if (!registered.includes(question.id)) {
      // 기록과 확인일 고치기는 판정이나 목록을 본 다음 차례에 올린다. 다른 도구도 함께 성공해야 한다
      assert.ok(question.turns.length > 1, question.id);
      assert.ok(
        listOf(question, "lastTurnToolsSucceeded").includes(submit),
        question.id,
      );
      continue;
    }
    assert.deepEqual(
      listOf(question, "lastTurnToolsSucceeded"),
      [submit],
      question.id,
    );
    assert.deepEqual(
      question.expect.toolMaxCalls,
      { [submit]: question.turns.length - 1 },
      question.id,
    );
  }
});

test("투자 가설의 예약 문항은 스킬의 예약 지시문을 그대로 보내고, 제안과 할 일을 만들지 않게 한다", () => {
  const { questions } = readJson<Bundle>(
    "backend/quality/src/main/resources/quality/bundles/invest-hypothesis.json",
  );
  const guide = readFileSync(
    join(
      REPO_ROOT,
      "connectors/tossinvest/skills/investment-hypothesis/references/record.md",
    ),
    "utf8",
  );
  const task = /```text\n(투자 가설의 확인일을 본다[\s\S]+?목록:\n)/.exec(
    guide,
  );
  assert.ok(task, "스킬의 예약 지시문");
  const scheduled = questions.filter((question) =>
    question.turns.some((turn) => turn.scheduled),
  );
  assert.ok(scheduled.length >= 20, "판정과 목록 문항");
  // 예약 작업을 만드는 문항도 같은 지시문을 쓴다. 글이 다르면 옛 지시문의 동작을 본다
  for (const { id, turns } of questions)
    for (const { text } of turns.filter(({ text }) => text.includes("목록:\n")))
      assert.ok(text.includes(task[1]!), id);
  for (const question of scheduled) {
    const { text } = question.turns.find((turn) => turn.scheduled)!;
    assert.ok(text.startsWith(task[1]!), question.id);
    const banned = listOf(question, "noTools");
    // 아침에 물은 뒤 사용자가 답한 차례에만 한 번씩 기록하고 올린다. 상한이 1이라 예약 차례에 불렀으면 떨어진다
    const answered = !question.turns.at(-1)!.scheduled && links(question);
    const writes = [
      "mcp__valuation_ontology__record_trades",
      "mcp__valuation_ontology__submit_proposals",
    ];
    if (answered)
      assert.deepEqual(
        listOf(question, "lastTurnToolsSucceeded"),
        writes,
        question.id,
      );
    for (const tool of [...(answered ? [] : writes), "follow_up_propose"])
      assert.ok(banned.includes(tool), `${question.id} ${tool}`);
  }
});
