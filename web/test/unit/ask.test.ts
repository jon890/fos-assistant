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
  splitAnswer,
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

test("답 끝의 블록은 본문과 카드로 나뉜다", () => {
  const segments = splitAnswer(`사진을 다 봤어.\n\n${BLOCK}`);

  assert.equal(segments.length, 2);
  assert.deepEqual(segments[0], { kind: "markdown", text: "사진을 다 봤어.\n" });
  assert.equal(segments[1].kind, "ask");
  const ask = segments[1].kind === "ask" ? segments[1].ask : null;
  assert.deepEqual(ask?.questions[0], {
    header: "식당 이름",
    text: "어느 식당에 다녀왔어?",
    multiple: false,
    options: [
      { label: "행복담", description: null, emoji: null, recommended: false },
      { label: "행복한 담벼락", description: "사진의 간판 글자", emoji: null, recommended: false },
    ],
  });
  assert.equal(ask?.questions[1].multiple, true);
});

test("선택지 없는 질문은 직접 입력만 받는 질문이다", () => {
  const ask = parseAsk("<ask>\n<question>언제 갔어?</question>\n</ask>");

  assert.deepEqual(ask, { questions: [{ header: null, text: "언제 갔어?", multiple: false, options: [] }] });
});

test("코드 블록 안의 블록은 예시라 카드로 읽지 않는다", () => {
  const segments = splitAnswer("형식은 이렇다.\n\n```\n" + BLOCK + "\n```");

  assert.equal(segments.length, 1);
  assert.equal(segments[0].kind, "markdown");
});

test("모양이 어긋난 블록은 원문을 코드 블록으로 보인다", () => {
  const broken = "<ask>\n<option>질문 없는 선택지</option>\n</ask>";

  const segments = splitAnswer(`앞 글\n${broken}`);

  assert.equal(segments.length, 2);
  assert.equal(segments[1].kind, "markdown");
  assert.ok(segments[1].kind === "markdown" && segments[1].text.startsWith("```text\n<ask>"));
});

test("태그 안에 다른 태그가 오면 읽지 않는다", () => {
  assert.equal(parseAsk("<ask>\n<question>질문</question>\n<script>x</script>\n</ask>"), null);
});

test("한 질문에 같은 이름의 선택지가 둘이면 읽지 않는다", () => {
  assert.equal(parseAsk("<ask>\n<question>질문</question>\n<option>같다</option>\n<option>같다</option>\n</ask>"), null);
});

test("질문이 넷을 넘으면 읽지 않는다", () => {
  const five = Array.from({ length: 5 }, (_, index) => `<question>질문 ${index}</question>`).join("\n");

  assert.equal(parseAsk(`<ask>\n${five}\n</ask>`), null);
});

test("스트리밍 중에 닫히지 않은 블록은 그리지 않고, 끝난 답에서는 원문으로 보인다", () => {
  const partial = "사진을 봤어.\n<ask>\n<question>어디야?</question>";

  assert.deepEqual(splitAnswer(partial, true), [{ kind: "markdown", text: "사진을 봤어." }]);
  const finished = splitAnswer(partial);
  assert.equal(finished.length, 1);
  assert.ok(finished[0].kind === "markdown" && finished[0].text.includes("```text\n<ask>"));
});

test("이름표와 고른 답을 한 줄씩 적는다. 이름표가 없으면 질문을 쓴다", () => {
  const ask = parseAsk(BLOCK.replace(' header="먹은 메뉴"', ""))!;

  assert.equal(formatAnswers(ask, [["행복담"], ["국밥", "수육"]]), "식당 이름: 행복담\n무엇을 먹었어?: 국밥, 수육");
});

test("한 질문의 고른 답을 되찾는다", () => {
  const ask = parseAsk('<ask>\n<question header="식당 이름">어디야?</question>\n<option>행복담</option>\n</ask>')!;
  assert.deepEqual(recoverAnswers(ask, "식당 이름: 행복담"), [["행복담"]]);
});

test("여러 질문은 순서와 이름표가 맞을 때만 되찾는다", () => {
  const ask = parseAsk(BLOCK)!;
  assert.deepEqual(recoverAnswers(ask, "식당 이름: 행복담\n먹은 메뉴: 국밥, 수육"), [["행복담"], ["국밥", "수육"]]);
  assert.equal(recoverAnswers(ask, "먹은 메뉴: 국밥, 수육\n식당 이름: 행복담"), null);
  assert.equal(recoverAnswers(ask, "식당 이름: 행복담\n다른 이름: 국밥"), null);
});

test("쉼표가 든 선택지 이름은 한 선택지로 되찾는다", () => {
  const ask = parseAsk('<ask>\n<question multiple="true">메뉴?</question>\n<option>국밥, 수육</option>\n<option>만두</option>\n</ask>')!;
  assert.deepEqual(recoverAnswers(ask, "메뉴?: 국밥, 수육, 만두"), [["국밥, 수육", "만두"]]);
});

