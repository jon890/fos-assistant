// 코드 규칙: rule-52. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import test from "node:test";
import {
  ADR_DIRECTORIES,
  LINE_LIMIT,
  OLD_FORM_FILE,
  REPO_ROOT,
  adrPaths,
  conclusionOf,
  formProblems,
  identifierOf,
  mayUseOldForm,
  parseOldForm,
  pruneOldForm,
  readAdrs,
  readOldForm,
  renderList,
  renderOldForm,
  replaceList,
  sortKey,
  statusOf,
  titleOf,
  type AdrFile,
} from "../../scripts/docs/adr-docs.ts";

const REBUILD = "node scripts/docs/adr-index.ts 를 돌린다";

function read(path: string): string {
  return readFileSync(join(REPO_ROOT, path), "utf8");
}

test("ADR 파일은 정해진 디렉터리와 그 archive 에만 있다", () => {
  const known = new Set(
    readAdrs().map((file) => `${file.directory}/${file.target}`),
  );
  assert.deepEqual(
    adrPaths().filter((path) => !known.has(path)),
    [],
  );
});

for (const directory of ADR_DIRECTORIES) {
  test(`${directory}: 목록이 ADR 문서에서 만든 내용과 같다`, () => {
    const markdown = read(`${directory}/INDEX.md`);
    const list = renderList(directory, readAdrs(), readOldForm());
    assert.equal(markdown, replaceList(markdown, list), REBUILD);
  });
}

test("ADR 의 제목 머리 식별자가 파일 이름과 같고 status 가 자리와 맞는다", () => {
  const problems: string[] = [];
  for (const file of readAdrs()) {
    const path = `${file.directory}/${file.target}`;
    const status = statusOf(file.markdown);
    const archived = file.target.startsWith("archive/");
    if (!titleOf(file)) problems.push(`${path}: 제목 머리가 다르다`);
    if (!["accepted", "superseded", "retired"].includes(status ?? ""))
      problems.push(`${path}: status ${status}`);
    else if (archived !== (status !== "accepted"))
      problems.push(`${path}: status ${status} 인데 archive ${archived}`);
  }
  assert.deepEqual(problems, []);
});

test("옛 모양 목록에 없는 ADR 은 새 모양을 지킨다", () => {
  const oldForm = readOldForm();
  const problems = readAdrs()
    .filter((file) => !oldForm.has(file.target))
    .flatMap((file) =>
      formProblems(file.markdown).map(
        (problem) => `${file.directory}/${file.target}: ${problem}`,
      ),
    );
  assert.deepEqual(problems, [], "모양은 docs/adr/INDEX.md 가 설명한다");
});

test("옛 모양 목록에는 다시 쓰지 않은 옛 문서만 있고 새 ADR 을 더하지 못한다", () => {
  const oldForm = readOldForm();
  assert.deepEqual(
    [...oldForm.keys()].filter((target) => !mayUseOldForm(target)),
    [],
    "새 ADR 은 처음부터 새 모양으로 쓴다",
  );
  assert.equal(
    read(OLD_FORM_FILE),
    renderOldForm(pruneOldForm(oldForm, readAdrs())),
    REBUILD,
  );
});

/** 새 모양을 지킨 견본이다. 아래 테스트가 한 곳씩 바꿔 실패를 본다. */
const SAMPLE = `## ADR-20270101 / sample: 예약 작업의 일정은 작업 줄의 칸으로 둔다

**예약 작업의 일정은 따로 테이블을 두지 않고 작업 줄의 칸으로 둔다. 실행 기록만 따로 쌓는다.**

### 왜

일정을 고치는 쪽과 작업을 실행하는 쪽이 서로 다른 줄을 잠갔다.
그래서 방금 바꾼 일정 대신 옛 일정으로 실행될 틈이 있었다.

### 정한 것

- **일정의 자리**: 종류와 값, 다음 예정 시각을 작업 줄이 갖는다.
- **잠금**: 수정과 실행은 모두 같은 작업 줄을 잠근다.

### 고르지 않은 방법

- **일정 테이블을 그대로 둔다**: 두 테이블의 관계와 잠금을 함께 다뤄야 한다.

### 감수하는 점

- 한 작업에 일정을 여럿 붙이려면 테이블을 다시 나눠야 한다.

---

- **status**: \`accepted\`
- **날짜**: 2027-01-01
- **정한 사람**: 사용자
- **관련**: [ADR-20270102 / other](ADR-20270102-other.md)
`;

