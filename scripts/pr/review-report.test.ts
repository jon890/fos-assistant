import assert from "node:assert/strict";
import test from "node:test";
import {
  closed,
  flowchart,
  inline,
  labeled,
  plain,
  steps,
} from "./review-markdown.ts";
import { classify } from "./pr-size.mjs";
import { parseDiff } from "./review-range.ts";
import {
  RESULT_SCHEMA,
  buildReview,
  mergeResults,
  parseResult,
  readMark,
  sizeSection,
  type Finding,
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
  problem: "값이 비면 실패한다",
  steps: [],
  crosses: false,
  fix: "먼저 확인한다",
  ...over,
});
const thread = (over: Partial<Thread> = {}): Thread => ({
  id: 7,
  url: "https://example.com/7",
  path: "a.ts",
  line: 2,
  resolved: false,
  body: "🔴 **P1**\n\n**문제**: 앞 지적",
  replies: [],
  ...over,
});
const review = (result: Partial<Result>, threads: Thread[] = []) =>
  buildReview({
    result: {
      complete: true,
      summary: "요약",
      changes: [],
      findings: [],
      previous: [],
      unfinished: [],
      ...result,
    },
    threads,
    last: { reviewed: BEFORE, requested: "claude-opus-5-6", settled: [3] },
    files,
    repo: "owner/repo",
    head: HEAD,
    scope: "PR 전체",
    model: "모델",
    requested: "claude-sonnet-5-6",
    size: "",
  });

test("막는 지적은 줄 댓글로 달고 P3 은 머지를 막지 않게 본문에만 적는다", () => {
  const { body, comments } = review({
    findings: [
      finding({ rules: ["rule-32", "rule-45"] }),
      finding({ severity: "P3", problem: "이름을 바꾼다" }),
    ],
  });
  assert.equal(comments.length, 1);
  assert.deepEqual(
    { ...comments[0], body: comments[0].body.split("\n")[0] },
    { path: "a.ts", side: "RIGHT", line: 2, body: "🔴 **P1** 빈 값에서 실패" },
  );
  assert.match(comments[0].body, /\*\*문제\*\*: \[rule-32\]\[rule-45\] 값이/);
  assert.match(body, /\| 이번 지적 \| 0 \| \*\*1\*\* \| 0 \| \*\*1\*\* \|/);
  assert.match(
    body,
    /<summary>🟡 <b>P3<\/b> 빈 값에서 실패<\/summary>\n\n.+\n\n이름을 바꾼다/,
  );
});

test("PR 에 없는 줄의 막는 지적은 가까운 줄에 달고 원래 위치를 적는다", () => {
  const { comments } = review({
    findings: [finding({ severity: "P2", path: "b.ts", line: 40 })],
  });
  assert.equal(comments[0].path, "a.ts");
  assert.match(comments[0].body, /\*\*위치\*\*: `b\.ts:40`/);
});

test("막는 지적을 달 줄이 없으면 조용히 넘기지 않고 실패한다", () => {
  assert.throws(
    () =>
      buildReview({
        result: {
          complete: true,
          summary: "",
          changes: [],
          findings: [finding()],
          previous: [],
          unfinished: [],
        },
        threads: [],
        last: null,
        files: [],
        repo: "owner/repo",
        head: HEAD,
        scope: "",
        model: "",
        requested: "",
      }),
    /달 줄이/,
  );
});

test("해결로 닫혔지만 남아 있는 앞 지적은 새 댓글로 다시 연다", () => {
  const open = { id: 7, status: "open", note: "아직 비어 있다" } as const;
  assert.equal(review({ previous: [open] }, [thread()]).comments.length, 0);
  const { body, comments } = review({ previous: [open] }, [
    thread({ resolved: true }),
  ]);
  assert.deepEqual(
    readMark(body)?.settled,
    [3, 7],
    "다음 실행이 원래 스레드를 또 열지 않는다",
  );
  assert.match(comments[0].body, /^🔴 \*\*P1\*\*\n/);
  assert.match(comments[0].body, /아직 비어 있다/);
});

