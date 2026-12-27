import assert from "node:assert/strict";
import test from "node:test";
import { classify } from "./pr-size.mjs";
import { inline, labeled, plain } from "./review-markdown.ts";
import { parseDiff } from "./review-range.ts";
import {
  RESULT_SCHEMA,
  buildReview,
  gradeOf,
  mergeResults,
  needsCheck,
  parseResult,
  readMark,
  type Finding,
  type PrSize,
  type Result,
  type Thread,
} from "./review-report.ts";

const HEAD = "a".repeat(40);
const BEFORE = "c".repeat(40);
const files = parseDiff(
  "diff --git a/a.ts b/a.ts\n--- a/a.ts\n+++ b/a.ts\n@@ -1 +1,2 @@\n 1\n+2\n",
);
const finding = (over: Partial<Finding> = {}): Finding => ({
  severity: "P1",
  path: "a.ts",
  line: 2,
  title: "빈 값에서 실패",
  rules: [],
  body: "값이 비면 `b.ts:3` 에서 실패합니다. 먼저 확인해 주세요.",
  ...over,
});
const thread = (over: Partial<Thread> = {}): Thread => ({
  id: 7,
  url: "https://example.com/7",
  path: "a.ts",
  line: 2,
  resolved: false,
  body: "**🔴 P1 - 꼭 반영해주세요 (머지 전 반영)**\n\n앞 제목\n\n근거",
  replies: [],
  ...over,
});
const sized = (production: number): PrSize => {
  const size = { production, total: production, files: 2 };
  return {
    ...classify(size),
    size,
    merge_first: [7],
    split_candidates: [{ kind: "area", name: "web", files: ["a"], size }],
  } as unknown as PrSize;
};
const review = (
  result: Partial<Result>,
  threads: Thread[] = [],
  over: Partial<Parameters<typeof buildReview>[0]> = {},
) =>
  buildReview({
    result: {
      complete: true,
      summary: "검사가 촘촘합니다.",
      strengths: [],
      findings: [],
      previous: [],
      unfinished: [],
      late: 0,
      ...result,
    },
    threads,
    last: { reviewed: BEFORE, requested: "claude-opus-5-6", settled: [3] },
    files,
    title: "feat: 목록을 만든다",
    head: HEAD,
    scope: "",
    model: "모델",
    requested: "claude-opus-5-6",
    risk: false,
    size: sized(10),
    ...over,
  });
const output = (over: object = {}, paths = ["a.ts"]) => ({
  result: JSON.stringify({
    complete: true,
    summary: "부분의 요약",
    findings: [],
    previous: [],
    ...over,
  }),
  files: paths,
});
const part = (number: number, threads: number[] = []) => ({ number, threads });
const text = (...lines: string[]) => lines.join("\n");
const mark = (reviewed: string, requested: string, settled: number[]) =>
  `<!-- claude-review ${JSON.stringify({ reviewed, requested, settled })} -->`;

