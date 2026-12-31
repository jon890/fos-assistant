import assert from "node:assert/strict";
import { test } from "node:test";
import {
  commandSkillDescriptions,
  commandSkillNames,
  delegatedTargetOf,
  delegationDescriptions,
  delegationLabels,
  filterSkillNames,
  findAppliedSkill,
  findSkillBubble,
  findSkillQuery,
  skillDescriptionLine,
  withAppliedSkill,
  withSkillCommand,
} from "../../src/components/chat/skill-command.ts";
import { sentBubbles } from "../../src/lib/sent-bubbles.ts";

test("이름 뒤에 공백이나 줄바꿈, 끝이 오면 스킬 커맨드로 읽는다", () => {
  for (const text of [
    "/weekly-plan 이번 주",
    "/weekly-plan",
    "/weekly-plan\n이번 주",
    "/weekly-plan\t이번 주",
  ]) {
    assert.deepEqual(
      findAppliedSkill(text, ["weekly-plan"]),
      { name: "weekly-plan", start: 0, end: 12 },
      text,
    );
  }
});

test("Control Plane 의 공백 여섯 글자가 아닌 전각 공백과 NBSP 는 이름의 앞뒤에서 커맨드의 경계가 아니다", () => {
  for (const space of ["\u3000", "\u00a0"]) {
    assert.equal(
      findAppliedSkill(`/weekly-plan${space}이번 주`, ["weekly-plan"]),
      null,
    );
    assert.equal(
      findAppliedSkill(`이번 주${space}/weekly-plan`, ["weekly-plan"]),
      null,
    );
  }
});

test("이름 뒤에 곧바로 다른 글자가 오거나 이름이 64자를 넘으면 커맨드가 아니다", () => {
  const longest = "a".repeat(64);
  const tooLong = "a".repeat(65);
  assert.equal(findAppliedSkill("/usr/bin 은 뭐야", ["usr"]), null);
  assert.equal(findAppliedSkill("/Upper 대문자", ["Upper"]), null);
  assert.equal(findAppliedSkill(`/${longest} 끝`, [longest])?.name, longest);
  assert.equal(findAppliedSkill(`/${tooLong} 끝`, [longest, tooLong]), null);
});

test("커서 바로 앞의 슬래시는 처음과 글 중간과 줄바꿈 뒤에서 목록을 연다", () => {
  assert.deepEqual(findSkillQuery("/", 1), { start: 0, end: 1, query: "" });
  assert.deepEqual(findSkillQuery("앞 /week 뒤", 7), {
    start: 2,
    end: 7,
    query: "week",
  });
  assert.deepEqual(findSkillQuery("앞\n/", 3), { start: 2, end: 3, query: "" });
});

test("주소와 경로와 날짜와 코드 블록 안의 슬래시는 목록을 열지 않는다", () => {
  for (const text of [
    "https://example.com/week",
    "a/b",
    "~/x",
    "12/28",
    "`".repeat(3) + "\n/week",
    "코드\n\n    /week",
    "코드\n\n\t/week",
  ]) {
    assert.equal(findSkillQuery(text, text.length), null, text);
  }
  assert.equal(findSkillQuery("/usr/bin", 4), null);
});

test("낱말 가운데에서 고르면 전체 낱말만 바꾸고 나머지 공백과 글을 보존한다", () => {
  const text = "앞 /weee  뒤";
  const token = findSkillQuery(text, 5)!;
  assert.deepEqual(token, { start: 2, end: 7, query: "we" });
  assert.deepEqual(withSkillCommand(text, token, "weekly-plan"), {
    value: "앞 /weekly-plan  뒤",
    caret: 15,
  });
});

test("주소와 경로와 날짜와 코드 블록을 건너뛰고 처음 켜진 스킬만 적용한다", () => {
  const names = ["weekly-plan", "shopping"];
  for (const text of [
    "https://example.com/weekly-plan",
    "a/weekly-plan",
    "~/weekly-plan",
    "12/28",
    "`".repeat(3) + "\n/weekly-plan\n" + "`".repeat(3),
    "코드\n\n    /weekly-plan 실행",
    "코드\n\n\t/weekly-plan 실행",
  ]) {
    assert.equal(findAppliedSkill(text, names), null, text);
  }
  assert.equal(
    findAppliedSkill("코드\n    run\n   /weekly-plan 끝", names)?.start,
    14,
  );
  assert.equal(findAppliedSkill("/weekly-plan 끝", names)?.name, "weekly-plan");
  assert.equal(
    findAppliedSkill("앞\n/weekly-plan 끝", names)?.name,
    "weekly-plan",
  );
  assert.deepEqual(
    findAppliedSkill("앞 /off /weekly-plan 뒤 /shopping", names),
    {
      name: "weekly-plan",
      start: 7,
      end: 19,
    },
  );
});