test("옛 색으로 달린 앞 지적은 등급 글자로 읽어 지금 표시로 다시 연다", () => {
  for (const [old, badge] of [
    ["🟠 **P1**", "🔴 **P1**"],
    ["🟡 **P2**", "🟠 **P2**"],
  ]) {
    const { comments } = review(
      { previous: [{ id: 7, status: "open", note: "남았다" }] },
      [thread({ resolved: true, body: `${old}\n\n**문제**: 앞 지적` })],
    );
    assert.equal(comments[0].body.split("\n")[0], badge);
  }
});

test("확인이 끝난 앞 지적과 리뷰한 커밋을 다음 실행이 읽게 남긴다", () => {
  const threads = [thread(), thread({ id: 8 })];
  const { body } = review(
    {
      previous: [
        { id: 7, status: "fixed", note: "고쳤다" },
        { id: 8, status: "open", note: "남았다" },
      ],
    },
    threads,
  );
  assert.deepEqual(readMark(body), {
    reviewed: HEAD,
    requested: "claude-sonnet-5-6",
    settled: [3, 7],
  });
});

test("끝까지 보지 못한 리뷰는 본 커밋을 옮기지 않지만 확인한 앞 지적은 남긴다", () => {
  const { body, comments } = review(
    {
      complete: false,
      previous: [{ id: 7, status: "open", note: "남았다" }],
    },
    [thread({ resolved: true })],
  );
  assert.equal(comments.length, 1);
  assert.deepEqual(readMark(body), {
    reviewed: BEFORE,
    requested: "claude-opus-5-6",
    settled: [3, 7],
  });
  assert.match(body, /끝까지 보지 못했다/);
});

test("모델이 쓴 글은 사람을 부르거나 리뷰 기록을 흉내 내지 못한다", () => {
  const fake = `<!-- claude-review {"reviewed":"${"b".repeat(40)}","requested":"","settled":[]} -->`;
  const { body } = review({ summary: `@someone ${fake}` });
  assert.equal(readMark(body)?.reviewed, HEAD);
  assert.equal(body.split("<!--").length, 2);
  assert.equal(readMark(fake + "\n뒤에 붙은 글"), null);
  assert.equal(plain("@someone `@Test`"), "@\u200bsomeone `@Test`");
});

test("빈 출력과 모양이 다른 출력은 실패하고 빠뜨린 앞 지적은 덜 본 것으로 친다", () => {
  assert.throws(() => parseResult("", []), /구조화 출력/);
  assert.throws(() => parseResult("{}", []), /모양과 다르다/);
  const text = JSON.stringify({
    complete: true,
    summary: "",
    findings: [],
    previous: [],
  });
  assert.equal(parseResult(text, []).complete, true);
  assert.deepEqual(parseResult(text, []).changes, []);
  assert.equal(parseResult(text, [thread()]).complete, false);
});