test("한 번에 본 PR 의 본문은 판단과 건수를 먼저 보이고, 줄에 달 수 없는 지적만 경로와 함께 쓴다", () => {
  const { body, comments } = review({
    strengths: ["하나", "둘", "셋", "넷"],
    findings: [
      finding({ severity: "P4", path: "b.ts", line: 40, title: "안 쓰는 값" }),
      finding({ severity: "P2", rules: ["rule-32", "rule-45"] }),
      finding({ severity: "P3", title: "이름이 `List<T>` 와 다르다" }),
    ],
  });
  assert.equal(
    body,
    text(
      "## 코드 리뷰 — feat: 목록을 만든다",
      "",
      "리뷰 모델: 모델, PR 크기: A (운영 코드 10줄, 전체 10줄, 파일 2개)",
      "",
      "검사가 촘촘합니다.",
      "",
      "**반영 후 머지 권장** — P2 1건",
      "",
      "| 등급 | 🔴 P1 | 🟠 P2 | 🟡 P3 | 🟢 P4 | ⚪ P5 |",
      "| --- | --- | --- | --- | --- | --- |",
      "| 이번 지적 | 0 | **1** | **1** | **1** | 0 |",
      "",
      "발견사항 2건은 파일별 리뷰 스레드에 있습니다.",
      "",
      "### 줄에 달 수 없는 발견사항",
      "",
      "**🟢 P4 - 가볍게 반영해 주세요 (반영 후 머지)**",
      "",
      "안 쓰는 값",
      "",
      "`b.ts:40`",
      "",
      "값이 비면 `b.ts:3` 에서 실패합니다. 먼저 확인해 주세요.",
      "",
      "<!-- ![P4 Badge] -->",
      "",
      "### 잘 된 점",
      "",
      "- 하나",
      "- 둘",
      "- 셋",
      "",
      mark(HEAD, "claude-opus-5-6", [3]),
    ),
  );
  const spot = { path: "a.ts", side: "RIGHT", line: 2 };
  assert.deepEqual(comments, [
    {
      ...spot,
      body: text(
        "**🟠 P2 - 적극적으로 고려해주세요 (머지 전 반영 권장)**",
        "",
        "빈 값에서 실패",
        "",
        "[rule-32][rule-45] 값이 비면 `b.ts:3` 에서 실패합니다. 먼저 확인해 주세요.",
        "",
        "<!-- ![P2 Badge] -->",
      ),
    },
    {
      ...spot,
      body: text(
        "**🟡 P3 - 반영해 주세요 (반영 후 머지)**",
        "",
        "이름이 <code>List&lt;T&gt;</code> 와 다르다",
        "",
        "값이 비면 `b.ts:3` 에서 실패합니다. 먼저 확인해 주세요.",
        "",
        "<!-- ![P3 Badge] -->",
      ),
    },
  ]);
});

test("지적이 없는 PR 의 본문은 머지 가능과 빈 건수만 보인다", () => {
  const { body, comments } = review({}, [], { size: null });
  assert.equal(
    body,
    text(
      "## 코드 리뷰 — feat: 목록을 만든다",
      "",
      "리뷰 모델: 모델, PR 크기: 재지 못함",
      "",
      "검사가 촘촘합니다.",
      "",
      "**머지 가능** — P1·P2 없음",
      "",
      "| 등급 | 🔴 P1 | 🟠 P2 | 🟡 P3 | 🟢 P4 | ⚪ P5 |",
      "| --- | --- | --- | --- | --- | --- |",
      "| 이번 지적 | 0 | 0 | 0 | 0 | 0 |",
      "",
      mark(HEAD, "claude-opus-5-6", [3]),
    ),
  );
  assert.deepEqual(comments, []);
});

test("나눠 본 큰 PR 의 본문은 부분의 요약 대신 한 줄만 쓰고, 크기 D 의 넘은 기준과 경계 후보를 보인다", () => {
  const strengths = ["가", "나", "다"];
  const result = mergeResults(
    [part(1), part(2)],
    new Map([
      [1, output({ strengths }, ["a.ts", "b.ts"])],
      [2, output({ strengths: ["라"], findings: [finding()] }, ["c.ts"])],
    ]),
    [],
  );
  assert.equal(
    review(result, [], { size: sized(1601) }).body,
    text(
      "## 코드 리뷰 — feat: 목록을 만든다",
      "",
      "리뷰 모델: 모델, PR 크기: D (운영 코드 1601줄, 전체 1601줄, 파일 2개)",
      "",
      "파일 3개를 2번에 나눠 봤습니다.",
      "",
      "**머지 전 반영 필요** — P1 1건",
      "",
      "| 등급 | 🔴 P1 | 🟠 P2 | 🟡 P3 | 🟢 P4 | ⚪ P5 |",
      "| --- | --- | --- | --- | --- | --- |",
      "| 이번 지적 | **1** | 0 | 0 | 0 | 0 |",
      "",
      "PR 크기가 D 입니다. 넘은 기준: 운영 코드 1601줄(기준 1600줄)",
      "",
      "먼저 머지할 PR: #7",
      "",
      "<details>",
      "<summary>나눌 경계 후보</summary>",
      "",
      "- web (운영 코드 1601줄, 전체 1601줄, 파일 2개)",
      "",
      "</details>",
      "",
      "발견사항 1건은 파일별 리뷰 스레드에 있습니다.",
      "",
      "### 잘 된 점",
      "",
      "- 가",
      "- 라",
      "- 나",
      "",
      mark(HEAD, "claude-opus-5-6", [3]),
    ),
  );
});