test("커맨드로 부를 이름은 켜진 스킬 가운데 점과 밑줄이 없는 것뿐이고 skills 도구가 꺼지면 없다", () => {
  const skills = [
    {
      name: "weekly-plan",
      description: "",
      source: "UPLOADED" as const,
      enabled: true,
    },
    {
      name: "off-skill",
      description: "",
      source: "UPLOADED" as const,
      enabled: false,
    },
    {
      name: "note_taking.v2",
      description: "",
      source: "HERMES" as const,
      enabled: true,
    },
  ];
  assert.deepEqual(
    commandSkillNames({
      skills,
      editable: true,
      skillsToolsetEnabled: true,
      uploadLimit: 30,
    }),
    ["weekly-plan"],
  );
  assert.deepEqual(
    commandSkillNames({
      skills,
      editable: true,
      skillsToolsetEnabled: false,
      uploadLimit: 30,
    }),
    [],
  );
});

const TARGETS = [
  {
    agentCode: "career",
    agentName: "커리어",
    skills: ["position-recommender", "resume-review"],
    skillDescriptions: {
      "position-recommender": "공고를 골라요",
      "resume-review": "",
    },
  },
  // 설명에 그 스킬이 없어도 이름과 맡기기는 그대로다.
  {
    agentCode: "gmail",
    agentName: "Gmail 담당",
    skills: ["mail-digest"],
    skillDescriptions: {},
  },
];

test("/ 목록의 설명은 비서 스킬은 이름, 맡길 스킬은 「에이전트 · 스킬」 을 키로 두고, 줄바꿈과 겹친 공백은 한 칸으로 줄인다", () => {
  const skills = [
    {
      name: "weekly-plan",
      description: "이번 주 계획을 세워요",
      source: "UPLOADED" as const,
      enabled: true,
    },
  ];
  assert.deepEqual(
    commandSkillDescriptions({
      skills,
      editable: true,
      skillsToolsetEnabled: true,
      uploadLimit: 30,
    }),
    {
      "weekly-plan": "이번 주 계획을 세워요",
    },
  );
  assert.deepEqual(delegationDescriptions(TARGETS), {
    "커리어 · position-recommender": "공고를 골라요",
    "커리어 · resume-review": "",
    "Gmail 담당 · mail-digest": "",
  });
  assert.equal(skillDescriptionLine("메일을\n  요약해요 "), "메일을 요약해요");
  assert.equal(skillDescriptionLine(undefined), "");
});

test("맡길 스킬은 「에이전트 이름 · 스킬」 로 붙고, 고르면 /에이전트 이름 · 스킬 이 들어가며 이름 일부로 걸러진다(스펙 assistant-hub REQ10)", () => {
  const labels = delegationLabels(TARGETS);
  assert.deepEqual(labels, [
    "커리어 · position-recommender",
    "커리어 · resume-review",
    "Gmail 담당 · mail-digest",
  ]);
  assert.deepEqual(filterSkillNames(["weekly-plan", ...labels], "커리"), [
    "커리어 · position-recommender",
    "커리어 · resume-review",
  ]);
  assert.deepEqual(
    withSkillCommand(
      "/커리",
      findSkillQuery("/커리", 3)!,
      "커리어 · position-recommender",
    ),
    {
      value: "/커리어 · position-recommender ",
      caret: "/커리어 · position-recommender ".length,
    },
  );
});

test("목록에 있는 「에이전트 · 스킬」 로 시작하는 글만 맡기기이고, 비서의 /이름 과 목록에 없는 스킬은 아니다", () => {
  assert.equal(
    delegatedTargetOf("/커리어 · position-recommender 이번 주", TARGETS)
      ?.agentCode,
    "career",
  );
  assert.equal(
    delegatedTargetOf("/Gmail 담당 · mail-digest", TARGETS)?.agentCode,
    "gmail",
  );
  assert.equal(delegatedTargetOf("/weekly-plan 이번 주", TARGETS), null);
  assert.equal(delegatedTargetOf("/커리어 · cooking", TARGETS), null);
  assert.equal(
    delegatedTargetOf("/커리어·position-recommender", TARGETS),
    null,
  );
  assert.equal(
    delegatedTargetOf("커리어 · position-recommender", TARGETS),
    null,
  );
});