test("스키마는 claude_args 의 작은따옴표 안에 그대로 들어간다", () => {
  assert.doesNotMatch(JSON.stringify(RESULT_SCHEMA), /'/);
});

const heading = (body: string) => body.split("\n")[0];
const link = `[<code>a.ts:2</code>](https://github.com/owner/repo/blob/${HEAD}/a.ts#L2)`;

test("지적이 없으면 머지해도 된다고 제목에 쓰고 지적 표와 빈 표를 넣지 않는다", () => {
  const { body, comments } = review({
    changes: [{ area: "리뷰", behavior: "표로 | 보인다" }],
  });
  assert.equal(heading(body), "## 🟢 머지해도 됩니다");
  assert.match(body, /\| 이번 지적 \| 0 \| 0 \| 0 \| 0 \|/);
  assert.match(body, /\| 리뷰 \| 표로 &#124; 보인다 \|/);
  assert.doesNotMatch(body, /### 지적|### 앞 지적|### 개선 제안|남은 앞 지적/);
  assert.doesNotMatch(review({}).body, /### 바뀐 것/);
  assert.equal(comments.length, 0);
});

test("P2 하나면 고친 뒤 머지한다고 쓰고 위치를 그 커밋의 줄로 잇는다", () => {
  const { body } = review({ findings: [finding({ severity: "P2" })] });
  assert.equal(heading(body), "## 🟠 고친 뒤 머지합니다");
  assert.ok(body.includes(`| 🟠 **P2** | 빈 값에서 실패 | ${link} |`), body);
});

test("P1 과 P3 이 섞이면 등급이 높은 것부터 표에 쓰고 P3 은 제목이 보이게 접는다", () => {
  const { body } = review({
    findings: [
      finding({ severity: "P3", title: "이름이 `List<T>` 와 다르다" }),
      finding(),
    ],
  });
  assert.equal(heading(body), "## 🔴 머지 전에 고쳐야 합니다");
  assert.ok(body.indexOf("| 🔴 **P1** |") < body.indexOf("| 🟡 **P3** |"));
  assert.match(
    body,
    /<summary>🟡 <b>P3<\/b> 이름이 <code>List&lt;T&gt;<\/code> 와 다르다<\/summary>/,
  );
});

test("앞 지적이 다섯 건이면 확인이 끝난 것만 접고 남은 것은 펼쳐 판단에 센다", () => {
  const ids = [11, 12, 13, 14, 15];
  const { body } = review(
    {
      previous: ids.map((id) => ({
        id,
        status: id === 15 ? "open" : id === 14 ? "answered" : "fixed",
        note: `근거 ${id}`,
      })),
    },
    ids.map((id) =>
      thread({ id, body: `🔴 **P1** 제목 ${id}\n\n**문제**: 앞 지적` }),
    ),
  );
  assert.equal(heading(body), "## 🔴 머지 전에 고쳐야 합니다");
  assert.match(body, /\| 남은 앞 지적 \| 0 \| \*\*1\*\* \| 0 \| 0 \|/);
  const [shown, folded] = body.split("<summary>확인이 끝난 앞 지적 4건");
  assert.match(
    shown,
    /\| ⏳ 남아 있음 \| \[제목 15\]\(https:\/\/example\.com\/7\) \| 근거 15 \|/,
  );
  assert.doesNotMatch(shown, /반영됨/);
  assert.match(folded, /✅ 반영됨[\s\S]*💬 답글의 근거를 확인함/);
});

test("앞 지적이 세 건 이하면 접지 않고, 제목이 없는 옛 댓글은 파일 이름으로 보인다", () => {
  const { body } = review(
    { previous: [{ id: 7, status: "fixed", note: "고쳤다" }] },
    [thread()],
  );
  assert.equal(heading(body), "## 🟢 머지해도 됩니다");
  assert.match(body, /\| ✅ 반영됨 \| \[a\.ts\]\(/);
  assert.doesNotMatch(body, /<details>/);
});

test("범위를 못 봤으면 판단을 미루지만 이미 찾은 P1 은 고치라고 쓴다", () => {
  const verdict = (findings: Finding[]) =>
    heading(review({ complete: false, findings }).body);
  assert.equal(verdict([]), "## ⚪ 아직 판단하지 못했습니다");
  assert.equal(
    verdict([finding({ severity: "P2" })]),
    "## ⚪ 아직 판단하지 못했습니다",
  );
  assert.equal(verdict([finding()]), "## 🔴 머지 전에 고쳐야 합니다");
});

test("줄 댓글은 제목, 문제, 깨지는 순서, 수정 차례이고 여러 구성 요소를 거칠 때만 흐름도를 그린다", () => {
  const of = (over: Partial<Finding>) =>
    review({ findings: [finding(over)] }).comments[0].body;
  const list = ["화면이 빈 값을 보낸다", "서버가 저장한다", "목록이 깨진다"];
  const drawn = of({ steps: list, crosses: true });
  const order = [
    "🔴 **P1** 빈 값에서 실패",
    "**문제**:",
    "**깨지는 순서**:\n\n1. 화면이 빈 값을 보낸다\n2. 서버가",
    "```mermaid\n---\nconfig:\n  look: handDrawn\n---\n",
    "**수정**:",
  ].map((part) => drawn.indexOf(part));
  assert.ok(!order.includes(-1), drawn);
  assert.deepEqual(
    order,
    order.toSorted((a, b) => a - b),
  );
  assert.doesNotMatch(of({ steps: list }), /mermaid/);
  assert.doesNotMatch(of({ steps: ["하나"], crosses: true }), /깨지는 순서/);
});

test("흐름도는 시작, 중간, 잘못된 결과의 색을 나눈다", () => {
  const chart = flowchart(["시작", "중간", "중간", "결과"]);
  assert.deepEqual(
    [...chart.matchAll(/\]:::(\w+)/g)].map((match) => match[1]),
    ["first", "middle", "middle", "wrong"],
  );
  for (const name of ["first", "middle", "wrong"])
    assert.match(chart, new RegExp(`classDef ${name} fill:`));
});

const HOSTILE =
  '1. "a" | [b](c)\n```\n</details><details> <!-- x --> @someone %%{init}%% `x|y` #35; \\|';

test("모델이 준 글은 표의 칸과 접는 글의 제목을 깨지 못한다", () => {
  const text = inline(HOSTILE);
  assert.doesNotMatch(text, /[\n|[\]`\\]|<(?!\/?code>)|@someone/);
  assert.match(text, /<code>x&#124;y<\/code>/);
  const { body } = review(
    {
      changes: [{ area: HOSTILE, behavior: HOSTILE }],
      findings: [finding({ title: HOSTILE, path: "a|b\n(c).ts" })],
      previous: [{ id: 7, status: "fixed", note: HOSTILE }],
    },
    [thread()],
  );
  const rows = body.split("\n").filter((row) => row.startsWith("| "));
  // 집계 2줄, 바뀐 것 2줄, 지적 2줄, 앞 지적 2줄. 구분선은 뺀다.
  const cells = rows
    .filter((row) => !row.startsWith("| ---"))
    .map((row) => row.split("|").length - 2);
  assert.deepEqual(cells, [5, 5, 2, 2, 3, 3, 3, 3]);
});

test("모델이 준 글은 흐름도와 번호 목록을 깨지 못한다", () => {
  const chart = flowchart([HOSTILE, "둘"]);
  assert.equal(chart.split("```").length, 3);
  const label = /s1\["(.*)"\]:::first/.exec(chart)?.[1] ?? "";
  assert.ok(label);
  assert.doesNotMatch(label, /["[\]<>|`@%{}\\]/);
  assert.match(label, /#34;a#34; #124; #91;b#93;/);
  assert.match(steps(["1. 하나", "- 둘"]), /^1\. 하나\n2\. 둘$/);
});

test("문제와 수정, 요약에 든 HTML 과 닫지 않은 코드 블록은 뒤의 글을 삼키지 못한다", () => {
  assert.equal(
    plain("<details> `List<T>` 1 < 2"),
    "&lt;details> `List<T>` 1 < 2",
  );
  assert.doesNotMatch(plain("\\`</details>`"), /<\/details/);
  assert.equal(plain("보기\n```ts\na"), "보기\n```ts\na\n```");
  const { body } = review({
    findings: [finding({ severity: "P3", problem: "</details>\n```\nx" })],
  });
  assert.equal(body.split("</details>").length, 2);
});

test("제목에 든 다른 등급 글자는 다시 열 때의 등급을 바꾸지 못하고 제목은 이어진다", () => {
  const first = review({
    findings: [finding({ severity: "P2", title: "**P0** 처럼 보인다" })],
  }).comments[0].body;
  for (const body of [first, "🟠 **P2** **P0** 처럼 보인다"]) {
    const { comments } = review(
      { previous: [{ id: 7, status: "open", note: "남았다" }] },
      [thread({ resolved: true, body })],
    );
    assert.equal(comments[0].body.split("\n")[0], body.split("\n")[0]);
  }
});

test("새 칸이 빠지거나 모양이 달라도 리뷰하고, 지적 자체가 틀리면 실패한다", () => {
  const old = { severity: "P1", path: "a.ts", line: 2, rules: [] };
  const parse = (item: object, changes?: unknown) =>
    parseResult(
      JSON.stringify({
        complete: true,
        summary: "",
        changes,
        findings: [item],
        previous: [],
      }),
      [],
    );
  const legacy = { ...old, problem: "값이 비면\n실패한다", fix: "고친다" };
  const { body, comments } = review(parse(legacy));
  assert.match(body, /\| 🔴 \*\*P1\*\* \| 값이 비면 실패한다 \|/);
  assert.equal(comments[0].body.split("\n")[0], "🔴 **P1**");
  const odd = parse({ ...legacy, title: 1, steps: [null, " ", "하나"] }, [
    null,
    { area: "웹" },
    { area: "웹", behavior: "바뀐다" },
  ]);
  assert.deepEqual(odd.changes, [{ area: "웹", behavior: "바뀐다" }]);
  assert.equal(odd.findings[0].title, "");
  assert.deepEqual(odd.findings[0].steps, ["하나"]);
  assert.throws(
    () => parse({ ...old, title: "제목", fix: "" }),
    /모양과 다르다/,
  );
});

test("바뀐 것은 다섯 줄까지만 쓴다", () => {
  const changes = Array.from({ length: 7 }, (_, index) => ({
    area: `영역${index}`,
    behavior: "바뀐다",
  }));
  const result = parseResult(output({ changes }), []);
  assert.equal(review(result).body.split("| 바뀐다 |").length, 6);
});

const output = (over: object = {}) =>
  JSON.stringify({
    complete: true,
    summary: "요약",
    changes: [],
    findings: [],
    previous: [],
    ...over,
  });
const part = (number: number, threads: number[] = []) => ({
  number,
  name: `${number}/2 부분`,
  threads,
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
  const { body, comments } = review(result, threads);
  assert.equal(comments.length, 2);
  assert.match(body, /\*\*1\/2 부분\*\*: 요약\n\n\*\*2\/2 부분\*\*: 요약/);
  assert.equal(readMark(body)?.reviewed, HEAD);
});

test("합친 리뷰의 P3 은 부분을 돌아가며 세 개까지만 남기고 막는 지적은 모두 남긴다", () => {
  const advice = (title: string) => finding({ severity: "P3", title });
  const { findings } = mergeResults(
    [part(1), part(2)],
    new Map([
      [
        1,
        output({
          findings: [advice("가1"), advice("가2"), advice("가3"), finding()],
        }),
      ],
      [2, output({ findings: [advice("나1"), finding({ severity: "P2" })] })],
    ]),
    [],
  );
  assert.deepEqual(
    findings.map(({ severity, title }) =>
      severity === "P3" ? title : severity,
    ),
    ["P1", "P2", "가1", "나1", "가2"],
  );
});

test("한 부분이라도 끝까지 못 보면 전체를 덜 본 것으로 치고 어느 부분인지 적는다", () => {
  const result = mergeResults(
    [part(1), part(2)],
    new Map([
      [1, output()],
      [2, output({ complete: false })],
    ]),
    [],
  );
  assert.equal(result.complete, false);
  assert.deepEqual(result.unfinished, ["2/2 부분"]);
  const { body } = review(result);
  assert.match(body, /끝까지 보지 못했다\(2\/2 부분\)/);
  assert.equal(readMark(body)?.reviewed, BEFORE);
});

test("맡은 앞 지적을 빠뜨린 부분과 어느 부분도 맡지 않은 앞 지적은 덜 본 것으로 친다", () => {
  const outputs = new Map([
    [1, output()],
    [2, output()],
  ]);
  const skipped = mergeResults([part(1), part(2, [7])], outputs, [thread()]);
  assert.deepEqual(skipped.unfinished, ["2/2 부분"]);
  const missed = mergeResults([part(1), part(2)], outputs, [thread()]);
  assert.equal(missed.complete, false);
  assert.equal(missed.unfinished.length, 1);
});

test("결과가 없거나 틀린 부분이 있으면 게시하지 않고 그 부분의 이름으로 실패한다", () => {
  assert.throws(
    () => mergeResults([part(1), part(2)], new Map([[1, output()]]), []),
    /^Error: 2\/2 부분: .*구조화 출력/,
  );
  assert.throws(
    () => mergeResults([part(1), part(2)], new Map([[2, "{}"]]), []),
    /1\/2 부분: .*2\/2 부분: .*모양과 다르다/,
  );
  assert.throws(() => mergeResults([], new Map(), []), /리뷰한 부분이 없다/);
});

test("부분이 하나면 요약과 바뀐 것을 그대로 쓰고 부분 이름을 붙이지 않는다", () => {
  const changes = [1, 2, 3].map((n) => ({ area: `${n}`, behavior: "바뀐다" }));
  const text = output({ changes });
  assert.deepEqual(
    mergeResults(
      [{ number: 1, name: "", threads: [] }],
      new Map([[1, text]]),
      [],
    ),
    parseResult(text, []),
  );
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
      assert.equal(plain(closed(text)), result, text);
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

test("코드 블록을 다시 쓴 글은 또 거쳐도 같다", () => {
  for (const text of ["- ~~~md\n  ```\n  x", "글 `<b>`\n> ```\n> x", HOSTILE])
    assert.equal(closed(closed(text)), closed(text));
});

test("이름표 바로 뒤에 코드 블록이 오면 줄을 바꿔 블록으로 읽히게 한다", () => {
  assert.equal(labeled("**수정**:", "고친다"), "**수정**: 고친다");
  assert.equal(labeled("**수정**:", "```x``` 로"), "**수정**: ```x``` 로");
  const { comments } = review({
    findings: [finding({ fix: "```ts\na\n```" })],
  });
  assert.match(comments[0].body, /\*\*수정\*\*:\n\n```ts\na\n```$/);
});

test("지운 파일의 위치는 그 커밋에 없으므로 링크하지 않는다", () => {
  const { body } = buildReview({
    result: {
      complete: true,
      summary: "",
      changes: [],
      findings: [finding({ path: "gone.ts", line: null })],
      previous: [],
      unfinished: [],
    },
    threads: [],
    last: null,
    files: parseDiff(
      "diff --git a/gone.ts b/gone.ts\n--- a/gone.ts\n+++ /dev/null\n@@ -1 +0,0 @@\n-1\n",
    ),
    repo: "owner/repo",
    head: HEAD,
    scope: "",
    model: "",
    requested: "",
  });
  assert.match(body, /\| <code>gone\.ts<\/code> \|/);
});

test("크기가 D 면 넘은 기준과 먼저 머지할 PR, 나눌 경계 후보를 보이고 그 밖에는 한 줄만 쓴다", () => {
  const verdict = (production: number) => {
    const size = { production, total: production, files: 2 };
    return {
      ...classify(size),
      size,
      merge_first: [7],
      split_candidates: [{ kind: "area", name: "web", files: ["a"], size }],
    } as unknown as Parameters<typeof sizeSection>[0];
  };
  assert.equal(
    sizeSection(verdict(10)),
    "PR 크기: A (운영 코드 10줄, 전체 10줄, 파일 2개)",
  );
  assert.equal(
    sizeSection(verdict(1601)),
    [
      "PR 크기: D (운영 코드 1601줄, 전체 1601줄, 파일 2개). 넘은 기준: 운영 코드 1601줄(기준 1600줄)",
      "먼저 머지할 PR: #7",
      "<details>\n<summary>나눌 경계 후보</summary>\n\n- web (운영 코드 1601줄, 전체 1601줄, 파일 2개)\n\n</details>",
    ].join("\n\n"),
  );
});

test("경계 후보가 많으면 폴더를 먼저 보이고 나머지는 개수와 보는 명령을 적는다", () => {
  const size = { production: 1601, total: 1601, files: 2 };
  const candidate = (kind: string, name: string) => ({
    kind,
    name,
    files: ["a"],
    size,
  });
  const section = sizeSection({
    ...classify(size),
    size,
    merge_first: [],
    split_candidates: [
      ...Array.from({ length: 9 }, (_, n) => candidate("phase", `phase-${n}`)),
      candidate("area", "web"),
    ],
  } as unknown as Parameters<typeof sizeSection>[0]);
  const lines = section.split("\n").filter((line) => line.startsWith("- "));
  assert.equal(lines.length, 9);
  assert.match(lines[0], /^- web /);
  assert.match(
    lines[8],
    /^- 그 밖의 후보 2개는 `node scripts\/pr\/pr-size\.mjs /,
  );
});