test("끝까지 못 본 PR 의 본문은 판단을 미루고 못 본 부분의 파일만 접어 보이며, 본 커밋을 옮기지 않는다", () => {
  const result = mergeResults(
    [part(1), part(2)],
    new Map([
      [1, output({}, ["a.ts"])],
      [2, output({ complete: false }, ["b.ts", "c.ts"])],
    ]),
    [],
  );
  assert.equal(
    review(result).body,
    text(
      "## 코드 리뷰 — feat: 목록을 만든다",
      "",
      "리뷰 모델: 모델, PR 크기: A (운영 코드 10줄, 전체 10줄, 파일 2개)",
      "",
      "파일 3개를 2번에 나눠 봤습니다.",
      "",
      "⚠️ 볼 범위를 끝까지 보지 못했습니다. 체크를 실패로 두고 다음 실행이 다시 봅니다.",
      "",
      "<details>",
      "<summary>끝까지 보지 못한 부분의 파일 2개</summary>",
      "",
      "- <code>b.ts</code>",
      "- <code>c.ts</code>",
      "",
      "</details>",
      "",
      "**판단 보류** — 볼 범위를 끝까지 보지 못함",
      "",
      "| 등급 | 🔴 P1 | 🟠 P2 | 🟡 P3 | 🟢 P4 | ⚪ P5 |",
      "| --- | --- | --- | --- | --- | --- |",
      "| 이번 지적 | 0 | 0 | 0 | 0 | 0 |",
      "",
      mark(BEFORE, "claude-opus-5-6", [3]),
    ),
  );
  // 덜 봤어도 이미 찾은 P1 은 고치라고 쓴다.
  const found = review({ ...result, findings: [finding()] }).body;
  assert.match(found, /\*\*머지 전 반영 필요\*\* — P1 1건/);
});

test("지난 리뷰 뒤의 변경만 봤으면 그 범위를 적는다", () => {
  const { body } = review({}, [], { scope: "abc1234 뒤의 변경" });
  assert.match(body, /^abc1234 뒤의 변경만 봤습니다\.$/m);
});

test("PR 에 없는 줄의 막는 지적은 가까운 줄에 달고 원래 위치를 적는다", () => {
  const { body, comments } = review({
    findings: [finding({ severity: "P2", path: "b.ts", line: 40 })],
  });
  assert.equal(comments[0].path, "a.ts");
  assert.match(comments[0].body, /\n`b\.ts:40`\n/);
  assert.doesNotMatch(body, /줄에 달 수 없는/);
});

test("막는 지적을 달 줄이 없으면 조용히 넘기지 않고 실패한다", () => {
  assert.throws(
    () => review({ findings: [finding()] }, [], { files: [] }),
    /달 줄이/,
  );
});