/** 견본의 한 곳을 바꾼 문서의 문제다. 바꿀 글이 견본에 없으면 실패한다. */
function problemsAfter(from: string, to: string): string {
  assert.ok(SAMPLE.includes(from), from);
  return formProblems(SAMPLE.replace(from, to)).join("\n");
}

test("새 모양을 지킨 문서는 통과하고, 표와 코드 블록과 링크 주소는 길이에 세지 않는다", () => {
  const long = "가".repeat(LINE_LIMIT + 1);
  assert.deepEqual(formProblems(SAMPLE), []);
  for (const allowed of [
    `| ${long} |`,
    `\`\`\`\n${long}\n---\n\`\`\``,
    `[문서](${long}.md)`,
    "가".repeat(LINE_LIMIT),
  ])
    assert.equal(
      problemsAfter("### 정한 것", `${allowed}\n\n### 정한 것`),
      "",
      allowed.slice(0, 20),
    );
});

test("긴 줄과 개정 이력이 있으면 실패한다", () => {
  const add = (line: string) =>
    problemsAfter("### 정한 것", `${line}\n\n### 정한 것`);
  assert.match(add("가".repeat(LINE_LIMIT + 1)), /141자다/);
  for (const history of [
    "- 개정 2027-02-01: 자리를 바꿨다.",
    "- **개정(2027-02-01, 사용자 결정)**: 자리를 바꿨다.",
    "- 2027-02-01: 자리를 바꿨다.",
    "- **2027-02-01(사용자)**: 자리를 바꿨다.",
  ])
    assert.match(add(history), /개정 이력이다/, history);
  assert.equal(add("- 2027-02-01 에 이 칸을 쓰는 곳은 없다."), "");
});

test("필요한 절이 없거나 비었거나 항목에 이름표가 없으면 실패한다", () => {
  assert.match(problemsAfter("### 감수하는 점", "### 결과"), /순서로 둔다/);
  assert.match(
    problemsAfter(
      "- 한 작업에 일정을 여럿 붙이려면 테이블을 다시 나눠야 한다.",
      "",
    ),
    /「감수하는 점」 절이 비었다/,
  );
  assert.match(
    problemsAfter("- **잠금**: 수정과", "- 수정과"),
    /「정한 것」 의 항목/,
  );
  assert.match(
    problemsAfter("- **일정 테이블을 그대로 둔다**: 두", "두"),
    /「고르지 않은 방법」 의 항목/,
  );
});

test("절 제목은 ## 로 두어도 되고, 절을 작은 제목으로 나누거나 맨 끝에 기록 절을 두어도 된다", () => {
  assert.deepEqual(formProblems(SAMPLE.replaceAll("### ", "## ")), []);
  assert.equal(problemsAfter("\n---\n", "\n### 기록\n"), "");
  assert.equal(
    problemsAfter("- **잠금**: 수정", "#### 잠그는 줄\n\n- **잠금**: 수정"),
    "",
  );
});

test("첫 절 앞에 굵은 결론 한두 문장이 없으면 실패한다", () => {
  assert.match(
    problemsAfter("쌓는다.**", "쌓는다. 하나 더. 또 하나.**"),
    /결론 한두 문장/,
  );
  assert.match(problemsAfter("**예약 작업의", "예약 작업의"), /결론 한두 문장/);
  assert.equal(
    problemsAfter("\n**예약", "\n- **status**: `accepted`\n\n**예약"),
    "",
  );
});

