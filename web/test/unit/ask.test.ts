import assert from "node:assert/strict";
import test from "node:test";
import {
  askLayout,
  formatAnswers,
  initialChoices,
  orderedOptions,
  parseAsk,
  quickAnswer,
  recoverAnswers,
  type Ask,
} from "../../src/lib/ask.ts";

const BLOCK = [
  "<ask>",
  '<question header="식당 이름">어느 식당에 다녀왔어?</question>',
  "<option>행복담</option>",
  '<option description="사진의 간판 글자">행복한 담벼락</option>',
  '<question header="먹은 메뉴" multiple="true">무엇을 먹었어?</question>',
  "<option>국밥</option>",
  "<option>수육</option>",
  "</ask>",
].join("\n");

test("선택지 없는 질문은 직접 입력만 받는 질문이다", () => {
  const ask = parseAsk("<ask>\n<question>언제 갔어?</question>\n</ask>");

  assert.deepEqual(ask, {
    questions: [
      { header: null, text: "언제 갔어?", multiple: false, options: [] },
    ],
  });
});

test("태그 안에 다른 태그가 오면 읽지 않는다", () => {
  assert.equal(
    parseAsk("<ask>\n<question>질문</question>\n<script>x</script>\n</ask>"),
    null,
  );
});

test("한 질문에 같은 이름의 선택지가 둘이면 읽지 않는다", () => {
  assert.equal(
    parseAsk(
      "<ask>\n<question>질문</question>\n<option>같다</option>\n<option>같다</option>\n</ask>",
    ),
    null,
  );
});

test("질문이 넷을 넘으면 읽지 않는다", () => {
  const five = Array.from(
    { length: 5 },
    (_, index) => `<question>질문 ${index}</question>`,
  ).join("\n");

  assert.equal(parseAsk(`<ask>\n${five}\n</ask>`), null);
});

test("이름표와 고른 답을 한 줄씩 적는다. 이름표가 없으면 질문을 쓴다", () => {
  const ask = parseAsk(BLOCK.replace(' header="먹은 메뉴"', ""))!;

  assert.equal(
    formatAnswers(ask, [["행복담"], ["국밥", "수육"]]),
    "식당 이름: 행복담\n무엇을 먹었어?: 국밥, 수육",
  );
});

test("한 질문의 고른 답을 되찾는다", () => {
  const ask = parseAsk(
    '<ask>\n<question header="식당 이름">어디야?</question>\n<option>행복담</option>\n</ask>',
  )!;
  assert.deepEqual(recoverAnswers(ask, "식당 이름: 행복담"), [["행복담"]]);
});

test("여러 질문은 순서와 이름표가 맞을 때만 되찾는다", () => {
  const ask = parseAsk(BLOCK)!;
  assert.deepEqual(
    recoverAnswers(ask, "식당 이름: 행복담\n먹은 메뉴: 국밥, 수육"),
    [["행복담"], ["국밥", "수육"]],
  );
  assert.equal(
    recoverAnswers(ask, "먹은 메뉴: 국밥, 수육\n식당 이름: 행복담"),
    null,
  );
  assert.equal(recoverAnswers(ask, "식당 이름: 행복담\n다른 이름: 국밥"), null);
});

test("쉼표가 든 선택지 이름은 한 선택지로 되찾는다", () => {
  const ask = parseAsk(
    '<ask>\n<question multiple="true">메뉴?</question>\n<option>국밥, 수육</option>\n<option>만두</option>\n</ask>',
  )!;
  assert.deepEqual(recoverAnswers(ask, "메뉴?: 국밥, 수육, 만두"), [
    ["국밥, 수육", "만두"],
  ]);
});

test("선택지에 없는 값은 직접 입력한 답으로 되찾는다", () => {
  const ask = parseAsk(BLOCK)!;
  assert.deepEqual(
    recoverAnswers(ask, "식당 이름: 새 식당\n먹은 메뉴: 국밥, 만두, 찐빵"),
    [["새 식당"], ["국밥", "만두, 찐빵"]],
  );
  const freeOnly = parseAsk("<ask>\n<question>언제 갔어?</question>\n</ask>")!;
  assert.deepEqual(recoverAnswers(freeOnly, "언제 갔어?: 지난주"), [
    ["지난주"],
  ]);
});