test("선택지에 없는 값은 직접 입력한 답으로 되찾는다", () => {
  const ask = parseAsk(BLOCK)!;
  assert.deepEqual(recoverAnswers(ask, "식당 이름: 새 식당\n먹은 메뉴: 국밥, 만두, 찐빵"),
    [["새 식당"], ["국밥", "만두, 찐빵"]]);
  const freeOnly = parseAsk("<ask>\n<question>언제 갔어?</question>\n</ask>")!;
  assert.deepEqual(recoverAnswers(freeOnly, "언제 갔어?: 지난주"), [["지난주"]]);
});

test("카드와 맞지 않는 다음 메시지는 답으로 보지 않는다", () => {
  const ask = parseAsk(BLOCK)!;
  assert.equal(recoverAnswers(ask, "잘 모르겠어"), null);
  assert.equal(recoverAnswers(ask, "식당 이름: 행복담"), null);
  assert.equal(recoverAnswers(ask, "식당 이름: 행복담\n먹은 메뉴: "), null);
  assert.equal(recoverAnswers(ask, "식당 이름: 행복담\n먹은 메뉴: 국밥, "), null);
});

test("속성과 본문의 이스케이프를 푼다", () => {
  const ask = parseAsk('<ask>\n<question header="A &amp; B">&lt;둘&gt; 중 &quot;하나&quot;</question>\n</ask>');

  assert.equal(ask?.questions[0].header, "A & B");
  assert.equal(ask?.questions[0].text, '<둘> 중 "하나"');
});

test("스트리밍 중 반쯤 온 여는 태그는 그리지 않는다", () => {
  assert.deepEqual(splitAnswer("사진을 봤어.\n<as", true), [{ kind: "markdown", text: "사진을 봤어." }]);
  assert.deepEqual(splitAnswer("사진을 봤어.\n<as"), [{ kind: "markdown", text: "사진을 봤어.\n<as" }]);
});

test("네 칸 들여쓴 코드 블록과 물결 펜스 안의 블록은 카드로 읽지 않는다", () => {
  const indented = BLOCK.split("\n").map((line) => `    ${line}`).join("\n");

  assert.ok(splitAnswer(`예시\n\n${indented}`).every((segment) => segment.kind === "markdown"));
  assert.ok(splitAnswer(`예시\n~~~\n${BLOCK}\n~~~`).every((segment) => segment.kind === "markdown"));
});

test("원문 안에 펜스가 있어도 감싸는 코드 블록이 일찍 닫히지 않는다", () => {
  const broken = "<ask>\n```\n<question>질문</question>\n</ask>";

  const [segment] = splitAnswer(broken);

  assert.ok(segment.kind === "markdown" && segment.text.startsWith("````text\n") && segment.text.endsWith("\n````"));
});

test("열린 코드 블록 안의 언어 이름이 붙은 펜스 줄은 블록을 닫지 않는다", () => {
  const segments = splitAnswer("예시\n```\n```js\n" + BLOCK + "\n```");

  assert.ok(segments.every((segment) => segment.kind === "markdown"));
});

/** 질문 하나짜리 블록을 만든다. `options` 는 option 줄의 속성과 이름이다. */
function single(questionAttributes: string, options: string[]): Ask {
  const ask = parseAsk(["<ask>", `<question${questionAttributes}>고를 것</question>`, ...options, "</ask>"].join("\n"));
  assert.ok(ask, "블록을 읽지 못했다");
  return ask;
}

test("선택지 모양은 스펙의 위 줄부터 맞는 것 하나다", () => {
  assert.equal(askLayout(single("", []).questions[0]), "free");
  // 설명이 하나라도 있으면 이모지가 모두 있어도 목록 행이다.
  assert.equal(
    askLayout(single("", ['<option emoji="🍜" description="따뜻한 국물">국수</option>', '<option emoji="🍣">초밥</option>']).questions[0]),
    "rows",
  );
  // 여러 개 고르기는 이모지가 모두 있어도 칩이다.
  assert.equal(
    askLayout(single(' multiple="true"', ['<option emoji="🍜">국수</option>', '<option emoji="🍣">초밥</option>']).questions[0]),
    "chips",
  );
  assert.equal(askLayout(single("", ['<option emoji="🍜">국수</option>', '<option emoji="🍣">초밥</option>']).questions[0]), "tiles");
  assert.equal(askLayout(single("", ['<option emoji="🍜">국수</option>', "<option>초밥</option>"]).questions[0]), "chips");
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
  assert.deepEqual(ask?.questions.map(askLayout), ["tiles", "rows"]);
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
  assert.deepEqual(orderedOptions(ask.questions[0]).map((option) => option.label), ["다", "라", "가", "나"]);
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
  assert.equal(quickAnswer(single("", ["<option>가</option>", "<option>나</option>"])), true);
  assert.equal(quickAnswer(single(' multiple="true"', ["<option>가</option>"])), false);
  // 이름이나 날짜처럼 선택지 없이 묻는 질문은 빠른 답이 아니다.
  assert.equal(quickAnswer(single("", [])), false);
  assert.equal(quickAnswer(parseAsk(BLOCK)!), false);
});

test("보내는 글에는 이모지를 넣지 않는다", () => {
  const ask = single(' header="메뉴"', ['<option emoji="🍜">국수</option>']);
  assert.equal(formatAnswers(ask, [["국수"]]), "메뉴: 국수");
});