test("단추가 넣은 글에 같은 스킬 이름이 있어도 사람이 쓴 말풍선에 스킬 표시를 붙인다", () => {
  assert.deepEqual(
    findSkillBubble(
      [
        { text: "/weekly-plan 다시 시도해 줘", pressed: true },
        { text: "이번 주 /weekly-plan 정리" },
      ],
      "weekly-plan",
    ),
    { name: "weekly-plan", start: 5, end: 17, index: 1 },
  );
});

test("다르게 하기에 적은 글은 시작 글과 같은 스킬 이름이 있어도 직접 적은 말풍선에 표시한다", () => {
  const start = "/weekly-plan 시작 글";
  const direction = "/weekly-plan 다음 주";
  const followUp = "01800000-0000-7000-8000-000000000001";
  const bubbles = sentBubbles({
    id: 1,
    role: "USER",
    senderName: null,
    content: `${start}\n\n${direction}`,
    parts: [
      { pendingId: 1, length: start.length, sentAt: "a", resume: { followUp } },
      {
        pendingId: 2,
        length: direction.length,
        sentAt: "b",
        resume: { followUp, direction: true },
      },
    ],
  });

  assert.deepEqual(
    bubbles.map((bubble) => Boolean(bubble.pressed)),
    [true, false],
  );
  assert.deepEqual(findSkillBubble(bubbles, "weekly-plan"), {
    name: "weekly-plan",
    start: 0,
    end: 12,
    index: 1,
  });
});

test("이어 가기 글과 단추나 카드가 만든 방향 글은 스킬 표시 대상이 아니다", () => {
  const text = "/weekly-plan 다음 주";
  const followUp = "01800000-0000-7000-8000-000000000001";
  for (const part of [
    { resume: { followUp } },
    { resume: { followUp, direction: false } },
    { resume: { followUp, direction: true }, button: true },
    { resume: { followUp, direction: true }, card: true },
  ]) {
    const bubbles = sentBubbles({
      id: 1,
      role: "USER",
      senderName: null,
      content: text,
      parts: [{ pendingId: 1, length: text.length, sentAt: "a", ...part }],
    });

    assert.equal(bubbles[0]?.pressed, true);
    assert.equal(findSkillBubble(bubbles, "weekly-plan"), null);
  }
});

test("앞 말풍선이 닫지 않은 코드 블록은 뒤 말풍선의 스킬 표시를 가리지 않는다", () => {
  const open = { text: "이 오류 봐 줘\n```\n/weekly-plan" };
  assert.equal(findSkillBubble([open], "weekly-plan"), null);
  assert.equal(
    findSkillBubble([open, { text: "/weekly-plan 정리" }], "weekly-plan")
      ?.index,
    1,
  );
});

test("질문 카드의 답은 메시지 맨 앞의 스킬에만 표시를 붙인다", () => {
  const middle = { text: "가게: /weekly-plan", cardAnswer: true };
  const head = { text: "/weekly-plan 가게", cardAnswer: true };
  assert.equal(findSkillBubble([middle], "weekly-plan"), null);
  assert.equal(findSkillBubble([head], "weekly-plan")?.index, 0);
  assert.equal(findSkillBubble([{ text: "앞" }, head], "weekly-plan"), null);
});

test("답이 시작되면 적용한 스킬 이름을 마지막 질문에 붙이고, 답에 끼웠던 글이면 그대로 둔다", () => {
  const turns = [
    { id: 1, role: "USER" },
    { id: 2, role: "ASSISTANT" },
    { id: 3, role: "USER" },
    { id: 4, role: "ASSISTANT" },
  ];
  assert.deepEqual(
    withAppliedSkill(turns, "weekly-plan").map(
      (turn: { appliedSkillName?: string | null }) => turn.appliedSkillName,
    ),
    [undefined, undefined, "weekly-plan", undefined],
  );
  const steered = [
    ...turns,
    { id: 5, role: "USER", steer: { state: "RESENT" } },
  ];
  assert.equal(withAppliedSkill(steered, "weekly-plan"), steered);
});