test("앞 지적은 접어 두고, 남은 것은 건수와 판단에 센다", () => {
  const { body, comments } = review(
    {
      previous: [
        { id: 7, status: "fixed", note: "고쳤다" },
        { id: 8, status: "open", note: "남았다" },
      ],
    },
    [thread(), thread({ id: 8 })],
  );
  assert.match(body, /\*\*머지 전 반영 필요\*\* — P1 1건/);
  assert.match(body, /\| 남은 앞 지적 \| \*\*1\*\* \| 0 \| 0 \| 0 \| 0 \|/);
  assert.ok(
    body.includes(
      text(
        "<summary>앞 지적 2건을 확인한 결과</summary>",
        "",
        "- ✅ 반영됨: [앞 제목](https://example.com/7) 고쳤다",
        "- ⏳ 남아 있음: [앞 제목](https://example.com/7) 남았다",
      ),
    ),
    body,
  );
  // 열린 스레드는 이미 머지를 막고 있어 새로 달지 않는다.
  assert.equal(comments.length, 0);
  assert.deepEqual(readMark(body)?.settled, [3, 7]);
});

test("해결로 닫혔지만 남아 있는 막는 지적은 등급과 제목을 이어 새 댓글로 다시 연다", () => {
  const badge = "<!-- ![P1 Badge] -->";
  const label = "**🔴 P1 - 꼭 반영해주세요 (머지 전 반영)**";
  for (const [old, first, title] of [
    [thread().body, label, "앞 제목"],
    ["🔴 **P0** 비밀값이 보인다\n\n**문제**: x", label, "비밀값이 보인다"],
    ["🟠 **P1** 옛 색\n\n**문제**: x", label, "옛 색"],
    ["🔴 **P1**\n\n**문제**: x", label, "a.ts"],
  ]) {
    const { body, comments } = review(
      { previous: [{ id: 7, status: "open", note: "비어 있다" }] },
      [thread({ resolved: true, body: old })],
    );
    assert.equal(
      comments[0].body,
      `${first}\n\n${title}\n\n해결로 닫힌 [앞 지적](https://example.com/7)이 코드에 남아 있습니다. 비어 있다\n\n${badge}`,
    );
    assert.deepEqual(readMark(body)?.settled, [3, 7]);
  }
});

test("옛 등급의 스레드도 등급을 읽고, 제목에 든 다른 등급 글자에 속지 않는다", () => {
  for (const [first, grade] of [
    ["🔴 **P0** 제목", "P1"],
    ["🔴 **P1**", "P1"],
    ["🟠 **P2** **P0** 처럼 보인다", "P2"],
    ["🟡 **P2** 옛 색", "P2"],
    ["🟡 **P3** 제목", "P3"],
    ["**🟢 P4 - 가볍게 반영해 주세요 (반영 후 머지)**", "P4"],
    ["그냥 글 P1", null],
  ])
    assert.equal(gradeOf(`${first}\n\n글`), grade, first ?? "");
});

test("닫힌 P3 이하는 다시 확인하지 않고, 닫힌 막는 지적과 등급을 모르는 지적은 확인한다", () => {
  const closedWith = (body: string) => needsCheck({ body, resolved: true });
  assert.equal(closedWith("**🟡 P3 - 반영**"), false);
  assert.equal(closedWith("🔴 **P0** 제목"), true);
  assert.equal(closedWith("**🟠 P2 - 반영**"), true);
  assert.equal(closedWith("등급 없는 글"), true);
  assert.equal(needsCheck({ body: "**🟡 P3 - 반영**", resolved: false }), true);
});

test("모델이 쓴 글은 사람을 부르거나 리뷰 기록을 흉내 내지 못한다", () => {
  const fake = mark("b".repeat(40), "", []);
  const { body } = review({ summary: `@someone ${fake}` });
  assert.equal(readMark(body)?.reviewed, HEAD);
  assert.equal(body.split("<!--").length, 2);
  assert.equal(readMark(fake + "\n뒤에 붙은 글"), null);
  assert.equal(plain("@someone `@Test`"), "@\u200bsomeone `@Test`");
});