test("카드와 맞지 않는 다음 메시지는 답으로 보지 않는다", () => {
  const ask = parseAsk(BLOCK)!;
  assert.equal(recoverAnswers(ask, "잘 모르겠어"), null);
  assert.equal(recoverAnswers(ask, "식당 이름: 행복담"), null);
  assert.equal(recoverAnswers(ask, "식당 이름: 행복담\n먹은 메뉴: "), null);
  assert.equal(
    recoverAnswers(ask, "식당 이름: 행복담\n먹은 메뉴: 국밥, "),
    null,
  );
});

test("속성과 본문의 이스케이프를 푼다", () => {
  const ask = parseAsk(
    '<ask>\n<question header="A &amp; B">&lt;둘&gt; 중 &quot;하나&quot;</question>\n</ask>',
  );

  assert.equal(ask?.questions[0].header, "A & B");
  assert.equal(ask?.questions[0].text, '<둘> 중 "하나"');
});

/** 질문 하나짜리 블록을 만든다. `options` 는 option 줄의 속성과 이름이다. */
function single(questionAttributes: string, options: string[]): Ask {
  const ask = parseAsk(
    [
      "<ask>",
      `<question${questionAttributes}>고를 것</question>`,
      ...options,
      "</ask>",
    ].join("\n"),
  );
  assert.ok(ask, "블록을 읽지 못했다");
  return ask;
}

test("선택지 모양은 스펙의 위 줄부터 맞는 것 하나다", () => {
  assert.equal(askLayout(single("", []).questions[0]), "free");
  // 설명이 하나라도 있으면 이모지가 모두 있어도 목록 행이다.
  assert.equal(
    askLayout(
      single("", [
        '<option emoji="🍜" description="따뜻한 국물">국수</option>',
        '<option emoji="🍣">초밥</option>',
      ]).questions[0],
    ),
    "rows",
  );
  // 설명이 없으면 여러 개 고르기든 이모지가 모두 있든 칩이다.
  assert.equal(
    askLayout(
      single(' multiple="true"', [
        '<option emoji="🍜">국수</option>',
        '<option emoji="🍣">초밥</option>',
      ]).questions[0],
    ),
    "chips",
  );
  assert.equal(
    askLayout(
      single("", [
        '<option emoji="🍜">국수</option>',
        '<option emoji="🍣">초밥</option>',
      ]).questions[0],
    ),
    "chips",
  );
  assert.equal(
    askLayout(
      single("", ['<option emoji="🍜">국수</option>', "<option>초밥</option>"])
        .questions[0],
    ),
    "chips",
  );
});

test("모양은 질문마다 고른다", () => {
  const ask = parseAsk(
    [
      "<ask>",
      "<question>무엇을 먹을까?</question>",
      '<option emoji="🍜">국수</option>',
      '<option emoji="🍣">초밥</option>',
      "<question>언제?</question>",
      '<option description="열두 시">점심</option>',
      "<option>저녁</option>",
      "</ask>",
    ].join("\n"),
  );
  assert.deepEqual(ask?.questions.map(askLayout), ["chips", "rows"]);
});

test("어긋난 이모지는 그 이모지만 버리고 카드는 읽는다", () => {
  const ask = single("", [
    '<option emoji="A">글자</option>',
    '<option emoji="🍜🍣">둘</option>',
    `<option emoji="${"🍜".repeat(9)}">긴 것</option>`,
    '<option emoji="">빈 것</option>',
    '<option emoji="🇰🇷">국기</option>',
    '<option emoji="👨‍👩‍👧">가족</option>',
  ]);
  assert.deepEqual(
    ask.questions[0].options.map((option) => option.emoji),
    [null, null, null, null, "🇰🇷", "👨‍👩‍👧"],
  );
});