test("새 ADR 과 새로 보관한 문서는 옛 모양 목록에 둘 수 없다", () => {
  assert.equal(mayUseOldForm("ADR-001-x.md"), true);
  assert.equal(mayUseOldForm("ADR-20261225-x.md"), true);
  assert.equal(mayUseOldForm("ADR-20261226-x.md"), false);
  assert.equal(mayUseOldForm("ADR-20270101-x.md"), false);
  // 목록의 열쇠는 보관 폴더까지 갖는다. 이미 있던 줄은 `archive/` 로 옮긴 문서를 봐주지 않는다.
  const moved: AdrFile = {
    directory: "docs/adr",
    target: "archive/ADR-001-x.md",
    markdown: "## ADR-001: 옛 문서\n",
  };
  assert.equal(pruneOldForm(new Map([["ADR-001-x.md", ""]]), [moved]).size, 0);
});

test("목록은 제목과 결론 첫 문장, 상태 한 낱말만 싣고 옛 모양은 결론을 비운다", () => {
  const file = { directory: "docs/adr", target: "ADR-20270101-sample.md" };
  const row = (oldForm: Map<string, string>) =>
    renderList("docs/adr", [{ ...file, markdown: SAMPLE }], oldForm)
      .split("\n")
      .find((line) => line.startsWith("| [ADR"));
  assert.equal(
    row(new Map()),
    "| [ADR-20270101 / sample](ADR-20270101-sample.md) | 예약 작업의 일정은 작업 줄의 칸으로 둔다 | 예약 작업의 일정은 따로 테이블을 두지 않고 작업 줄의 칸으로 둔다. | Accepted |",
  );
  assert.match(
    row(new Map([[file.target, ""]])) ?? "",
    / \| - \| Accepted \|$/,
  );
  assert.equal(conclusionOf(SAMPLE).length, 2);
});

test("머지 충돌 표시가 남은 목록과 옛 모양 목록을 스크립트가 푼다", () => {
  const list = renderList("docs/adr", [], new Map());
  const conflicted = `머리\n\n${list.replace(
    "아직 없다.",
    "<<<<<<< HEAD\n| 가 |\n=======\n| 나 |\n>>>>>>> origin/main",
  )}\n`;
  assert.equal(replaceList(conflicted, list), `머리\n\n${list}\n`);
  assert.throws(() => replaceList("표시 줄이 없다", list), /줄이 있어야 한다/);

  const entries = parseOldForm(
    '{\n<<<<<<< HEAD\n  "ADR-001-a.md": "",\n=======\n  "ADR-002-b.md": "설명 \\"둘\\""\n>>>>>>> origin/main\n}\n',
  );
  assert.deepEqual(
    [...entries],
    [
      ["ADR-001-a.md", ""],
      ["ADR-002-b.md", '설명 "둘"'],
    ],
  );
});

test("숫자 ADR 이 날짜 ADR 보다 앞이고 같은 날은 슬러그 순서다", () => {
  const files = [
    "ADR-20261008-b.md",
    "ADR-20261008-a.md",
    "ADR-093-z.md",
    "ADR-20261007-z.md",
  ];
  assert.deepEqual(
    files.sort((left, right) => sortKey(left).localeCompare(sortKey(right))),
    [
      "ADR-093-z.md",
      "ADR-20261007-z.md",
      "ADR-20261008-a.md",
      "ADR-20261008-b.md",
    ],
  );
});

test("날짜 ADR 의 식별자는 날짜와 슬러그다", () => {
  assert.equal(
    identifierOf("ADR-20261120-server-secret.md"),
    "ADR-20261120 / server-secret",
  );
  assert.equal(identifierOf("ADR-006-작업-영역.md"), "ADR-006");
});