test("빈 출력과 모양이 다른 출력은 실패하고 빠뜨린 앞 지적은 덜 본 것으로 친다", () => {
  assert.throws(() => parseResult("", []), /구조화 출력/);
  assert.throws(() => parseResult("{}", []), /모양과 다르다/);
  const parse = (over: object, threads: Thread[] = []) =>
    parseResult(output(over).result, threads);
  assert.equal(parse({}).complete, true);
  assert.equal(parse({}, [thread()]).complete, false);
  // 잘 된 점은 빠지거나 틀려도 리뷰한다.
  assert.deepEqual(parse({}).strengths, []);
  assert.deepEqual(parse({ strengths: [null, " ", "좋다"] }).strengths, [
    "좋다",
  ]);
  for (const over of [{ title: "" }, { body: " " }, { severity: "P0" }])
    assert.throws(
      () => parse({ findings: [{ ...finding(), ...over }] }),
      /모양과 다르다/,
    );
});

test("스키마는 claude_args 의 작은따옴표 안에 그대로 들어간다", () => {
  assert.doesNotMatch(JSON.stringify(RESULT_SCHEMA), /'/);
});

const HOSTILE =
  '1. "a" | [b](c)\n```\n</details><details> <!-- x --> @someone %%{init}%% `x|y` #35; \\|';

test("모델이 준 글은 제목과 접는 칸, 목록을 깨지 못한다", () => {
  const safe = inline(HOSTILE);
  assert.doesNotMatch(safe, /[\n|[\]`\\]|<(?!\/?code>)|@someone/);
  assert.match(safe, /<code>x&#124;y<\/code>/);
  const { body, comments } = review(
    {
      strengths: [HOSTILE],
      findings: [finding({ title: HOSTILE, body: HOSTILE })],
      previous: [{ id: 7, status: "fixed", note: HOSTILE }],
    },
    [thread()],
    { title: HOSTILE },
  );
  assert.equal(body.split("\n")[0], `## 코드 리뷰 — ${safe}`);
  assert.equal(body.split("</details>").length, 2);
  assert.ok(body.includes(`- ${safe}`));
  assert.equal(comments[0].body.split("\n")[2], safe);
  assert.match(comments[0].body, /\n<!-- !\[P1 Badge\] -->$/);
});

test("글에 든 HTML 과 닫지 않은 코드 블록은 뒤의 글을 삼키지 못한다", () => {
  assert.equal(
    plain("<details> `List<T>` 1 < 2"),
    "&lt;details> `List<T>` 1 < 2",
  );
  assert.doesNotMatch(plain("\\`</details>`"), /<\/details/);
  assert.equal(plain("보기\n```ts\na"), "보기\n```ts\na\n```");
});

test("부분마다 낸 지적과 앞 지적 확인을 리뷰 하나로 합친다", () => {
  const threads = [thread(), thread({ id: 8 })];
  const fixed = (id: number) => ({ id, status: "fixed", note: "고쳤다" });
  const result = mergeResults(
    [part(1, [7]), part(2, [8])],
    new Map([
      [1, output({ findings: [finding()], previous: [fixed(7)] })],
      [
        2,
        output({
          findings: [finding({ severity: "P2" })],
          // 다른 부분이 맡은 7 의 상태는 받지 않는다.
          previous: [{ ...fixed(7), status: "open" }, fixed(8)],
        }),
      ],
    ]),
    threads,
  );
  assert.equal(result.complete, true);
  assert.deepEqual(result.previous, [fixed(7), fixed(8)]);
  assert.equal(result.findings.length, 2);
});

test("P3 이하는 부분을 합쳐 중요한 것부터 세 개까지만 남기고 막는 지적은 모두 남긴다", () => {
  const advice = (severity: Finding["severity"], title: string) =>
    finding({ severity, title });
  const { findings } = mergeResults(
    [part(1), part(2)],
    new Map([
      [
        1,
        output({
          findings: [
            advice("P5", "가5"),
            advice("P4", "가4"),
            advice("P3", "가3"),
            finding(),
          ],
        }),
      ],
      [
        2,
        output({
          findings: [advice("P4", "나4"), finding({ severity: "P2" })],
        }),
      ],
    ]),
    [],
  );
  assert.deepEqual(
    findings.map(({ severity, title }) =>
      title === finding().title ? severity : title,
    ),
    ["P1", "P2", "가3", "나4", "가4"],
  );
});

test("맡은 앞 지적을 빠뜨린 부분과 어느 부분도 맡지 않은 앞 지적은 덜 본 것으로 친다", () => {
  const outputs = new Map([
    [1, output({}, ["a.ts"])],
    [2, output({}, ["b.ts"])],
  ]);
  const skipped = mergeResults([part(1), part(2, [7])], outputs, [thread()]);
  assert.deepEqual(skipped.unfinished, ["b.ts"]);
  const missed = mergeResults([part(1), part(2)], outputs, [thread()]);
  assert.equal(missed.complete, false);
  assert.deepEqual(missed.unfinished, []);
  assert.match(
    review(missed).body,
    /리뷰를 시작한 뒤 생긴 앞 지적 1건은 확인하지 않았습니다\./,
  );
  assert.doesNotMatch(review(skipped).body, /뒤 생긴 앞 지적/);
});

test("결과가 없거나 틀린 부분이 있으면 게시하지 않고 그 부분의 번호로 실패한다", () => {
  const broken = { result: "{}", files: [] };
  assert.throws(
    () => mergeResults([part(1), part(2)], new Map([[1, output()]]), []),
    /^Error: 2\/2 부분: .*구조화 출력/,
  );
  assert.throws(
    () => mergeResults([part(1), part(2)], new Map([[2, broken]]), []),
    /1\/2 부분: .*2\/2 부분: .*모양과 다르다/,
  );
  assert.throws(() => mergeResults([], new Map(), []), /리뷰한 부분이 없다/);
});

test("부분이 하나면 모델이 쓴 요약을 그대로 쓴다", () => {
  const { summary } = mergeResults([part(1)], new Map([[1, output()]]), []);
  assert.equal(summary, "부분의 요약");
});

test("한 줄 안의 백틱 세 개는 블록을 열지 못하게 글자로 바꾼다", () => {
  const ticks = "&#96;".repeat(3);
  assert.equal(plain("```x``` 를 고친다"), `${ticks}x${ticks} 를 고친다`);
});

test("길이가 다르거나 짝이 맞지 않는 백틱이 있는 줄은 코드로 보지 않고 HTML 을 모두 글자로 바꾼다", () => {
  for (const text of ["`` <b> ` <i> ``", "` <b>", "\\`<b>`", "```<b>` <i>"])
    assert.doesNotMatch(plain(text), /[<`]/, text);
  assert.equal(plain("`<b>` 와 `<i>`"), "`<b>` 와 `<i>`");
  assert.equal(plain("``<b>``"), "``<b>``");
});

test("줄 안의 코드에 든 물결은 그대로 두고 코드 밖의 물결만 글자로 바꾼다", () => {
  assert.equal(plain("`~~~` 로 연다"), "`~~~` 로 연다");
  const waves = "&#126;".repeat(3);
  assert.equal(plain("`~~~` 와 ~~~"), `\`~~~\` 와 ${waves}`);
});

test("인용이나 깊은 들여쓰기 안의 코드 블록 표시는 글자로 바꾸고 뒤의 글을 삼키지 않는다", () => {
  const ticks = "&#96;".repeat(3);
  assert.equal(
    plain("> ```ts\n> a\n> ```\n뒤"),
    `> ${ticks}ts\n> a\n> ${ticks}\n뒤`,
  );
  assert.equal(plain("글\n      ```").includes("`"), false);
  assert.equal(plain("글\n     ~~~\n뒤").includes("~~~"), false);
});

test("어떤 모양을 섞어도 우리가 연 블록만 열리고, 연 만큼 닫히고, 낱말이 남는다", () => {
  const before = ["", "  ", "    ", "\t", "- ", "1. ", "> ", "- - ", "> - "];
  const marks = ["```", "````", "~~~", "```ts", "```x```", "~~~ a`b", "`"];
  const shapes = before.flatMap((space) => marks.map((mark) => space + mark));
  for (const first of shapes)
    for (const second of shapes) {
      const text = `앞말\n${first}\n가운데 <b>\n${second}\n뒷말`;
      const result = plain(text);
      let open = "";
      for (const line of result.split("\n")) {
        const run = /^[ \t]*(`{3,})[ \t]*$/.exec(line)?.[1] ?? "";
        if (open) {
          if (run.length >= open.length) {
            assert.equal(line, open, text);
            open = "";
          }
        } else if (/^`{3}/.test(line)) open = /^`+/.exec(line)![0];
        else assert.doesNotMatch(line, /`{3}|~{3}/, text);
      }
      assert.equal(open, "", text);
      for (const word of ["앞말", "가운데", "뒷말"])
        assert.ok(result.includes(word), text);
    }
});

test("백틱 네 개 블록 안의 백틱 세 개는 블록을 닫거나 새로 열지 않는다", () => {
  const block = "````md\n```\n````";
  assert.equal(plain(block), block);
  assert.equal(plain("````md\n```"), "````md\n```\n````");
});

test("물결 블록은 내용보다 긴 백틱 블록으로 바꾸고, 닫지 않았으면 닫는다", () => {
  assert.equal(plain("~~~\n```"), "````\n```\n````");
  assert.equal(plain("~~~\na\n~~~\n뒤"), "```\na\n```\n뒤");
});

test("물결 블록 안의 HTML 은 바꾸지 않는다", () => {
  assert.equal(plain("~~~\n<div>\n~~~"), "```\n<div>\n```");
});

test("목록 안의 코드 블록은 줄 머리로 옮겨 쓰고 뒤의 글을 삼키지 않는다", () => {
  const expected = "```ts\na\n```\n\n뒤의 문단";
  assert.equal(plain("- ```ts\n  a\n  ```\n\n뒤의 문단"), expected);
  assert.equal(plain("1. ```ts\n   a\n   ```\n\n뒤의 문단"), expected);
  assert.equal(plain("- 예\n  ```ts\n  a"), "- 예\n```ts\na\n```");
});

test("이름표 바로 뒤에 코드 블록이 오면 줄을 바꿔 블록으로 읽히게 한다", () => {
  assert.equal(labeled("**수정**:", "고친다"), "**수정**: 고친다");
  assert.equal(labeled("**수정**:", "```x``` 로"), "**수정**: ```x``` 로");
});

test("경계 후보가 많으면 폴더를 먼저 보이고 나머지는 개수와 보는 명령을 적는다", () => {
  const size = sized(1601);
  const [web] = size.split_candidates;
  const phases = Array.from({ length: 9 }, (_, n) => ({
    ...web,
    kind: "phase",
    name: `phase-${n}`,
  }));
  const { body } = review({}, [], {
    size: { ...size, split_candidates: [...phases, web] },
  });
  const lines = body.split("\n").filter((line) => line.startsWith("- "));
  assert.equal(lines.length, 9);
  assert.match(lines[0], /^- web /);
  assert.match(
    lines[8],
    /^- 그 밖의 후보 2개는 `node scripts\/pr\/pr-size\.mjs /,
  );
});

test("위험 라벨이 붙은 채 본 리뷰는 기록에 남고 다음 실행이 읽는다", () => {
  assert.equal(readMark(review({}, [], { risk: true }).body)?.risk, true);
  assert.equal(readMark(review({}).body)?.risk, undefined);
});

test("끝까지 못 본 리뷰는 이번 위험 라벨 대신 앞 리뷰의 기록을 남긴다", () => {
  const last = { reviewed: BEFORE, requested: "", settled: [] };
  const risk = (before: object) =>
    readMark(
      review({ complete: false }, [], {
        risk: true,
        last: { ...last, ...before },
      }).body,
    )?.risk;
  assert.equal(risk({}), undefined);
  assert.equal(risk({ risk: true }), true);
});