test("추천은 값이 true 일 때만이고 맨 앞에 두며 처음부터 골라 둔다", () => {
  const ask = single("", [
    "<option>가</option>",
    '<option recommended="yes">나</option>',
    '<option recommended="true">다</option>',
    '<option recommended="true">라</option>',
  ]);
  assert.deepEqual(
    ask.questions[0].options.map((option) => option.recommended),
    [false, false, true, true],
  );
  assert.deepEqual(
    orderedOptions(ask.questions[0]).map((option) => option.label),
    ["다", "라", "가", "나"],
  );
  // 하나만 고르는 질문에 추천이 여럿이면 첫 추천만 골라 둔다.
  assert.deepEqual(initialChoices(ask), [["다"]]);

  const multiple = single(' multiple="true"', [
    "<option>가</option>",
    '<option recommended="true">나</option>',
    '<option recommended="true">다</option>',
  ]);
  assert.deepEqual(initialChoices(multiple), [["나", "다"]]);
  assert.deepEqual(initialChoices(single("", ["<option>가</option>"])), [[]]);
});

test("질문이 하나이고 하나만 고르는 카드만 빠른 답이다", () => {
  assert.equal(
    quickAnswer(single("", ["<option>가</option>", "<option>나</option>"])),
    true,
  );
  assert.equal(
    quickAnswer(single(' multiple="true"', ["<option>가</option>"])),
    false,
  );
  // 이름이나 날짜처럼 선택지 없이 묻는 질문은 빠른 답이 아니다.
  assert.equal(quickAnswer(single("", [])), false);
  assert.equal(quickAnswer(parseAsk(BLOCK)!), false);
});

test("보내는 글에는 이모지를 넣지 않는다", () => {
  const ask = single(' header="메뉴"', ['<option emoji="🍜">국수</option>']);
  assert.equal(formatAnswers(ask, [["국수"]]), "메뉴: 국수");
});

test("운영에서 본 꼴: 한 줄 question 뒤에 남는 닫는 줄을 같은 카드로 읽는다", () => {
  const ask = parseAsk(
    [
      "<ask>",
      '<question header="클로드 테스트">어떤 걸 해 볼까요?</question>',
      '<option emoji="🔍" recommended="true" description="점검">만든 그림 클로드로 점검</option>',
      '<option emoji="✍️" description="다듬기">지시문 다듬어 다시 만들기</option>',
      "</question>",
      "</ask>",
    ].join("\n"),
  );

  assert.equal(ask?.questions.length, 1);
  assert.equal(ask?.questions[0].header, "클로드 테스트");
  assert.equal(ask?.questions[0].text, "어떤 걸 해 볼까요?");
  assert.deepEqual(
    ask?.questions[0].options.map((option) => option.label),
    ["만든 그림 클로드로 점검", "지시문 다듬어 다시 만들기"],
  );
});

test("선택지를 question 안에 넣고 닫는 꼴도 같은 카드로 읽는다", () => {
  const ask = parseAsk(
    [
      "<ask>",
      '<question header="점심">무엇을 먹을까?',
      "<option>국밥</option>",
      "<option>수육</option>",
      "</question>",
      '<question multiple="true">곁들일 것은?',
      "<option>김치</option>",
      "</question>",
      "</ask>",
    ].join("\n"),
  );

  assert.equal(ask?.questions.length, 2);
  assert.equal(ask?.questions[0].text, "무엇을 먹을까?");
  assert.equal(ask?.questions[0].options.length, 2);
  assert.equal(ask?.questions[1].multiple, true);
});

test("닫는 줄이 선택지 없이 남거나 두 번이거나 열린 채 끝나면 읽지 않는다", () => {
  assert.equal(
    parseAsk("<ask>\n<question>질문</question>\n</question>\n</ask>"),
    null,
  );
  assert.equal(
    parseAsk(
      "<ask>\n<question>질문</question>\n<option>가</option>\n</question>\n</question>\n</ask>",
    ),
    null,
  );
  assert.equal(
    parseAsk("<ask>\n<question>질문\n<option>가</option>\n</ask>"),
    null,
  );
});
